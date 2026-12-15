package com.iranunlocked.vpn.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.Activation
import com.iranunlocked.vpn.core.License

/** Activation via the Telegram bot: show device code -> open bot -> paste the signed code. */
class ActivationActivity : BaseActivity() {

    private lateinit var statusView: TextView
    private lateinit var input: EditText

    private fun dp(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(20f), dp(8f), dp(20f), dp(24f))

        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo)
        box.addView(logo, LinearLayout.LayoutParams(dp(96f), dp(96f)))

        statusView = TextView(this)
        statusView.textSize = 13f
        statusView.typeface = Ui.bold(this)
        statusView.gravity = Gravity.CENTER
        statusView.setPadding(0, dp(14f), 0, dp(4f))
        box.addView(statusView)

        val help = TextView(this)
        help.setText(R.string.activation_help)
        help.textSize = 12f
        help.typeface = Ui.regular(this)
        help.setTextColor(getColor(R.color.text_secondary))
        help.setLineSpacing(0f, 1.25f)
        help.setPadding(0, dp(8f), 0, dp(12f))
        box.addView(help)

        // ---- device code card
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.setBackgroundResource(R.drawable.bg_card)
        card.setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        val l1 = TextView(this)
        l1.setText(R.string.device_code)
        l1.textSize = 11f
        l1.typeface = Ui.regular(this)
        l1.setTextColor(getColor(R.color.text_secondary))
        card.addView(l1)
        val code = Activation.formatDeviceCode(License.deviceCode(this))
        val codeView = TextView(this)
        codeView.text = code
        codeView.textSize = 25f
        codeView.typeface = Typeface.MONOSPACE
        codeView.textDirection = View.TEXT_DIRECTION_LTR
        codeView.setTextColor(getColor(R.color.text))
        codeView.setTextIsSelectable(true)
        codeView.setPadding(0, dp(6f), 0, dp(6f))
        card.addView(codeView)
        val copy = TextView(this)
        copy.setText(R.string.copy_link)
        copy.textSize = 11f
        copy.typeface = Ui.bold(this)
        copy.setTextColor(getColor(R.color.primary))
        copy.setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        copy.setBackgroundResource(R.drawable.bg_row)
        copy.setOnClickListener { copyText(code.replace("-", "")); toast(getString(R.string.copied)) }
        card.addView(copy)
        box.addView(card, full())

        // ---- open bot
        box.addView(primaryButton(getString(R.string.get_code_from_bot)) {
            Ui.openTelegram(this, Activation.BOT_USERNAME, License.deviceCode(this))
        }, full(top = 14f))

        // ---- telegram proxy (Telegram is filtered; a proxy is needed before connecting)
        box.addView(secondaryButton(getString(R.string.need_proxy_for_telegram)) {
            startActivity(Intent(this, TelegramProxyActivity::class.java))
        }, full(top = 8f))

        // ---- enter code
        input = EditText(this)
        input.hint = getString(R.string.activation_code_hint)
        input.textDirection = View.TEXT_DIRECTION_LTR
        input.typeface = Typeface.MONOSPACE
        input.textSize = 11f
        input.minLines = 2
        box.addView(input, full(top = 18f))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val paste = secondaryButton(getString(R.string.paste)) {
            clipboardText()?.let { input.setText(Activation.extract(it) ?: it) }
        }
        val activate = primaryButton(getString(R.string.activate)) { tryActivate(input.text.toString()) }
        val lp1 = LinearLayout.LayoutParams(0, dp(52f), 1f); lp1.marginEnd = dp(6f)
        val lp2 = LinearLayout.LayoutParams(0, dp(52f), 1f); lp2.marginStart = dp(6f)
        row.addView(paste, lp1)
        row.addView(activate, lp2)
        box.addView(row, full(top = 10f))

        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(screen(R.string.activation, scroll))
        renderStatus()
    }

    override fun onResume() {
        super.onResume()
        // coming back from Telegram with the code already copied -> fill and try it
        val clip = clipboardText()
        val found = clip?.let { Activation.extract(it) }
        if (found != null && found != store.activationCode && !License.isActive(this)) {
            input.setText(found)
            tryActivate(found)
        }
    }

    private fun tryActivate(text: String) {
        if (text.isBlank()) return
        val r = License.activate(this, text)
        when (r.reason) {
            Activation.Reason.OK -> {
                toast(getString(R.string.activation_ok))
                renderStatus()
                setResult(RESULT_OK)
                finish()
            }
            Activation.Reason.EXPIRED -> toast(getString(R.string.activation_expired))
            Activation.Reason.OTHER_DEVICE -> toast(getString(R.string.activation_other_device))
            Activation.Reason.REVOKED -> toast(getString(R.string.activation_revoked))
            else -> toast(getString(R.string.activation_invalid))
        }
    }

    private fun renderStatus() {
        val st = License.status(this)
        when {
            st.valid -> {
                statusView.text = getString(R.string.active_until, License.formatDate(this, st.expiresAt))
                statusView.setTextColor(getColor(R.color.good))
            }
            st.reason == Activation.Reason.EXPIRED -> {
                statusView.setText(R.string.activation_expired)
                statusView.setTextColor(getColor(R.color.bad))
            }
            else -> {
                statusView.setText(R.string.not_activated)
                statusView.setTextColor(getColor(R.color.bad))
            }
        }
    }

    private fun clipboardText(): String? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(this)?.toString()
    }

    private fun copyText(s: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("code", s))
    }

    private fun full(top: Float = 0f): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(top)
        return lp
    }

    private fun primaryButton(text: String, onClick: () -> Unit): TextView {
        val b = TextView(this)
        b.text = text
        b.gravity = Gravity.CENTER
        b.textSize = 14f
        b.typeface = Ui.bold(this)
        b.setTextColor(0xFFFFFFFF.toInt())
        b.setBackgroundResource(R.drawable.bg_segment_on)
        b.minHeight = dp(52f)
        b.setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        b.setOnClickListener { onClick() }
        return b
    }

    private fun secondaryButton(text: String, onClick: () -> Unit): TextView {
        val b = primaryButton(text, onClick)
        b.setTextColor(getColor(R.color.primary))
        b.setBackgroundResource(R.drawable.bg_chip_active)
        return b
    }
}
