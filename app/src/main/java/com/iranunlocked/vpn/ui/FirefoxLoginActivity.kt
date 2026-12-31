package com.iranunlocked.vpn.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.util.Log
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONArray
import org.json.JSONObject

/**
 * Firefox Accounts (FxA) sign-in page.
 * Two methods:
 * 1. Browser sign-in via WebView (like Arman) with Go core proxy
 * 2. Email+password fallback form (when WebView is blocked by Google)
 *
 * Uses the Go core's sign-in proxy to bypass DNS blocking in Iran.
 */
class FirefoxLoginActivity : Activity() {

    companion object {
        private const val TAG = "FirefoxLogin"

        // In-app debug log buffer (no adb needed)
        private val debugLog = mutableListOf<String>()
        private fun dlog(msg: String) {
            val ts = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
            debugLog.add("$ts $msg")
            Log.i(TAG, msg)
            // Keep last 200 lines
            while (debugLog.size > 200) debugLog.removeAt(0)
        }

        private fun loginUrl(email: String): String {
            val base = "https://accounts.firefox.com/?context=fx_desktop_v3&service=sync&action=email"
            return if (email.isNotEmpty()) "$base&email=${java.net.URLEncoder.encode(email, "UTF-8")}" else base
        }

        // Desktop UA so FxA serves the standard sign-in form (not "pair your device")
        private const val FIREFOX_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

        // Like Arman: forward ALL WebChannel messages to Kotlin, reply from Kotlin
        // via evaluateJavascript (async). The page may not be ready for a sync reply.
        private const val HOOK_JS = """
(function() {
  if (window.__iuHooked) return;
  window.__iuHooked = true;
  var send = function(o) { try { window.__iuFxa.postMessage(JSON.stringify(o)); } catch(e) {} };
  var onChannel = function(e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch(e) { return; } }
    if (d && d.message) send({ kind: 'webchannel', detail: d });
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__iuReply = function(id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
"""
    }

    private var webView: WebView? = null
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var rootContainer: LinearLayout
    private var sessionCaptured = false
    private var signInCompleted = false
    private val ctx get() = this as android.content.Context
    private val t get() = FirefoxTheme

    // Sign-in polling
    private var signInId: String? = null
    private var pollTimer: java.util.Timer? = null

    /** Sync Go core accounts to Store so they persist across core restarts.
     *  Must be called from a background thread. */
    /**
     * Save a single account directly to Store — no API dependency.
     * Called right after sign-in succeeds, using data we already have.
     */
    private fun saveAccountDirect(email: String, token: String) {
        try {
            val store = com.iranunlocked.vpn.data.Store.get(this)
            val existing = store.firefoxAccounts().toMutableList()
            // Don't duplicate — update if same email
            val idx = existing.indexOfFirst { it.email == email }
            val acc = com.iranunlocked.vpn.data.Store.FirefoxAccount(
                email = email,
                token = token.ifEmpty { email },
                enabled = true,
                priority = if (idx >= 0) existing[idx].priority else existing.size
            )
            if (idx >= 0) existing[idx] = acc else existing.add(acc)
            store.saveFirefoxAccounts(existing)
            dlog("Saved account directly: $email (total=${existing.size})")
        } catch (e: Exception) {
            dlog("WARN: " + "Failed to save account directly: ${e.message}")
        }
    }

    /**
     * Also try to sync from Go core API as a secondary source.
     */
    private fun trySyncFromApi() {
        try {
            // Wait for Go core to fully register the account
            Thread.sleep(2000)
            val result = FirefoxApi.accounts()
            dlog("trySyncFromApi: $result")
            val accounts = result?.optJSONArray("accounts")
            if (accounts != null && accounts.length() > 0) {
                val store = com.iranunlocked.vpn.data.Store.get(this)
                val list = mutableListOf<com.iranunlocked.vpn.data.Store.FirefoxAccount>()
                for (i in 0 until accounts.length()) {
                    val acc = accounts.getJSONObject(i)
                    list.add(com.iranunlocked.vpn.data.Store.FirefoxAccount(
                        email = acc.optString("email", acc.optString("id", "")),
                        token = acc.optString("id", ""),
                        enabled = acc.optBoolean("enabled", true),
                        priority = acc.optInt("position", i)
                    ))
                }
                // Always overwrite — API is the source of truth
                store.saveFirefoxAccounts(list)
                dlog("API sync saved ${list.size} accounts")
            }

            // CRITICAL: Copy Go core's own accounts.json to preserve valid tokens
            // Go core writes its own accounts.json after successful login with real tokens.
            // We must preserve this file so that on next start, Go core reads valid data.
            val dataDir = java.io.File(filesDir, "firefox-data")
            val coreAccountsFile = java.io.File(dataDir, "accounts.json")
            if (coreAccountsFile.exists()) {
                val backupFile = java.io.File(filesDir, "firefox_accounts_core.json")
                coreAccountsFile.copyTo(backupFile, overwrite = true)
                dlog("Backed up Go core accounts.json (${coreAccountsFile.length()} bytes)")
            }
        } catch (e: Exception) {
            dlog("WARN: API sync failed: ${e.message}")
        }
    }

