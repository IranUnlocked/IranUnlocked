package com.iranunlocked.admin

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/**
 * Edit key fields of an OpenVPN config stored on GitHub:
 *   - Friendly profile name
 *   - Remote server address & port
 *   - auth-user-pass (username / password) — inline or external
 *   - Toggle: persist key-private (persist-key / persist-tun)
 *   - Toggle: suppress credential prompts (auth-user-pass inline)
 *
 * Also allows saving the edited result back to GitHub or exporting as .ovpn file.
 */
class OvpnEditActivity : BaseActivity() {

    companion object {
        const val EXTRA_FILENAME = "fn"
    }

    private lateinit var container: LinearLayout
    private val token by lazy { AdminStore.token(this) }

    private var fileName = ""
    private var originalText = ""
    private var fileSha: String? = null

    // editable fields
    private lateinit var etFriendlyName: EditText
    private lateinit var etServer: EditText
    private lateinit var etPort: EditText
    private lateinit var etProto: EditText
    private lateinit var etUsername: EditText
    private lateinit var etPassword: EditText
    private lateinit var cbPersistKey: CheckBox
    private lateinit var cbPersistTun: CheckBox
    private lateinit var cbInlineAuth: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fileName = intent.getStringExtra(EXTRA_FILENAME) ?: ""
        if (token.isEmpty() || fileName.isEmpty()) { finish(); return }

        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_ovpn_edit, scroll))

        container.addView(AdminUi.label(this, getString(R.string.admin_working)))
        loadConfig()
    }

    private fun git() = AdminGit(token)

    // ---- load config from GitHub
    private fun loadConfig() {
        Thread {
            try {
                val f = git().getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fileName)
                    ?: error("فایل پیدا نشد")
                val raw = f.text
                fileSha = f.sha
                val plain = com.iranunlocked.vpn.core.CfgCrypt.open(raw)
                main.post {
                    originalText = plain
                    buildForm(plain)
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")); finish() }
            }
        }.start()
    }

    // ---- parse config and build UI
    private fun buildForm(text: String) {
        container.removeAllViews()

        // parse fields from config text
        val friendlyName = extractFriendlyName(text)
        val remote = extractRemote(text)
        val proto = extractProto(text)
        val auth = extractInlineAuth(text)
        val hasPersistKey = hasDirective(text, "persist-key")
        val hasPersistTun = hasDirective(text, "persist-tun")
        val hasInlineAuth = text.contains("<auth-user-pass>")

        // ---- file name (read-only)
        container.addView(AdminUi.label(this, "نام فایل"))
        val tvFile = TextView(this).apply {
            this.text = fileName; textSize = 14f; typeface = Ui.regular(this@OvpnEditActivity)
            setTextColor(getColor(R.color.text))
            textDirection = View.TEXT_DIRECTION_LTR
            val dd = resources.displayMetrics.density
            setPadding((14 * dd).toInt(), (10 * dd).toInt(), (14 * dd).toInt(), (10 * dd).toInt())
            setBackgroundResource(R.drawable.bg_card)
        }
        container.addView(tvFile, lp())

        // ---- friendly name
        container.addView(AdminUi.label(this, "اسم نمایشی (داخل اپلیکیشن)"))
        etFriendlyName = AdminUi.edit(this, "مثلا: سرور آلمان", friendlyName, ltr = true)
        container.addView(etFriendlyName, lp())

        // ---- server
        container.addView(AdminUi.label(this, "آدرس سرور"))
        etServer = AdminUi.edit(this, "example.com", remote.first, ltr = true)
        container.addView(etServer, lp())

        // ---- port
        container.addView(AdminUi.label(this, "پورت"))
        etPort = AdminUi.edit(this, "1194", remote.second, ltr = true)
        etPort.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        container.addView(etPort, lp())

        // ---- protocol
        container.addView(AdminUi.label(this, "پروتکل"))
        etProto = AdminUi.edit(this, "udp / tcp", proto, ltr = true)
        container.addView(etProto, lp())

        // ---- username
        container.addView(AdminUi.label(this, "نام کاربری (auth-user-pass)"))
        etUsername = AdminUi.edit(this, "username", auth.first, ltr = true)
        container.addView(etUsername, lp())

        // ---- password
        container.addView(AdminUi.label(this, "رمز عبور"))
        etPassword = AdminUi.edit(this, "password", auth.second, ltr = true)
        container.addView(etPassword, lp())

        // ---- checkboxes
        cbInlineAuth = checkbox("ذخیره یوزر/پس در کانفیگ (دیگه پرسیده نشه)", hasInlineAuth || auth.first.isNotEmpty())
        container.addView(cbInlineAuth, lp())

        cbPersistKey = checkbox("persist-key (کلید در حافظه بمونه)", hasPersistKey)
        container.addView(cbPersistKey, lp())

        cbPersistTun = checkbox("persist-tun (تانل در حافظه بمونه)", hasPersistTun)
        container.addView(cbPersistTun, lp())

        // ---- test connection button
        container.addView(AdminUi.buttonText(this, "🔌  تست اتصال به سرور") { testConnection() })

        // ---- save button
        container.addView(AdminUi.buttonText(this, "💾  ذخیره تغییرات روی گیت‌هاب") { saveConfig() })

        // ---- export .ovpn button
        container.addView(AdminUi.buttonText(this, "📥  ذخیره به فایل .ovpn") { exportFile() })
    }

    // ---- apply changes and save to GitHub
    private fun saveConfig() {
        val newText = applyChanges(originalText)
        val enc = com.iranunlocked.vpn.core.CfgCrypt.encrypt(newText)

        toast(getString(R.string.admin_working))
        Thread {
            try {
                git().putFile(
                    AdminConfig.SUB_REPO,
                    AdminConfig.OVPN_DIR + fileName,
                    enc, fileSha, "admin: edit $fileName"
                )
                main.post {
                    originalText = newText
                    toast(getString(R.string.admin_saved))
                    setResult(RESULT_OK)
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            }
        }.start()
    }

    // ---- export edited config to Downloads
    private fun exportFile() {
        val newText = applyChanges(originalText)
        try {
            val dir = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS
            )
            val file = java.io.File(dir, fileName)
            file.writeText(newText)
            toast("${getString(R.string.admin_downloaded)}: ${file.absolutePath}")
        } catch (e: Exception) {
            toast(getString(R.string.admin_error, e.message ?: ""))
        }
    }

    // ---- apply edits to original config text
    private fun applyChanges(text: String): String {
        val lines = text.lines().toMutableList()
        val newServer = etServer.text.toString().trim()
        val newPort = etPort.text.toString().trim()
        val newProto = etProto.text.toString().trim()
        val newUser = etUsername.text.toString().trim()
        val newPass = etPassword.text.toString().trim()
        val newFriendly = etFriendlyName.text.toString().trim()
        val wantPersistKey = cbPersistKey.isChecked
        val wantPersistTun = cbPersistTun.isChecked
        val wantInlineAuth = cbInlineAuth.isChecked

        val out = mutableListOf<String>()
        var foundFriendly = false
        var foundRemote = false
        var foundProto = false
        var foundPersistKey = false
        var foundPersistTun = false
        var inAuthBlock = false
        var removedAuthBlock = false
        var foundAuthDirective = false

        for (line in lines) {
            val trimmed = line.trim()

            // skip old inline auth block — we'll re-add if needed
            if (trimmed == "<auth-user-pass>") { inAuthBlock = true; removedAuthBlock = true; continue }
            if (inAuthBlock) { if (trimmed == "</auth-user-pass>") inAuthBlock = false; continue }

            // friendly name comment
            if (trimmed.startsWith("# OVPN_FRIENDLY_PROFILE_NAME=")) {
                out.add("# OVPN_FRIENDLY_PROFILE_NAME=$newFriendly")
                foundFriendly = true; continue
            }

            // remote line
            if (trimmed.startsWith("remote ") && !foundRemote) {
                val parts = trimmed.split(Regex("\\s+"))
                val port = if (newPort.isNotEmpty()) newPort else parts.getOrNull(2) ?: "1194"
                val proto2 = if (parts.size >= 4) " ${parts[3]}" else ""
                out.add("remote $newServer $port$proto2")
                foundRemote = true; continue
            }

            // proto line
            if (trimmed.startsWith("proto ") && !foundProto) {
                out.add("proto $newProto")
                foundProto = true; continue
            }

            // persist-key
            if (trimmed == "persist-key") { foundPersistKey = true; if (!wantPersistKey) continue }

            // persist-tun
            if (trimmed == "persist-tun") { foundPersistTun = true; if (!wantPersistTun) continue }

            // auth-user-pass directive (without inline block)
            if (trimmed == "auth-user-pass") { foundAuthDirective = true; continue }

            out.add(line)
        }

        // add friendly name if not found
        if (!foundFriendly && newFriendly.isNotEmpty()) {
            // add after "client" line or at beginning
            val clientIdx = out.indexOfFirst { it.trim() == "client" }
            if (clientIdx >= 0) out.add(clientIdx + 1, "# OVPN_FRIENDLY_PROFILE_NAME=$newFriendly")
            else out.add(0, "# OVPN_FRIENDLY_PROFILE_NAME=$newFriendly")
        }

        // add persist-key / persist-tun if wanted and not found
        if (wantPersistKey && !foundPersistKey) out.add("persist-key")
        if (wantPersistTun && !foundPersistTun) out.add("persist-tun")

        // handle auth-user-pass
        if (wantInlineAuth && newUser.isNotEmpty()) {
            // add inline auth block before the last line
            out.add("auth-user-pass")
            out.add("<auth-user-pass>")
            out.add(newUser)
            out.add(newPass)
            out.add("</auth-user-pass>")
        } else if (newUser.isEmpty() && newPass.isEmpty()) {
            // no credentials — don't add auth-user-pass directive
        } else {
            // external auth — just the directive so OpenVPN asks
            out.add("auth-user-pass")
        }

        return out.joinToString("\n")
    }

    // ---- parsers

    private fun extractFriendlyName(text: String): String =
        text.lineSequence()
            .firstOrNull { it.startsWith("# OVPN_FRIENDLY_PROFILE_NAME=") }
            ?.substringAfter('=')?.trim() ?: ""

    private fun extractRemote(text: String): Pair<String, String> {
        val line = text.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("remote ") } ?: return "" to ""
        val parts = line.split(Regex("\\s+"))
        return (parts.getOrNull(1) ?: "") to (parts.getOrNull(2) ?: "1194")
    }

    private fun extractProto(text: String): String {
        val line = text.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("proto ") } ?: return "udp"
        return line.split(Regex("\\s+")).getOrNull(1) ?: "udp"
    }

    private fun extractInlineAuth(text: String): Pair<String, String> {
        val match = Regex("(?s)<auth-user-pass>(.*?)</auth-user-pass>").find(text) ?: return "" to ""
        val lines = match.groupValues[1].lines().map { it.trim() }.filter { it.isNotEmpty() }
        return (lines.getOrNull(0) ?: "") to (lines.getOrNull(1) ?: "")
    }

    private fun hasDirective(text: String, name: String): Boolean =
        text.lineSequence().any { it.trim() == name }

    // ---- UI helpers

    private fun checkbox(label: String, checked: Boolean): CheckBox {
        val cb = CheckBox(this)
        cb.text = label
        cb.isChecked = checked
        cb.textSize = 13f
        cb.typeface = Ui.regular(this)
        cb.setTextColor(getColor(R.color.text))
        val dd = resources.displayMetrics.density
        cb.setPadding((8 * dd).toInt(), (4 * dd).toInt(), (8 * dd).toInt(), (4 * dd).toInt())
        return cb
    }

    private fun lp(): LayoutParams {
        val dd = resources.displayMetrics.density
        val p = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        p.setMargins(0, (2 * dd).toInt(), 0, (4 * dd).toInt())
        return p
    }

    // ---- test connection (TCP socket connect to server:port)
    private fun testConnection() {
        val server = etServer.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull() ?: 1194
        if (server.isEmpty()) { toast("آدرس سرور خالیه"); return }

        toast("تست اتصال به $server:$port ...")
        Thread {
            val start = System.currentTimeMillis()
            try {
                val socket = java.net.Socket()
                socket.connect(java.net.InetSocketAddress(server, port), 5000)
                val elapsed = System.currentTimeMillis() - start
                socket.close()

                // also resolve IP
                val ip = try { java.net.InetAddress.getByName(server).hostAddress } catch (_: Exception) { "?" }

                main.post {
                    toast("✅ اتصال موفق — ${elapsed}ms\nIP: $ip")
                }
            } catch (e: Exception) {
                val elapsed = System.currentTimeMillis() - start
                main.post {
                    toast("❌ خطا — ${elapsed}ms\n${e.message ?: "timeout"}")
                }
            }
        }.start()
    }
}
