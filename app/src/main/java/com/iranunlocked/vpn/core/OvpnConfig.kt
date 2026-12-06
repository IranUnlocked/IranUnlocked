package com.iranunlocked.vpn.core

import android.content.Context
import com.iranunlocked.vpn.data.Profile
import java.io.File
import java.security.MessageDigest

/** Parsing, storage and sanitising of .ovpn configs. */
object OvpnConfig {

    /** Directives that are dangerous, Windows-only, or conflict with how the app drives OpenVPN. */
    private val DROP = setOf(
        "management", "management-client", "management-hold", "management-query-passwords",
        "management-signal", "management-forget-disconnect", "management-external-key",
        "up", "down", "route-up", "route-pre-down", "ipchange", "script-security", "tls-verify",
        "auth-user-pass-verify", "client-connect", "client-disconnect", "learn-address",
        "user", "group", "daemon", "chroot", "writepid", "log", "log-append", "status", "syslog",
        "plugin", "dev-node", "block-outside-dns", "register-dns", "service", "machine-readable-output",
        "verb", "mute",
    )

    fun looksLikeOvpn(text: String): Boolean {
        val lines = text.lineSequence().map { it.trim() }
        return lines.any { it.startsWith("remote ") } &&
            (text.contains("<ca>") || lines.any { it.startsWith("ca ") || it == "client" || it.startsWith("dev ") })
    }

    private fun directives(text: String): Sequence<List<String>> = sequence {
        var inBlock: String? = null
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (inBlock != null) { if (l == "</$inBlock>") inBlock = null; continue }
            if (l.startsWith("<") && l.endsWith(">") && !l.startsWith("</")) { inBlock = l.trim('<', '>'); continue }
            if (l.isEmpty() || l.startsWith("#") || l.startsWith(";")) continue
            yield(l.split(Regex("\\s+")))
        }
    }

    /** Builds a list entry for a config (the config text itself is stored separately). */
    fun toProfile(text: String, fileName: String?): Profile {
        val remote = directives(text).firstOrNull { it[0] == "remote" }
        val proto = directives(text).firstOrNull { it[0] == "proto" }?.getOrNull(1)
            ?: remote?.getOrNull(3) ?: "udp"
        val friendly = text.lineSequence().firstOrNull { it.startsWith("# OVPN_FRIENDLY_PROFILE_NAME=") }
            ?.substringAfter('=')?.trim()
        val name = friendly?.ifEmpty { null }
            ?: fileName?.substringAfterLast('/')?.removeSuffix(".ovpn")?.removeSuffix(".conf")?.ifEmpty { null }
            ?: remote?.getOrNull(1) ?: "OpenVPN"
        return Profile(
            protocol = "openvpn",
            name = name,
            address = remote?.getOrNull(1) ?: "",
            port = remote?.getOrNull(2)?.toIntOrNull() ?: 1194,
            network = if (proto.startsWith("tcp")) "tcp" else "udp",
            link = "ovpn:" + sha1(text),
        )
    }

    fun needsAuth(text: String): Boolean =
        directives(text).any { it[0] == "auth-user-pass" } && !text.contains("<auth-user-pass>")

    fun isTap(text: String): Boolean = directives(text).any { it[0] == "dev" && it.getOrNull(1)?.startsWith("tap") == true }

    /** Removes unsafe/unsupported lines and appends the management settings the app needs. */
    fun prepare(text: String, managementSocket: String): String {
        val out = StringBuilder()
        var inBlock: String? = null
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (inBlock != null) {
                out.append(raw).append('\n')
                if (l == "</$inBlock>") inBlock = null
                continue
            }
            if (l.startsWith("<") && l.endsWith(">") && !l.startsWith("</")) {
                inBlock = l.trim('<', '>')
                out.append(raw).append('\n')
                continue
            }
            val parts = l.split(Regex("\\s+"))
            val key = parts.firstOrNull()?.removePrefix("--") ?: ""
            when {
                key in DROP -> continue
                key == "auth-user-pass" -> out.append("auth-user-pass\n") // credentials come from the app
                else -> out.append(raw).append('\n')
            }
        }
        out.append("\n# --- added by IranUnlocked ---\n")
        out.append("management ").append(managementSocket).append(" unix\n")
        out.append("management-client\nmanagement-query-passwords\nmanagement-hold\n")
        out.append("machine-readable-output\nallow-recursive-routing\nifconfig-nowarn\n")
        out.append("verb 3\n")
        out.append("setenv IV_GUI_VER \"IranUnlocked\"\n")
        return out.toString()
    }

    /** Quotes a value for the management interface / config syntax. */
    fun escape(s: String): String {
        if (s.isEmpty()) return "\"\""
        val needs = s.any { it.isWhitespace() || it == '"' || it == '\\' || it == '\'' || it == '#' }
        if (!needs) return s
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    // ------------------------------------------------------------ storage

    private fun dir(ctx: Context) = File(ctx.filesDir, "ovpn").apply { mkdirs() }

    fun save(ctx: Context, id: String, text: String) = File(dir(ctx), "$id.ovpn").writeText(text)

    fun read(ctx: Context, id: String): String? = File(dir(ctx), "$id.ovpn").takeIf { it.exists() }?.readText()

    fun delete(ctx: Context, id: String) { File(dir(ctx), "$id.ovpn").delete() }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
