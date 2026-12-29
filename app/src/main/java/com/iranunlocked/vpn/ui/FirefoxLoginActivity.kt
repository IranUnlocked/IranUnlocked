package com.iranunlocked.vpn.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.FirefoxApi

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

        private const val FIREFOX_UA =
            "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

        private const val HOOK_JS = """
(function() {
  if (window.__iuHooked) return;
  window.__iuHooked = true;
  var onChannel = function(e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch(e) { return; } }
    if (!d || !d.message) return;
    var cmd = d.message.command;
    var data = d.message.data || {};
    var id = d.id;
    var messageId = d.message.messageId;
    if (cmd === 'fxaccounts:fxa_status') {
      var reply = { id: id, message: { messageId: messageId, command: cmd,
        data: { capabilities: {}, signedInUser: null } } };
      window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: reply }));
      document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: reply }));
    } else if (cmd === 'fxaccounts:can_link_account') {
      var reply2 = { id: id, message: { messageId: messageId, command: cmd,
        data: { ok: true } } };
      window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: reply2 }));
      document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: reply2 }));
    } else if (cmd === 'fxaccounts:login' || cmd === 'fxaccounts:oauth_login') {
      var token = data.sessionToken || data.token || '';
      var email = data.email || '';
      if (token && token.length >= 32) {
        window.__iuBridge.onLogin(email, token);
      }
    }
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
})();
"""
    }

    private var webView: WebView? = null
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var rootContainer: LinearLayout
    private var sessionCaptured = false
    private var proxyOpen = false
    private var proxySet = false
    private val ctx get() = this as android.content.Context
    private val t get() = FirefoxTheme

    // Sign-in polling
    private var signInId: String? = null
    private var pollTimer: java.util.Timer? = null

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
            val dataDir = filesDir.absolutePath
            FirefoxApi.ensureCoreRunning(dataDir)

            // Open Go core sign-in proxy
            val proxyResult = FirefoxApi.signInProxyOpen()
            val proxyAddr = proxyResult?.optString("address", "") ?: ""
            runOnUiThread {
                if (proxyAddr.isNotEmpty()) {
                    proxyOpen = true
                    statusText.text = "در حال اتصال به پروکسی..."
                    setWebViewProxy(proxyAddr) {
                        proxySet = it
                        loadWebView()
                    }
                } else {
                    // No proxy available, load directly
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

            addJavascriptInterface(object {
                @JavascriptInterface
                fun onLogin(email: String, sessionToken: String) {
                    Log.i(TAG, "FxA login captured: email=$email token=${sessionToken.take(8)}...")
                    if (!sessionCaptured) {
                        sessionCaptured = true
                        post { onSessionCaptured(email, sessionToken) }
                    }
                }
            }, "__iuBridge")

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
                        statusText.text = "خطا در بارگذاری صفحه"
                        statusText.setTextColor(Color.RED)
                    }
                }
            }

            val email = intent?.getStringExtra("email") ?: ""
            loadUrl(loginUrl(email))
        }
        rootContainer.addView(webView)
    }

    private fun onSessionCaptured(email: String, sessionToken: String) {
        statusText.text = "✓ ورود موفق — در حال ثبت اکانت..."
        statusText.setTextColor(0xFF4CAF50.toInt())
        progressBar.visibility = View.VISIBLE

        Thread {
            try {
                val result = FirefoxApi.signInBrowser(email, sessionToken)
                val ok = result != null && (result.optInt("_status") in 200..299)

                if (ok) {
                    // Start polling sign-in state
                    val id = result?.optString("id", "") ?: ""
                    if (id.isNotEmpty()) {
                        signInId = id
                        startPolling(id)
                    } else {
                        runOnUiThread {
                            Toast.makeText(ctx, "✓ اکانت $email اضافه شد", Toast.LENGTH_LONG).show()
                            setResult(RESULT_OK)
                            finish()
                        }
                    }
                } else {
                    runOnUiThread {
                        val err = result?.optString("error", "خطای نامشخص") ?: "خطای ارتباط"
                        statusText.text = "خطا: $err"
                        statusText.setTextColor(Color.RED)
                        progressBar.visibility = View.GONE
                        sessionCaptured = false
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "خطا: ${e.message}"
                    statusText.setTextColor(Color.RED)
                    progressBar.visibility = View.GONE
                    sessionCaptured = false
                }
            }
        }.start()
    }

    private fun startPolling(id: String) {
        pollTimer = java.util.Timer()
        pollTimer?.schedule(object : java.util.TimerTask() {
            override fun run() {
                val state = FirefoxApi.signInGet(id)
                if (state != null) {
                    val finished = state.optBoolean("finished", false) ||
                        state.optString("status", "") == "ready"
                    if (finished) {
                        pollTimer?.cancel()
                        runOnUiThread {
                            Toast.makeText(ctx, "✓ اکانت اضافه شد", Toast.LENGTH_LONG).show()
                            setResult(RESULT_OK)
                            finish()
                        }
                    }
                }
            }
        }, 1000, 1000)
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
            setPadding(t.dp(ctx, 12), t.dp(ctx, 10), t.dp(ctx, 12), t.dp(ctx, 10))
            val bg = android.graphics.drawable.GradientDrawable().apply {
                setColor(t.chipOff(ctx)); cornerRadius = t.dp(ctx, 8).toFloat()
                if (!t.isDark(ctx)) setStroke(1, t.cardBorder(ctx))
            }
            background = bg
        }
        formCard.addView(passInput)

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
                FirefoxApi.ensureCoreRunning(filesDir.absolutePath)
                runOnUiThread { statusText.text = "در حال ورود..." }
                val result = FirefoxApi.signInStart(email, pass)
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    if (result == null) {
                        statusText.text = "هسته Firefox فعال نیست"
                        statusText.setTextColor(Color.RED)
                        return@runOnUiThread
                    }
                    val id = result.optString("id", "")
                    val status = result.optInt("_status", 0)

                    if (status in 200..299 && id.isNotEmpty()) {
                        signInId = id
                        // Check if challenge needed
                        checkSignInState(id, challengeCard, verifyBtn, challengeStatus)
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
        Thread {
            val state = FirefoxApi.signInGet(id)
            runOnUiThread {
                if (state == null) {
                    statusText.text = "خطا در دریافت وضعیت"
                    statusText.setTextColor(Color.RED)
                    return@runOnUiThread
                }
                val finished = state.optBoolean("finished", false) ||
                    state.optString("status", "") == "ready"
                if (finished) {
                    Toast.makeText(ctx, "✓ اکانت اضافه شد", Toast.LENGTH_LONG).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    // Challenge required (email code, TOTP, etc.)
                    statusText.text = "کد تأیید به ایمیل شما ارسال شد"
                    statusText.setTextColor(t.primaryColor(ctx))
                    challengeCard.visibility = View.VISIBLE
                    verifyBtn.visibility = View.VISIBLE
                    challengeStatus.visibility = View.GONE
                }
            }
        }.start()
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
        if (id != null) {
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
