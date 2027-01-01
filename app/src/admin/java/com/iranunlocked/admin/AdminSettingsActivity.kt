package com.iranunlocked.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import org.json.JSONObject

/** Stores the private key (JWK) and GitHub token, encrypted on the device. */
class AdminSettingsActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)

        col.addView(AdminUi.label(this, getString(R.string.admin_pk)))
        val pk = AdminUi.edit(this, "{\"kty\":\"EC\",\"crv\":\"P-256\",\"d\":\"…\",…}", AdminStore.privateKey(this), multiline = true, ltr = true)
        col.addView(pk)

        col.addView(AdminUi.label(this, getString(R.string.admin_token)))
        val token = AdminUi.edit(this, "ghp_…", AdminStore.token(this), multiline = false, ltr = true)
        col.addView(token)

        col.addView(AdminUi.label(this, getString(R.string.admin_worker_url)))
        val worker = AdminUi.edit(this, "https://your-worker.workers.dev", AdminStore.workerUrl(this), multiline = false, ltr = true)
        col.addView(worker)

        col.addView(AdminUi.label(this, getString(R.string.admin_webhook_secret)))
        val whSecret = AdminUi.edit(this, "WEBHOOK_SECRET", AdminStore.webhookSecret(this), multiline = false, ltr = true)
        col.addView(whSecret)

        col.addView(AdminUi.label(this, "Admin Secret"))
        val admSecret = AdminUi.edit(this, "ADMIN_SECRET (خالی = استفاده از Webhook Secret)", AdminStore.adminSecret(this), multiline = false, ltr = true)
        col.addView(admSecret)

        // ---- AMB Decoder keys
        col.addView(AdminUi.label(this, "🔑 کلید خوانش AMB (AW_READER)"))
        val ambReader = AdminUi.edit(this, "base64url (خالی = پیش‌فرض)", AdminStore.ambReaderKey(this), multiline = false, ltr = true)
        col.addView(ambReader)

        col.addView(AdminUi.label(this, "🔑 کلید پابلیشر AMB (JWK JSON)"))
        val ambPub = AdminUi.edit(this, "{\"kty\":\"EC\",\"x\":\"…\",\"y\":\"…\",\"crv\":\"P-256\"}", AdminStore.ambPublisherKey(this), multiline = true, ltr = true)
        col.addView(ambPub)

        col.addView(AdminUi.label(this, "🔑 رمز عبور AMB"))
        val ambPass = AdminUi.edit(this, "password (خالی = بدون رمز)", AdminStore.ambPassword(this), multiline = false, ltr = true)
        col.addView(ambPass)

        // ---- App lock PIN
        col.addView(AdminUi.label(this, "🔒 رمز ورود اپ ادمین"))
        val currentPin = AdminStore.appPin(this)
        val pinField = AdminUi.edit(this, "رمز عبور (خالی = غیرفعال)", currentPin, multiline = false, ltr = true)
        pinField.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        col.addView(pinField)

        val pinStatus = android.widget.TextView(this)
        pinStatus.text = if (currentPin.isNotEmpty()) "✅ قفل فعال است" else "🔓 قفل غیرفعال"
        pinStatus.textSize = 12f
        pinStatus.typeface = com.iranunlocked.vpn.ui.Ui.regular(this)
        pinStatus.setTextColor(getColor(R.color.text_secondary))
        pinStatus.setPadding(0, 0, 0, (8 * resources.displayMetrics.density).toInt())
        col.addView(pinStatus)

        col.addView(AdminUi.button(this, R.string.admin_save) {
            AdminStore.setPrivateKey(this, pk.text.toString())
            AdminStore.setToken(this, token.text.toString())
            AdminStore.setWorkerUrl(this, worker.text.toString())
            AdminStore.setWebhookSecret(this, whSecret.text.toString())
            AdminStore.setAdminSecret(this, admSecret.text.toString())
            AdminStore.setAmbReaderKey(this, ambReader.text.toString())
            AdminStore.setAmbPublisherKey(this, ambPub.text.toString())
            AdminStore.setAmbPassword(this, ambPass.text.toString())
            AdminStore.setAppPin(this, pinField.text.toString().trim())
            if (pinField.text.toString().trim().isNotEmpty()) {
                AdminLockActivity.unlocked = true // don't lock out immediately after setting
            }
            AdminLog.log(this, if (pinField.text.toString().trim().isNotEmpty()) "فعالسازی قفل ادمین" else "غیرفعالسازی قفل ادمین")
            toast(getString(R.string.admin_saved))
            finish()
        })

        // ---- backup / restore
        col.addView(AdminUi.label(this, getString(R.string.admin_backup_title)))

        col.addView(AdminUi.button(this, R.string.admin_backup_export) {
            val json = JSONObject()
            json.put("pk", pk.text.toString())
            json.put("token", token.text.toString())
            json.put("worker", worker.text.toString())
            json.put("wh", whSecret.text.toString())
            json.put("adminSecret", admSecret.text.toString())
            json.put("amb_reader", ambReader.text.toString())
            json.put("amb_pub", ambPub.text.toString())
            json.put("amb_pass", ambPass.text.toString())
            json.put("pin", pinField.text.toString())
            val clip = getSystemService(ClipboardManager::class.java)
            clip.setPrimaryClip(ClipData.newPlainText("admin-backup", json.toString()))
            toast(getString(R.string.admin_backup_copied))
        })

        col.addView(AdminUi.button(this, R.string.admin_backup_import) {
            try {
                val clip = getSystemService(ClipboardManager::class.java)
                val text = clip.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                val json = JSONObject(text)
                pk.setText(json.optString("pk", ""))
                token.setText(json.optString("token", ""))
                worker.setText(json.optString("worker", ""))
                whSecret.setText(json.optString("wh", ""))
                admSecret.setText(json.optString("adminSecret", ""))
                ambReader.setText(json.optString("amb_reader", ""))
                ambPub.setText(json.optString("amb_pub", ""))
                ambPass.setText(json.optString("amb_pass", ""))
                pinField.setText(json.optString("pin", ""))
                // auto-save
                AdminStore.setPrivateKey(this, pk.text.toString())
                AdminStore.setToken(this, token.text.toString())
                AdminStore.setWorkerUrl(this, worker.text.toString())
                AdminStore.setWebhookSecret(this, whSecret.text.toString())
                AdminStore.setAdminSecret(this, admSecret.text.toString())
                AdminStore.setAmbReaderKey(this, ambReader.text.toString())
                AdminStore.setAmbPublisherKey(this, ambPub.text.toString())
                AdminStore.setAmbPassword(this, ambPass.text.toString())
                AdminStore.setAppPin(this, pinField.text.toString().trim())
                toast(getString(R.string.admin_backup_restored))
            } catch (_: Exception) {
                toast(getString(R.string.admin_backup_invalid))
            }
        })

        setContentView(screen(R.string.admin_settings, scroll))
    }
}
