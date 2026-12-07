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
        // removed in OpenVPN 2.5-2.7 (fatal there); OpenVPN Connect ignores them, so we do too
        "client-cert-not-required", "no-replay", "compat-names", "no-name-remapping", "opt-verify",
        "ncp-disable", "tls-remote", "max-routes",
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

    /** Username/password from an inline <auth-user-pass> block, if present. */
    fun inlineAuth(text: String): Pair<String, String>? {
        val block = Regex("(?s)<auth-user-pass>(.*?)</auth-user-pass>").find(text)?.groupValues?.get(1) ?: return null
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 2) return null
        return lines[0] to lines[1]
    }

    /**
     * OpenVPN 2.x only accepts a fixed set of protocol tokens on `proto` / `remote` lines.
     * CyberGhost (and some others) emit `udp-client`, which OpenVPN 3 (the Connect app) tolerates
     * but the 2.x engine we bundle rejects as "bad protocol" — making the whole config fail to load.
     * Map the unsupported `udp*-client`/`udp*-server` forms back to the plain `udp*` the engine knows.
     * tcp-client / tcp-server are valid and left untouched.
     */
    private fun fixProto(p: String): String = when (p.lowercase()) {
        "udp-client", "udp-server" -> "udp"
        "udp4-client", "udp4-server" -> "udp4"
        "udp6-client", "udp6-server" -> "udp6"
        else -> p
    }

    fun needsAuth(text: String): Boolean =
        directives(text).any { it[0] == "auth-user-pass" } && !text.contains("<auth-user-pass>")

    fun isTap(text: String): Boolean = directives(text).any { it[0] == "dev" && it.getOrNull(1)?.startsWith("tap") == true }

    /** Removes unsafe/unsupported lines and appends the management settings the app needs. */
    fun prepare(text: String, managementSocket: String): String {
        val out = StringBuilder()
        val inlineAuth = text.contains("<auth-user-pass>")
        // a client certificate without its private key is fatal in OpenVPN 2.x; servers that
        // ship such files don't require client certs (OpenVPN Connect ignores it), so drop it
        val hasKey = text.contains("<key>") || text.contains("<pkcs12>") ||
            directives(text).any { it[0] == "key" || it[0] == "pkcs12" }
        val dropBlocks = if (hasKey) emptySet() else setOf("cert")
        var inBlock: String? = null
        var skipping = false
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (inBlock != null) {
                if (!skipping) out.append(raw).append('\n')
                if (l == "</$inBlock>") { inBlock = null; skipping = false }
                continue
            }
            if (l.startsWith("<") && l.endsWith(">") && !l.startsWith("</")) {
                inBlock = l.trim('<', '>')
                skipping = inBlock in dropBlocks
                if (!skipping) out.append(raw).append('\n')
                continue
            }
            val parts = l.split(Regex("\\s+"))
            val key = parts.firstOrNull()?.removePrefix("--") ?: ""
            when {
                key in DROP -> continue
                key == "cert" && !hasKey -> continue
                // credentials: from the inline <auth-user-pass> block if present, else asked by the app
                key == "auth-user-pass" -> if (!inlineAuth) out.append("auth-user-pass\n")
                key == "allow-compression" && parts.getOrNull(1) == "yes" -> out.append("allow-compression asym\n")
                // normalise unsupported protocol tokens (e.g. CyberGhost's udp-client)
                key == "proto" && parts.size >= 2 ->
                    out.append("proto ").append(fixProto(parts[1])).append('\n')
                key == "remote" && parts.size >= 4 -> {
                    val fixed = parts.toMutableList(); fixed[3] = fixProto(parts[3])
                    out.append(fixed.joinToString(" ")).append('\n')
                }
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

    // Profile files are encrypted on disk (AES-GCM via Crypt). "<id>.ovpn" is the
    // legacy plaintext name, migrated to "<id>.enc" on first read.
    private fun encFile(ctx: Context, id: String) = File(dir(ctx), "$id.enc")
    private fun legacyFile(ctx: Context, id: String) = File(dir(ctx), "$id.ovpn")

    fun save(ctx: Context, id: String, text: String) {
        Crypt.writeText(encFile(ctx, id), text)
        legacyFile(ctx, id).delete()
    }

    fun read(ctx: Context, id: String): String? {
        Crypt.migrate(legacyFile(ctx, id), encFile(ctx, id))
        return Crypt.readText(encFile(ctx, id))
    }

    fun delete(ctx: Context, id: String) {
        encFile(ctx, id).delete()
        legacyFile(ctx, id).delete()
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
