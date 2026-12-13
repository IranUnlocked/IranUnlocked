package com.iranunlocked.admin

import android.os.Bundle
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity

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

        col.addView(AdminUi.button(this, R.string.admin_save) {
            AdminStore.setPrivateKey(this, pk.text.toString())
            AdminStore.setToken(this, token.text.toString())
            AdminStore.setWorkerUrl(this, worker.text.toString())
            AdminStore.setWebhookSecret(this, whSecret.text.toString())
            toast(getString(R.string.admin_saved))
            finish()
        })

        setContentView(screen(R.string.admin_settings, scroll))
    }
}