    /**
     * Sync accounts to Store then finish the activity.
     * Must be called from a background thread — syncs synchronously before finishing.
     */
    private fun syncAndFinish() {
        // Also try API sync as bonus (account already saved via saveAccountDirect)
        trySyncFromApi()
        runOnUiThread {
            signInCompleted = true
            setResult(RESULT_OK)
            finish()
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)

        val root = t.rootLayout(ctx)
        rootContainer = root
        root.addView(t.topBar(this, LocaleHelper.loc("Sign in to Firefox", "ورود به فایرفاکس")))

        // Debug log copy button
        // ---- Progress bar
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 2))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(t.primaryColor(ctx))
            visibility = View.VISIBLE
        }
        root.addView(progressBar)

        // ---- Status text
        statusText = TextView(this).apply {
            text = LocaleHelper.loc("Loading...", "در حال بارگذاری...")
            textSize = 12f
            setTextColor(t.primaryColor(ctx))
            gravity = Gravity.CENTER
            setPadding(t.dp(ctx, 8), t.dp(ctx, 6), t.dp(ctx, 8), t.dp(ctx, 6))
        }
        root.addView(statusText)

        // Method chooser
        setContentView(root)

        // Start browser sign-in directly (single method)
        startBrowserSignIn()
    }

    private fun removeChooser() {
        val v = rootContainer.findViewWithTag<View>("chooser")
        if (v != null) rootContainer.removeView(v)
    }

    // ==================== BROWSER SIGN-IN ====================

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun startBrowserSignIn() {
        progressBar.visibility = View.VISIBLE
        statusText.text = LocaleHelper.loc("Loading...", "در حال بارگذاری...")

        // Load WebView immediately — no need to wait for Go core
        // Go core will be started later when we need signInBrowser API
        dlog("Loading WebView directly for browser sign-in")
        loadWebView()

        // Start Go core in background (needed later for signInBrowser call)
        Thread {
            try {
                val dataDir = java.io.File(filesDir, "firefox-data").apply { mkdirs() }.absolutePath
                FirefoxApi.ensureCoreRunning(dataDir)
                dlog("Go core ready in background")
            } catch (e: Exception) {
                dlog("WARN: Go core start failed: ${e.message}")
            }
        }.start()
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun loadWebView() {
        statusText.text = LocaleHelper.loc("Loading...", "در حال بارگذاری...")
        progressBar.visibility = View.VISIBLE

        webView = WebView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(Color.WHITE)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                userAgentString = FIREFOX_UA
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }

            // Like Arman: receive ALL WebChannel messages from JS, reply async
            addJavascriptInterface(object {
                @JavascriptInterface
                fun postMessage(json: String) {
                    try {
                        val msg = JSONObject(json)
                        if (msg.optString("kind") != "webchannel") return
                        val detail = msg.getJSONObject("detail")
                        val id = detail.optString("id", "")
                        val message = detail.optJSONObject("message") ?: return
                        val command = message.optString("command", "")
                        val messageId = message.opt("messageId")
                        val data = message.optJSONObject("data")
                        dlog("WebChannel: cmd=$command id=$id")
                        handleWebChannel(id, messageId, command, data)
                    } catch (e: Exception) {
                        dlog("WARN: " + "WebChannel parse error: ${e.message}")
                    }
                }
            }, "__iuFxa")

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    // Inject hook early (like Arman — double injection)
                    view?.evaluateJavascript(HOOK_JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    progressBar.visibility = View.GONE
                    statusText.text = LocaleHelper.loc("Enter your Firefox email and password (not Google)", "ایمیل و رمز عبور فایرفاکس خود را وارد کنید (نه Google)")
                    // Re-inject hook — SPA navigation may have reset the page context
                    view?.evaluateJavascript(HOOK_JS, null)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: ""
                    dlog("WebView navigating: $url")
                    // Stay in WebView for Firefox account URLs
                    if (url.contains("firefox.com") || url.contains("mozilla.com") || url.contains("accounts.firefox")) {
                        return false
                    }
                    return super.shouldOverrideUrlLoading(view, request)
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?,
                                             error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description ?: "unknown"
                        val code = error?.errorCode ?: -1
                        dlog("ERR: " + "WebView error: code=$code desc=$desc url=${request.url}")
                        statusText.text = LocaleHelper.loc("Loading error: $desc", "خطا در بارگذاری: $desc")
                        statusText.setTextColor(Color.RED)
                    }
                }

                override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?,
                                                 error: android.net.http.SslError?) {
                    dlog("WARN: " + "SSL error: ${error?.primaryError} url=${error?.url}")
                    super.onReceivedSslError(view, handler, error)
                    statusText.text = LocaleHelper.loc("SSL error — secure connection failed", "خطای SSL — اتصال امن برقرار نشد")
                    statusText.setTextColor(Color.RED)
                }
            }

            val email = intent?.getStringExtra("email") ?: ""
            loadUrl(loginUrl(email))
        }
        rootContainer.addView(webView)
    }

    // Store pending login data for unverified accounts — wait for fxaccounts:verified
    private var pendingLoginEmail: String? = null
    private var pendingLoginToken: String? = null

    private fun handleWebChannel(id: String, messageId: Any?, command: String, data: JSONObject?) {
        dlog("handleWebChannel: cmd=$command data=${data?.toString()?.take(200)}")
        when (command) {
            "fxaccounts:fxa_status" -> {
                // Reply with proper capabilities so FxA sends login events
                val caps = JSONObject().apply {
                    put("choose_what_to_sync", false)
                    put("multiService", true)
                    put("pairing", false)
                    put("engines", JSONArray())
                }
                val reply = JSONObject().apply {
                    put("capabilities", caps)
                    put("signedInUser", JSONObject.NULL)
                }
                replyWebChannel(id, messageId, command, reply)
            }
            "fxaccounts:can_link_account" -> {
                replyWebChannel(id, messageId, command, JSONObject().put("ok", true))
            }
            "fxaccounts:login", "fxaccounts:oauth_login" -> {
                val email = data?.optString("email", "") ?: ""
                val sessionToken = data?.optString("sessionToken", "") ?: ""
                val verified = data?.optBoolean("verified", false) ?: false
                dlog("FxA login: email=$email verified=$verified token=${sessionToken.take(8)}...")
                if (sessionToken.isEmpty()) return

                if (verified) {
                    // Account already verified — proceed immediately
                    if (!sessionCaptured) {
                        sessionCaptured = true
                        runOnUiThread { onSessionCaptured(email, sessionToken, 0) }
                    }
                } else {
                    // Account NOT verified — register with Go core and start polling
                    // Don't just wait for fxaccounts:verified (WebChannel event can be lost on page reload)
                    pendingLoginEmail = email
                    pendingLoginToken = sessionToken
                    runOnUiThread {
                        statusText.text = LocaleHelper.loc("Verification code sent to email — please check your inbox", "کد تأیید به ایمیل ارسال شد — لطفاً ایمیل خود را بررسی کنید")
                        statusText.setTextColor(t.primaryColor(ctx))
                    }
                    dlog("Account unverified, registering with Go core + polling...")
                    // Register session with Go core so it can track verification server-side
                    Thread {
                        try {
                            val result = FirefoxApi.signInBrowser(email, sessionToken)
                            val id = result?.optString("id", "") ?: ""
                            if (id.isNotEmpty()) {
                                signInId = id
                                runOnUiThread { startPolling(id) }
                                dlog("Registered unverified session with Go core, polling id=$id")
                            } else {
                                dlog("signInBrowser returned no id for unverified account, relying on WebChannel")
                            }
                        } catch (e: Exception) {
                            dlog("WARN: signInBrowser for unverified failed: ${e.message}")
                        }
                    }.start()
                }
            }
            "fxaccounts:verified" -> {
                // User verified their email — now complete login
                dlog("FxA account verified!")
                pollTimer?.cancel() // Stop polling — WebChannel confirmed verification
                val email = pendingLoginEmail ?: data?.optString("email", "") ?: ""
                val token = pendingLoginToken ?: ""
                if (token.isNotEmpty() && !sessionCaptured) {
                    sessionCaptured = true
                    runOnUiThread { onSessionCaptured(email, token, 0) }
                } else if (token.isEmpty()) {
                    dlog("WARN: " + "Verified but no pending token — login may already be captured")
                }
            }
            "fxaccounts:loaded" -> {
                dlog("FxA page loaded")
            }
            "fxaccounts:change_password", "fxaccounts:delete_account" -> {
                dlog("FxA event: $command (ignored)")
            }
            else -> dlog("Unhandled WebChannel command: $command")
        }
    }

    private fun replyWebChannel(id: String, messageId: Any?, command: String, data: JSONObject) {
        val msgId = when (messageId) {
            is String -> "\"$messageId\""
            is Number -> messageId.toString()
            else -> "null"
        }
        val js = "window.__iuReply('$id', $msgId, '$command', ${data.toString()});"
        dlog("replyWebChannel: $js")
        runOnUiThread {
            webView?.evaluateJavascript(js, null)
        }
    }

    private fun onSessionCaptured(email: String, sessionToken: String, attempt: Int) {
        val maxRetries = 5
        statusText.text = if (attempt == 0) LocaleHelper.loc("✓ Login successful — registering account...", "✓ ورود موفق — در حال ثبت اکانت...")
            else LocaleHelper.loc("Retrying (${attempt + 1}/$maxRetries)...", "تلاش مجدد (${attempt + 1}/$maxRetries)...")
        statusText.setTextColor(0xFF4CAF50.toInt())
        progressBar.visibility = View.VISIBLE

        Thread {
            try {
                val result = FirefoxApi.signInBrowser(email, sessionToken)
                val ok = result != null && (result.optInt("_status") in 200..299)

                if (ok) {
                    val id = result?.optString("id", "") ?: ""
                    val step = result?.optString("step", "") ?: ""
                    if (id.isNotEmpty()) {
                        signInId = id
                        when (step) {
                            "done" -> {
                                // Save account ONLY when login is fully complete
                                saveAccountDirect(email, id.ifEmpty { sessionToken })
                                runOnUiThread { Toast.makeText(ctx, LocaleHelper.loc("✓ Account $email added", "✓ اکانت $email اضافه شد"), Toast.LENGTH_LONG).show() }
                                syncAndFinish()
                            }
                            else -> {
                                runOnUiThread {
                                    statusText.text = LocaleHelper.loc("Waiting for verification... (a code may be sent to your email)", "منتظر تأیید... (ممکن است کد تأیید به ایمیل ارسال شود)")
                                }
                                startPolling(id)
                            }
                        }
                    } else {
                        saveAccountDirect(email, sessionToken)
                        runOnUiThread { Toast.makeText(ctx, LocaleHelper.loc("✓ Account $email added", "✓ اکانت $email اضافه شد"), Toast.LENGTH_LONG).show() }
                        syncAndFinish()
                    }
                } else if (attempt < maxRetries - 1) {
                    // Retry after a delay — give more time for confirmation code
                    Thread.sleep(3000)
                    runOnUiThread { onSessionCaptured(email, sessionToken, attempt + 1) }
                } else {
                    runOnUiThread {
                        val err = result?.optString("error", LocaleHelper.loc("Unknown error", "خطای نامشخص")) ?: LocaleHelper.loc("Connection error", "خطای ارتباط")
                        statusText.text = LocaleHelper.loc("Error: $err — sign in again", "خطا: $err — دوباره وارد شوید")
                        statusText.setTextColor(Color.RED)
                        progressBar.visibility = View.GONE
                        sessionCaptured = false
                    }
                }
            } catch (e: Exception) {
                if (attempt < maxRetries - 1) {
                    Thread.sleep(3000)
                    runOnUiThread { onSessionCaptured(email, sessionToken, attempt + 1) }
                } else {
                    runOnUiThread {
                        statusText.text = LocaleHelper.loc("Connection error — try again", "خطای اتصال — دوباره تلاش کنید")
                        statusText.setTextColor(Color.RED)
                        progressBar.visibility = View.GONE
                        sessionCaptured = false
                    }
                }
            }
        }.start()
    }

    private var pollCount = 0

    private fun startPolling(id: String) {
        pollCount = 0
        pollTimer?.cancel()
        pollTimer = java.util.Timer()
        pollTimer?.schedule(object : java.util.TimerTask() {
            override fun run() {
                pollCount++
                // Give up after 5 minutes (150 polls × 2s)
                if (pollCount > 150) {
                    pollTimer?.cancel()
                    runOnUiThread {
                        statusText.text = LocaleHelper.loc("Timed out — try again", "زمان انتظار تمام شد — دوباره تلاش کنید")
                        statusText.setTextColor(Color.RED)
                        progressBar.visibility = View.GONE
                        sessionCaptured = false
                    }
                    return
                }
                val state = FirefoxApi.signInGet(id)
                if (state != null) {
                    val step = state.optString("step", "")
                    when (step) {
                        "done" -> {
                            pollTimer?.cancel()
                            val doneEmail = state.optString("email", pendingLoginEmail ?: "")
                            saveAccountDirect(doneEmail, id)
                            runOnUiThread { Toast.makeText(ctx, LocaleHelper.loc("✓ Account added", "✓ اکانت اضافه شد"), Toast.LENGTH_LONG).show() }
                            syncAndFinish()
                        }
                        "failed", "cancelled" -> {
                            pollTimer?.cancel()
                            val err = state.optString("error", LocaleHelper.loc("Login error", "خطای ورود"))
                            val errCode = state.optString("error_code", "")
                            runOnUiThread {
                                statusText.text = when (errCode) {
                                    "wrong_password" -> LocaleHelper.loc("Wrong password", "رمز عبور اشتباه است")
                                    "no_account" -> LocaleHelper.loc("No account found with this email", "حسابی با این ایمیل یافت نشد")
                                    "too_many_attempts" -> LocaleHelper.loc("Too many attempts — please wait", "تلاش‌های زیاد — کمی صبر کنید")
                                    "login_required" -> LocaleHelper.loc("Error: login required — sign in again", "خطا: login required — دوباره وارد شوید")
                                    else -> LocaleHelper.loc("Error: $err", "خطا: $err")
                                }
                                statusText.setTextColor(Color.RED)
                                progressBar.visibility = View.GONE
                                sessionCaptured = false
                            }
                        }
                        "need_email_code" -> {
                            // Update status but keep polling — user is entering code in browser
                            runOnUiThread {
                                val email = state.optString("email", "")
                                statusText.text = if (email.isNotEmpty())
                                    LocaleHelper.loc("Verification code sent to $email — enter it in the browser", "کد تأیید به $email ارسال شد — در مرورگر وارد کنید")
                                else LocaleHelper.loc("Waiting for verification code entry in browser...", "منتظر وارد کردن کد تأیید در مرورگر...")
                                statusText.setTextColor(t.primaryColor(ctx))
                            }
                        }
                        "working" -> {
                            // Still processing — keep polling silently
                            if (pollCount % 5 == 0) {
                                runOnUiThread {
                                    statusText.text = LocaleHelper.loc("Processing...", "در حال پردازش...")
                                }
                            }
                        }
                        // For other challenge steps, keep polling
                    }
                }
            }
        }, 2000, 2000)
    }

    // ==================== EMAIL/PASSWORD FORM ====================

    private fun showEmailForm() {
        progressBar.visibility = View.GONE
        statusText.text = LocaleHelper.loc("Enter your Firefox email and password", "ایمیل و رمز عبور فایرفاکس خود را وارد کنید")

        val (scroll, container) = t.scrollContainer(ctx)
        rootContainer.addView(scroll)

        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 20))
        })

        val formCard = t.card(ctx).apply {
            setPadding(t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16))
        }

        // Email input
        formCard.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Firefox email", "ایمیل فایرفاکس"); textSize = 14f; setTextColor(t.textColor(ctx))
            setPadding(0, 0, 0, t.dp(ctx, 6))
        })
        val emailInput = EditText(ctx).apply {
            hint = "you@example.com"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            textSize = 15f; setTextColor(t.textColor(ctx)); setHintTextColor(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 12), t.dp(ctx, 10), t.dp(ctx, 12), t.dp(ctx, 10))
            val bg = android.graphics.drawable.GradientDrawable().apply {
                setColor(t.chipOff(ctx)); cornerRadius = t.dp(ctx, 8).toFloat()
                if (!t.isDark(ctx)) setStroke(1, t.cardBorder(ctx))
            }
            background = bg
            intent?.getStringExtra("email")?.let { setText(it) }
        }
        formCard.addView(emailInput)

        formCard.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 12))
        })

        // Password input
        formCard.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Password", "رمز عبور"); textSize = 14f; setTextColor(t.textColor(ctx))
            setPadding(0, 0, 0, t.dp(ctx, 6))
        })
        val passInput = EditText(ctx).apply {
            hint = LocaleHelper.loc("Firefox password", "رمز عبور فایرفاکس")
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            textSize = 15f; setTextColor(t.textColor(ctx)); setHintTextColor(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 12), t.dp(ctx, 10), t.dp(ctx, 44), t.dp(ctx, 10))
            val bg = android.graphics.drawable.GradientDrawable().apply {
                setColor(t.chipOff(ctx)); cornerRadius = t.dp(ctx, 8).toFloat()
                if (!t.isDark(ctx)) setStroke(1, t.cardBorder(ctx))
            }
            background = bg
        }
        // Password field + eye toggle in a FrameLayout
        val passFrame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        passFrame.addView(passInput)
        var passVisible = false
        val eyeBtn = ImageButton(ctx).apply {
            setImageResource(android.R.drawable.ic_menu_view)
            setColorFilter(t.textSecondary(ctx))
            background = null
            val sz = t.dp(ctx, 40)
            layoutParams = FrameLayout.LayoutParams(sz, sz).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                marginStart = t.dp(ctx, 4)
            }
            contentDescription = LocaleHelper.loc("Show password", "نمایش رمز عبور")
            setOnClickListener {
                passVisible = !passVisible
                passInput.transformationMethod = if (passVisible)
                    HideReturnsTransformationMethod.getInstance()
                else
                    PasswordTransformationMethod.getInstance()
                passInput.setSelection(passInput.text.length)
                alpha = if (passVisible) 1f else 0.5f
            }
            alpha = 0.5f
        }
        passFrame.addView(eyeBtn)
        formCard.addView(passFrame)

        container.addView(formCard)

        // Status for challenges
        val challengeStatus = TextView(ctx).apply {
            textSize = 13f; setTextColor(t.primaryColor(ctx))
            gravity = Gravity.CENTER
            setPadding(t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 4))
            visibility = View.GONE
        }
        container.addView(challengeStatus)

        // Challenge input (hidden initially)
        val challengeCard = t.card(ctx).apply {
            setPadding(t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16))
            visibility = View.GONE
            tag = "challenge"
        }
        challengeCard.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Verification code", "کد تأیید"); textSize = 14f; setTextColor(t.textColor(ctx))
            setPadding(0, 0, 0, t.dp(ctx, 6))
        })
        val codeInput = EditText(ctx).apply {
            hint = LocaleHelper.loc("Code sent to email", "کد ارسال شده به ایمیل")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            textSize = 15f; setTextColor(t.textColor(ctx)); setHintTextColor(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 12), t.dp(ctx, 10), t.dp(ctx, 12), t.dp(ctx, 10))
            val bg = android.graphics.drawable.GradientDrawable().apply {
                setColor(t.chipOff(ctx)); cornerRadius = t.dp(ctx, 8).toFloat()
                if (!t.isDark(ctx)) setStroke(1, t.cardBorder(ctx))
            }
            background = bg
        }
        challengeCard.addView(codeInput)
        container.addView(challengeCard)

        // Verify code button (hidden initially)
        val verifyBtn = t.primaryButton(ctx, LocaleHelper.loc("Send verification code", "ارسال کد تأیید")) {
            val code = codeInput.text.toString().trim()
            if (code.isEmpty()) {
                Toast.makeText(ctx, LocaleHelper.loc("Enter code", "کد را وارد کنید"), Toast.LENGTH_SHORT).show()
                return@primaryButton
            }
            val id = signInId ?: return@primaryButton
            challengeStatus.text = LocaleHelper.loc("Sending code...", "در حال ارسال کد...")
            challengeStatus.visibility = View.VISIBLE
            Thread {
                val ans = FirefoxApi.signInAnswer(id, code)
                runOnUiThread {
                    if (ans != null && ans.optInt("_status") in 200..299) {
                        challengeStatus.text = LocaleHelper.loc("✓ Code verified — registering...", "✓ کد تأیید شد — در حال ثبت...")
                        startPolling(id)
                    } else {
                        challengeStatus.text = LocaleHelper.loc("Invalid code", "کد نامعتبر")
                        challengeStatus.setTextColor(Color.RED)
                    }
                }
            }.start()
        }
        verifyBtn.visibility = View.GONE
        verifyBtn.tag = "verifyBtn"
        container.addView(verifyBtn)

        // Login button
        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 8))
        })
        container.addView(t.primaryButton(ctx, LocaleHelper.loc("Sign In", "ورود")) {
            val email = emailInput.text.toString().trim()
            val pass = passInput.text.toString()
            if (email.isEmpty() || pass.isEmpty()) {
                Toast.makeText(ctx, LocaleHelper.loc("Enter email and password", "ایمیل و رمز عبور را وارد کنید"), Toast.LENGTH_SHORT).show()
                return@primaryButton
            }
            progressBar.visibility = View.VISIBLE
            statusText.text = LocaleHelper.loc("Starting core...", "در حال راه‌اندازی هسته...")

            Thread {
                // Ensure Go core is running
                val dataDir2 = java.io.File(filesDir, "firefox-data").apply { mkdirs() }.absolutePath
                FirefoxApi.ensureCoreRunning(dataDir2)

                runOnUiThread { statusText.text = LocaleHelper.loc("Signing in...", "در حال ورود...") }

                // Try up to 3 times
                var result: org.json.JSONObject? = null
                for (attempt in 0..2) {
                    result = FirefoxApi.signInStart(email, pass)
                    dlog("signInStart attempt $attempt: status=${result?.optInt("_status")}, step=${result?.optString("step")}, keys=${result?.keys()?.asSequence()?.toList()}")
                    if (result != null) break
                    if (attempt < 2) {
                        runOnUiThread { statusText.text = LocaleHelper.loc("Retrying (${attempt + 2}/3)...", "تلاش مجدد (${attempt + 2}/3)...") }
                        Thread.sleep(3000)
                    }
                }
                dlog("signInStart result: $result")
                // Log full response for debugging
                dlog("signInStart full response keys: ${result?.keys()?.asSequence()?.toList()}")
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    if (result == null) {
                        statusText.text = LocaleHelper.loc("Core connection error — check internet or VPN", "خطای اتصال به هسته — اینترنت یا VPN را بررسی کنید")
                        statusText.setTextColor(Color.RED)
                        return@runOnUiThread
                    }
                    val id = result.optString("id", "")
                    val status = result.optInt("_status", 0)
                    val step = result.optString("step", "")

                    if (status in 200..299 && id.isNotEmpty()) {
                        signInId = id
                        // Check the step immediately from the response
                        when (step) {
                            "done" -> {
                                // Save account only when login is complete
                                Thread { saveAccountDirect(email, id) }.start()
                                Toast.makeText(ctx, LocaleHelper.loc("✓ Account added", "✓ اکانت اضافه شد"), Toast.LENGTH_LONG).show()
                                Thread { syncAndFinish() }.start()
                            }
                            "failed" -> {
                                val err = result.optString("error", LocaleHelper.loc("Login error", "خطای ورود"))
                                val errCode = result.optString("error_code", "")
                                statusText.text = when (errCode) {
                                    "wrong_password" -> LocaleHelper.loc("Wrong password", "رمز عبور اشتباه است")
                                    "no_account" -> LocaleHelper.loc("No account found with this email", "حسابی با این ایمیل یافت نشد")
                                    "too_many_attempts" -> LocaleHelper.loc("Too many attempts — please wait", "تلاش‌های زیاد — کمی صبر کنید")
                                    else -> LocaleHelper.loc("Error: $err", "خطا: $err")
                                }
                                statusText.setTextColor(Color.RED)
                            }
                            else -> {
                                // working, need_email_code, captcha, etc.
                                dlog("signInStart initial step: '$step', result: $result")
                                checkSignInState(id, challengeCard, verifyBtn, challengeStatus)
                            }
                        }
                    } else {
                        val err = result.optString("error",
                            result.optString("message", LocaleHelper.loc("Login error", "خطای ورود")))
                        statusText.text = LocaleHelper.loc("Error: $err", "خطا: $err")
                        statusText.setTextColor(Color.RED)
                    }
                }
            }.start()
        })
    }

    private fun checkSignInState(id: String, challengeCard: View, verifyBtn: View, challengeStatus: TextView) {
        // Start polling immediately — Go core may need time to process
        statusText.text = LocaleHelper.loc("Signing in...", "در حال ورود...")
        progressBar.visibility = View.VISIBLE

        pollCount = 0
        pollTimer?.cancel()
        pollTimer = java.util.Timer()
        pollTimer?.schedule(object : java.util.TimerTask() {
            override fun run() {
                pollCount++
                // Give up after 5 minutes (100 polls × 3s)
                if (pollCount > 100) {
                    pollTimer?.cancel()
                    runOnUiThread {
                        statusText.text = LocaleHelper.loc("Timed out — try again", "زمان انتظار تمام شد — دوباره تلاش کنید")
                        statusText.setTextColor(Color.RED)
                        progressBar.visibility = View.GONE
                    }
                    return
                }
                val state = FirefoxApi.signInGet(id) ?: return
                val step = state.optString("step", "")
                runOnUiThread {
                    when (step) {
                        "done" -> {
                            pollTimer?.cancel()
                            val doneEmail = state.optString("email", "")
                            Thread { saveAccountDirect(doneEmail, id); syncAndFinish() }.start()
                            Toast.makeText(ctx, LocaleHelper.loc("✓ Account added", "✓ اکانت اضافه شد"), Toast.LENGTH_LONG).show()
                        }
                        "failed" -> {
                            pollTimer?.cancel()
                            val err = state.optString("error", LocaleHelper.loc("Login error", "خطای ورود"))
                            val errCode = state.optString("error_code", "")
                            statusText.text = when (errCode) {
                                "wrong_password" -> LocaleHelper.loc("Wrong password", "رمز عبور اشتباه است")
                                "no_account" -> LocaleHelper.loc("No account found with this email", "حسابی با این ایمیل یافت نشد")
                                "too_many_attempts" -> LocaleHelper.loc("Too many attempts — please wait", "تلاش‌های زیاد — کمی صبر کنید")
                                "network" -> LocaleHelper.loc("Network error — check your internet connection", "خطای شبکه — اتصال اینترنت را بررسی کنید")
                                "dns" -> LocaleHelper.loc("DNS error — settings DNS server is not working", "خطای DNS — سرور DNS تنظیمات کار نمی‌کند")
                                else -> LocaleHelper.loc("Error: $err", "خطا: $err")
                            }
                            statusText.setTextColor(Color.RED)
                            progressBar.visibility = View.GONE
                        }
                        "need_email_code" -> {
                            pollTimer?.cancel()
                            val email = state.optString("email", "")
                            statusText.text = if (email.isNotEmpty()) LocaleHelper.loc("Verification code sent to $email", "کد تأیید به $email ارسال شد")
                                else LocaleHelper.loc("Verification code sent to your email", "کد تأیید به ایمیل شما ارسال شد")
                            statusText.setTextColor(t.primaryColor(ctx))
                            progressBar.visibility = View.GONE
                            challengeCard.visibility = View.VISIBLE
                            verifyBtn.visibility = View.VISIBLE
                            challengeStatus.visibility = View.GONE
                        }
                        "need_totp" -> {
                            pollTimer?.cancel()
                            statusText.text = LocaleHelper.loc("Enter two-factor authentication code", "کد احراز هویت دو مرحله‌ای را وارد کنید")
                            statusText.setTextColor(t.primaryColor(ctx))
                            progressBar.visibility = View.GONE
                            challengeCard.visibility = View.VISIBLE
                            verifyBtn.visibility = View.VISIBLE
                            challengeStatus.visibility = View.GONE
                        }
                        "need_unblock_code" -> {
                            pollTimer?.cancel()
                            statusText.text = LocaleHelper.loc("Unblock code sent to your email", "کد رفع مسدودی به ایمیل شما ارسال شد")
                            statusText.setTextColor(t.primaryColor(ctx))
                            progressBar.visibility = View.GONE
                            challengeCard.visibility = View.VISIBLE
                            verifyBtn.visibility = View.VISIBLE
                            challengeStatus.visibility = View.GONE
                        }
                        "working" -> {
                            if (pollCount % 5 == 0) {
                                statusText.text = LocaleHelper.loc("Processing...", "در حال پردازش...")
                            }
                        }
                        else -> {
                            // Unknown step — might be captcha or other challenge
                            dlog("Unknown sign-in step: '$step', full state: $state")
                            if (step.contains("captcha", true)) {
                                // CAPTCHA can't be shown via API — switch to browser method
                                pollTimer?.cancel()
                                progressBar.visibility = View.GONE
                                statusText.text = LocaleHelper.loc("CAPTCHA required — opening browser...", "کپچا نیاز است — در حال باز کردن مرورگر...")
                                statusText.setTextColor(t.primaryColor(ctx))
                                // Cancel this sign-in and switch to browser
                                Thread { FirefoxApi.signInCancel(id) }.start()
                                // Auto-switch to browser method after a moment
                                rootContainer.postDelayed({
                                    // Remove email form views
                                    val count = rootContainer.childCount
                                    val toRemove = mutableListOf<View>()
                                    for (i in 0 until count) {
                                        val v = rootContainer.getChildAt(i)
                                        if (v != progressBar && v != statusText && v !is FrameLayout) {
                                            // Keep topbar (first child) and status/progress
                                            if (i > 2) toRemove.add(v)
                                        }
                                    }
                                    toRemove.forEach { rootContainer.removeView(it) }
                                    startBrowserSignIn()
                                }, 1500)
                            } else if (step.contains("verify", true) || step.contains("code", true)) {
                                pollTimer?.cancel()
                                val msg = state.optString("message", state.optString("prompt", LocaleHelper.loc("Enter challenge code", "کد چالش را وارد کنید")))
                                statusText.text = msg
                                statusText.setTextColor(t.primaryColor(ctx))
                                progressBar.visibility = View.GONE
                                challengeCard.visibility = View.VISIBLE
                                verifyBtn.visibility = View.VISIBLE
                                challengeStatus.visibility = View.GONE
                            } else if (pollCount % 5 == 0) {
                                statusText.text = LocaleHelper.loc("Status: $step", "وضعیت: $step")
                            }
                        }
                    }
                }
            }
        }, 2000, 3000)
    }

    override fun onBackPressed() {
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        pollTimer?.cancel()
        val id = signInId
        if (!signInCompleted && id != null) {
            // Only cancel sign-in if it was NOT successfully completed
            Thread { FirefoxApi.signInCancel(id) }.start()
        }
        webView?.destroy()
        super.onDestroy()
    }
}
