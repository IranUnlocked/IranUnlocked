package com.iranunlocked.vpn.ui

import android.annotation.SuppressLint
import android.app.Activity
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
 * Firefox Accounts (FxA) browser sign-in page.
 * Uses FirefoxTheme for consistent light/dark support.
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

    private lateinit var webView: WebView
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private var sessionCaptured = false
    private val ctx get() = this as android.content.Context
    private val t get() = FirefoxTheme

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = t.rootLayout(ctx)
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

        // ---- WebView
        webView = WebView(this).apply {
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
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    progressBar.visibility = View.GONE
                    statusText.text = "ایمیل و رمز عبور فایرفاکس خود را وارد کنید"
                    view?.evaluateJavascript(HOOK_JS, null)
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?,
                                             error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        statusText.text = "خطا در بارگذاری صفحه. اینترنت خود را بررسی کنید."
                        statusText.setTextColor(Color.RED)
                    }
                }
            }

            val email = intent?.getStringExtra("email") ?: ""
            loadUrl(loginUrl(email))
        }
        root.addView(webView)

        setContentView(root)
    }

    private fun onSessionCaptured(email: String, sessionToken: String) {
        statusText.text = "✓ ورود موفق — در حال ثبت اکانت..."
        statusText.setTextColor(0xFF4CAF50.toInt())
        progressBar.visibility = View.VISIBLE

        Thread {
            try {
                val result = FirefoxApi.signInBrowser(email, sessionToken)
                val ok = result != null && (result.optInt("_status") in 200..299)
                runOnUiThread {
                    if (ok) {
                        Toast.makeText(this, "✓ اکانت $email اضافه شد", Toast.LENGTH_LONG).show()
                        setResult(RESULT_OK)
                        finish()
                    } else {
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

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
