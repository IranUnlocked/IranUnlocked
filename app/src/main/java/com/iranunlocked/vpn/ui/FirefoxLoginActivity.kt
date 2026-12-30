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
    private var proxyOpen = false
    private var proxySet = false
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
            Log.i(TAG, "Saved account directly: $email (total=${existing.size})")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save account directly: ${e.message}")
        }
    }

    /**
     * Also try to sync from Go core API as a secondary source.
     */
    private fun trySyncFromApi() {
        try {
            Thread.sleep(1500)
            val result = FirefoxApi.accounts()
            Log.i(TAG, "trySyncFromApi: $result")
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
                if (list.size > store.firefoxAccounts().size) {
                    store.saveFirefoxAccounts(list)
                    Log.i(TAG, "API sync found more accounts: ${list.size}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "API sync failed (account already saved directly): ${e.message}")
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
        root.addView(t.topBar(this, "ورود به فایرفاکس"))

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
            text = "در حال بارگذاری..."
            textSize = 12f
            setTextColor(t.primaryColor(ctx))
            gravity = Gravity.CENTER
            setPadding(t.dp(ctx, 8), t.dp(ctx, 6), t.dp(ctx, 8), t.dp(ctx, 6))
        }
        root.addView(statusText)

        // Method chooser
        showMethodChooser(root)

        setContentView(root)
    }

    private fun showMethodChooser(root: LinearLayout) {
        val (scroll, container) = t.scrollContainer(ctx)
        scroll.tag = "chooser"
        root.addView(scroll)

        progressBar.visibility = View.GONE
        statusText.text = "روش ورود را انتخاب کنید"

        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 20))
        })

        // Browser method
        val browserCard = t.card(ctx)
        browserCard.addView(t.actionRow(ctx, "🌐", "ورود با مرورگر", "باز کردن صفحه ورود فایرفاکس") {
            removeChooser()
            startBrowserSignIn()
        })
        container.addView(browserCard)

        // Email/password method
        val formCard = t.card(ctx)
        formCard.addView(t.actionRow(ctx, "✉️", "ورود با ایمیل و رمز عبور", "بدون نیاز به مرورگر — اگر Google ورود را مسدود کرد") {
            removeChooser()
            showEmailForm()
        })
        container.addView(formCard)

        // Info
        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 16))
        })
        val infoCard = t.card(ctx).apply {
            setPadding(t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14))
        }
        infoCard.addView(TextView(ctx).apply {
            text = "اگر با روش مرورگر پیام «This browser may not be secure» دیدید، از روش ایمیل و رمز عبور استفاده کنید."
            textSize = 13f; setTextColor(t.textSecondary(ctx))
            setLineSpacing(0f, 1.3f)
        })
        container.addView(infoCard)
    }

    private fun removeChooser() {
        val v = rootContainer.findViewWithTag<View>("chooser")
        if (v != null) rootContainer.removeView(v)
    }

    // ==================== BROWSER SIGN-IN ====================

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun startBrowserSignIn() {
        progressBar.visibility = View.VISIBLE
        statusText.text = "در حال راه‌اندازی هسته..."

        Thread {
            // Ensure Go core is running for the sign-in proxy
            val dataDir = java.io.File(filesDir, "firefox-data").apply { mkdirs() }.absolutePath
            FirefoxApi.ensureCoreRunning(dataDir)

            // Open Go core sign-in proxy
            val proxyResult = FirefoxApi.signInProxyOpen()
            val proxyAddr = proxyResult?.optString("address", "") ?: ""
            val coreRunning = try { mobile.Mobile.running() } catch (_: Exception) { false }
            Log.i(TAG, "Core running=$coreRunning, proxyAddr=$proxyAddr")
            runOnUiThread {
                if (proxyAddr.isNotEmpty()) {
                    proxyOpen = true
                    statusText.text = "در حال اتصال به پروکسی..."
                    setWebViewProxy(proxyAddr) { success ->
                        proxySet = success
                        Log.i(TAG, "Proxy set=$success addr=$proxyAddr")
                        loadWebView()
                    }
                } else {
                    Log.w(TAG, "No sign-in proxy available, loading directly")
                    // Load directly — works if VPN is already on
                    loadWebView()
                }
            }
        }.start()
    }

    private fun setWebViewProxy(address: String, callback: (Boolean) -> Unit) {
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(
                    androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) {
                val proxies = androidx.webkit.ProxyController.getInstance()
                val config = androidx.webkit.ProxyConfig.Builder()
                    .addProxyRule(address)
                    .build()
                proxies.setProxyOverride(config, { it.run() }) {
                    callback(true)
                }
            } else {
                callback(false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "ProxyController not available: $e")
            callback(false)
        }
    }

    private fun clearWebViewProxy() {
        try {
            if (proxySet && androidx.webkit.WebViewFeature.isFeatureSupported(
                    androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) {
                androidx.webkit.ProxyController.getInstance()
                    .clearProxyOverride({ it.run() }) {}
            }
        } catch (_: Exception) {}
        proxySet = false
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun loadWebView() {
        statusText.text = "در حال بارگذاری..."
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
                        Log.i(TAG, "WebChannel: cmd=$command id=$id")
                        handleWebChannel(id, messageId, command, data)
                    } catch (e: Exception) {
                        Log.w(TAG, "WebChannel parse error: ${e.message}")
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
                    statusText.text = "ایمیل و رمز عبور فایرفاکس خود را وارد کنید (نه Google)"
                    view?.evaluateJavascript(HOOK_JS, null)
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?,
                                             error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description ?: "unknown"
                        val code = error?.errorCode ?: -1
                        Log.e(TAG, "WebView error: code=$code desc=$desc url=${request.url}")
                        statusText.text = "خطا در بارگذاری: $desc"
                        statusText.setTextColor(Color.RED)
                    }
                }

                override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?,
                                                 error: android.net.http.SslError?) {
                    Log.w(TAG, "SSL error: ${error?.primaryError} url=${error?.url}")
                    // If using sign-in proxy, the cert may be local — proceed
                    if (proxySet) {
                        handler?.proceed()
                    } else {
                        super.onReceivedSslError(view, handler, error)
                        statusText.text = "خطای SSL — اتصال امن برقرار نشد"
                        statusText.setTextColor(Color.RED)
                    }
                }
            }

            val email = intent?.getStringExtra("email") ?: ""
            loadUrl(loginUrl(email))
        }
        rootContainer.addView(webView)
    }

    private fun handleWebChannel(id: String, messageId: Any?, command: String, data: JSONObject?) {
        Log.i(TAG, "handleWebChannel: cmd=$command data=$data")
        when (command) {
            "fxaccounts:fxa_status" -> {
                // Reply: no signed-in user, with empty capabilities (like Arman)
                val reply = JSONObject().apply {
                    put("capabilities", JSONObject())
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
                Log.i(TAG, "FxA login: email=$email token=${sessionToken.take(8)}...")
                if (sessionToken.isNotEmpty() && !sessionCaptured) {
                    sessionCaptured = true
                    runOnUiThread { onSessionCaptured(email, sessionToken, 0) }
                }
            }
            "fxaccounts:loaded" -> {
                Log.i(TAG, "FxA page loaded")
            }
            else -> Log.d(TAG, "Unhandled WebChannel command: $command")
        }
    }

    private fun replyWebChannel(id: String, messageId: Any?, command: String, data: JSONObject) {
        val msgId = when (messageId) {
            is String -> "\"$messageId\""
            is Number -> messageId.toString()
            else -> "null"
        }
        val js = "window.__iuReply('$id', $msgId, '$command', ${data.toString()});"
        Log.d(TAG, "replyWebChannel: $js")
        runOnUiThread {
            webView?.evaluateJavascript(js, null)
        }
    }

    private fun onSessionCaptured(email: String, sessionToken: String, attempt: Int) {
        val maxRetries = 5
        statusText.text = if (attempt == 0) "✓ ورود موفق — در حال ثبت اکانت..."
            else "تلاش مجدد (${attempt + 1}/$maxRetries)..."
        statusText.setTextColor(0xFF4CAF50.toInt())
        progressBar.visibility = View.VISIBLE

        Thread {
            try {
                val result = FirefoxApi.signInBrowser(email, sessionToken)
                val ok = result != null && (result.optInt("_status") in 200..299)

                if (ok) {
                    val id = result?.optString("id", "") ?: ""
                    val step = result?.optString("step", "") ?: ""
                    // Save account immediately — don't depend on API sync
                    saveAccountDirect(email, id.ifEmpty { sessionToken })
                    if (id.isNotEmpty()) {
                        signInId = id
                        when (step) {
                            "done" -> {
                                runOnUiThread { Toast.makeText(ctx, "✓ اکانت $email اضافه شد", Toast.LENGTH_LONG).show() }
                                syncAndFinish()
                            }
                            else -> {
                                runOnUiThread {
                                    statusText.text = "منتظر تأیید... (ممکن است کد تأیید به ایمیل ارسال شود)"
                                }
                                startPolling(id)
                            }
                        }
                    } else {
                        runOnUiThread { Toast.makeText(ctx, "✓ اکانت $email اضافه شد", Toast.LENGTH_LONG).show() }
                        syncAndFinish()
                    }
                } else if (attempt < maxRetries - 1) {
                    // Retry after a delay — give more time for confirmation code
                    Thread.sleep(3000)
                    runOnUiThread { onSessionCaptured(email, sessionToken, attempt + 1) }
                } else {
                    runOnUiThread {
                        val err = result?.optString("error", "خطای نامشخص") ?: "خطای ارتباط"
                        statusText.text = "خطا: $err — دوباره وارد شوید"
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
                        statusText.text = "خطای اتصال — دوباره تلاش کنید"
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
                        statusText.text = "زمان انتظار تمام شد — دوباره تلاش کنید"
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
                            runOnUiThread { Toast.makeText(ctx, "✓ اکانت اضافه شد", Toast.LENGTH_LONG).show() }
                            syncAndFinish()
                        }
                        "failed", "cancelled" -> {
                            pollTimer?.cancel()
                            val err = state.optString("error", "خطای ورود")
                            val errCode = state.optString("error_code", "")
                            runOnUiThread {
                                statusText.text = when (errCode) {
                                    "wrong_password" -> "رمز عبور اشتباه است"
                                    "no_account" -> "حسابی با این ایمیل یافت نشد"
                                    "too_many_attempts" -> "تلاش‌های زیاد — کمی صبر کنید"
                                    "login_required" -> "خطا: login required — دوباره وارد شوید"
                                    else -> "خطا: $err"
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
                                    "کد تأیید به $email ارسال شد — در مرورگر وارد کنید"
                                else "منتظر وارد کردن کد تأیید در مرورگر..."
                                statusText.setTextColor(t.primaryColor(ctx))
                            }
                        }
                        "working" -> {
                            // Still processing — keep polling silently
                            if (pollCount % 5 == 0) {
                                runOnUiThread {
                                    statusText.text = "در حال پردازش..."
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
        statusText.text = "ایمیل و رمز عبور فایرفاکس خود را وارد کنید"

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
            text = "ایمیل فایرفاکس"; textSize = 14f; setTextColor(t.textColor(ctx))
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
            text = "رمز عبور"; textSize = 14f; setTextColor(t.textColor(ctx))
            setPadding(0, 0, 0, t.dp(ctx, 6))
        })
        val passInput = EditText(ctx).apply {
            hint = "رمز عبور فایرفاکس"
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
            contentDescription = "نمایش رمز عبور"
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
            text = "کد تأیید"; textSize = 14f; setTextColor(t.textColor(ctx))
            setPadding(0, 0, 0, t.dp(ctx, 6))
        })
        val codeInput = EditText(ctx).apply {
            hint = "کد ارسال شده به ایمیل"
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
        val verifyBtn = t.primaryButton(ctx, "ارسال کد تأیید") {
            val code = codeInput.text.toString().trim()
            if (code.isEmpty()) {
                Toast.makeText(ctx, "کد را وارد کنید", Toast.LENGTH_SHORT).show()
                return@primaryButton
            }
            val id = signInId ?: return@primaryButton
            challengeStatus.text = "در حال ارسال کد..."
            challengeStatus.visibility = View.VISIBLE
            Thread {
                val ans = FirefoxApi.signInAnswer(id, code)
                runOnUiThread {
                    if (ans != null && ans.optInt("_status") in 200..299) {
                        challengeStatus.text = "✓ کد تأیید شد — در حال ثبت..."
                        startPolling(id)
                    } else {
                        challengeStatus.text = "کد نامعتبر"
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
        container.addView(t.primaryButton(ctx, "ورود") {
            val email = emailInput.text.toString().trim()
            val pass = passInput.text.toString()
            if (email.isEmpty() || pass.isEmpty()) {
                Toast.makeText(ctx, "ایمیل و رمز عبور را وارد کنید", Toast.LENGTH_SHORT).show()
                return@primaryButton
            }
            progressBar.visibility = View.VISIBLE
            statusText.text = "در حال راه‌اندازی هسته..."

            Thread {
                // Ensure Go core is running
                val dataDir2 = java.io.File(filesDir, "firefox-data").apply { mkdirs() }.absolutePath
                FirefoxApi.ensureCoreRunning(dataDir2)

                // Open sign-in proxy so Go core can reach Firefox servers
                // (same proxy used by browser sign-in method)
                if (!proxyOpen) {
                    val proxyResult = FirefoxApi.signInProxyOpen()
                    val proxyAddr = proxyResult?.optString("address", "") ?: ""
                    if (proxyAddr.isNotEmpty()) {
                        proxyOpen = true
                        Log.i(TAG, "Sign-in proxy opened for email login: $proxyAddr")
                    } else {
                        Log.w(TAG, "Failed to open sign-in proxy for email login")
                    }
                }

                runOnUiThread { statusText.text = "در حال ورود..." }

                // Try up to 3 times
                var result: org.json.JSONObject? = null
                for (attempt in 0..2) {
                    result = FirefoxApi.signInStart(email, pass)
                    Log.i(TAG, "signInStart attempt $attempt: status=${result?.optInt("_status")}, step=${result?.optString("step")}, keys=${result?.keys()?.asSequence()?.toList()}")
                    if (result != null) break
                    if (attempt < 2) {
                        runOnUiThread { statusText.text = "تلاش مجدد (${attempt + 2}/3)..." }
                        Thread.sleep(3000)
                    }
                }
                Log.i(TAG, "signInStart result: $result")
                // Log full response for debugging
                Log.i(TAG, "signInStart full response keys: ${result?.keys()?.asSequence()?.toList()}")
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    if (result == null) {
                        statusText.text = "خطای اتصال به هسته — اینترنت یا VPN را بررسی کنید"
                        statusText.setTextColor(Color.RED)
                        return@runOnUiThread
                    }
                    val id = result.optString("id", "")
                    val status = result.optInt("_status", 0)
                    val step = result.optString("step", "")

                    if (status in 200..299 && id.isNotEmpty()) {
                        signInId = id
                        // Save account immediately — don't depend on API sync
                        Thread { saveAccountDirect(email, id) }.start()
                        // Check the step immediately from the response
                        when (step) {
                            "done" -> {
                                Toast.makeText(ctx, "✓ اکانت اضافه شد", Toast.LENGTH_LONG).show()
                                Thread { syncAndFinish() }.start()
                            }
                            "failed" -> {
                                val err = result.optString("error", "خطای ورود")
                                val errCode = result.optString("error_code", "")
                                statusText.text = when (errCode) {
                                    "wrong_password" -> "رمز عبور اشتباه است"
                                    "no_account" -> "حسابی با این ایمیل یافت نشد"
                                    "too_many_attempts" -> "تلاش‌های زیاد — کمی صبر کنید"
                                    else -> "خطا: $err"
                                }
                                statusText.setTextColor(Color.RED)
                            }
                            else -> {
                                // working, need_email_code, captcha, etc.
                                Log.i(TAG, "signInStart initial step: '$step', result: $result")
                                checkSignInState(id, challengeCard, verifyBtn, challengeStatus)
                            }
                        }
                    } else {
                        val err = result.optString("error",
                            result.optString("message", "خطای ورود"))
                        statusText.text = "خطا: $err"
                        statusText.setTextColor(Color.RED)
                    }
                }
            }.start()
        })
    }

    private fun checkSignInState(id: String, challengeCard: View, verifyBtn: View, challengeStatus: TextView) {
        // Start polling immediately — Go core may need time to process
        statusText.text = "در حال ورود..."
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
                        statusText.text = "زمان انتظار تمام شد — دوباره تلاش کنید"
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
                            Toast.makeText(ctx, "✓ اکانت اضافه شد", Toast.LENGTH_LONG).show()
                            Thread { syncAndFinish() }.start()
                        }
                        "failed" -> {
                            pollTimer?.cancel()
                            val err = state.optString("error", "خطای ورود")
                            val errCode = state.optString("error_code", "")
                            statusText.text = when (errCode) {
                                "wrong_password" -> "رمز عبور اشتباه است"
                                "no_account" -> "حسابی با این ایمیل یافت نشد"
                                "too_many_attempts" -> "تلاش‌های زیاد — کمی صبر کنید"
                                "network" -> "خطای شبکه — اتصال اینترنت را بررسی کنید"
                                "dns" -> "خطای DNS — سرور DNS تنظیمات کار نمی‌کند"
                                else -> "خطا: $err"
                            }
                            statusText.setTextColor(Color.RED)
                            progressBar.visibility = View.GONE
                        }
                        "need_email_code" -> {
                            pollTimer?.cancel()
                            val email = state.optString("email", "")
                            statusText.text = if (email.isNotEmpty()) "کد تأیید به $email ارسال شد"
                                else "کد تأیید به ایمیل شما ارسال شد"
                            statusText.setTextColor(t.primaryColor(ctx))
                            progressBar.visibility = View.GONE
                            challengeCard.visibility = View.VISIBLE
                            verifyBtn.visibility = View.VISIBLE
                            challengeStatus.visibility = View.GONE
                        }
                        "need_totp" -> {
                            pollTimer?.cancel()
                            statusText.text = "کد احراز هویت دو مرحله‌ای را وارد کنید"
                            statusText.setTextColor(t.primaryColor(ctx))
                            progressBar.visibility = View.GONE
                            challengeCard.visibility = View.VISIBLE
                            verifyBtn.visibility = View.VISIBLE
                            challengeStatus.visibility = View.GONE
                        }
                        "need_unblock_code" -> {
                            pollTimer?.cancel()
                            statusText.text = "کد رفع مسدودی به ایمیل شما ارسال شد"
                            statusText.setTextColor(t.primaryColor(ctx))
                            progressBar.visibility = View.GONE
                            challengeCard.visibility = View.VISIBLE
                            verifyBtn.visibility = View.VISIBLE
                            challengeStatus.visibility = View.GONE
                        }
                        "working" -> {
                            if (pollCount % 5 == 0) {
                                statusText.text = "در حال پردازش..."
                            }
                        }
                        else -> {
                            // Unknown step — might be captcha or other challenge
                            Log.i(TAG, "Unknown sign-in step: '$step', full state: $state")
                            // If it looks like a challenge, show the input
                            if (step.contains("captcha", true) || step.contains("challenge", true)
                                || step.contains("verify", true) || step.contains("code", true)) {
                                pollTimer?.cancel()
                                val msg = state.optString("message", state.optString("prompt", "کد چالش را وارد کنید"))
                                statusText.text = msg
                                statusText.setTextColor(t.primaryColor(ctx))
                                progressBar.visibility = View.GONE
                                challengeCard.visibility = View.VISIBLE
                                verifyBtn.visibility = View.VISIBLE
                                challengeStatus.visibility = View.GONE
                            } else if (pollCount % 5 == 0) {
                                statusText.text = "وضعیت: $step"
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
        clearWebViewProxy()
        if (proxyOpen) {
            Thread { FirefoxApi.signInProxyClose() }.start()
        }
        super.onDestroy()
    }
}
