package com.iranunlocked.vpn.data

import android.net.Uri

/** A Telegram MTProto / web proxy parsed from a t.me/proxy, t.me/webproxy or tg://proxy link. */
data class TgProxy(
    val server: String,
    val port: Int,      // 0 for webproxy (worker); ping falls back to 443
    val secret: String,
    val raw: String,    // original link, used to open in Telegram
    val web: Boolean,
) {
    val id: String get() = "$server:$port:$secret"
    val pingPort: Int get() = if (port > 0) port else 443

    /** tg:// URL — only Telegram handles this scheme, so it opens Telegram directly (not a browser). */
    val tgLink: String get() = "tg://proxy?server=$server&port=$pingPort&secret=${Uri.encode(secret)}"

    @Volatile var delay: Int = UNTESTED

    companion object {
        const val UNTESTED = -2
        const val FAIL = -1

        fun parseLine(raw: String): TgProxy? {
            val line = raw.trim()
            val low = line.lowercase()
            val web = low.contains("webproxy")
            if (!low.contains("proxy?")) return null
            val q = line.substringAfter('?', "")
            if (q.isEmpty()) return null
            var server = ""; var port = 0; var secret = ""
            for (kv in q.split('&')) {
                val i = kv.indexOf('=')
                if (i < 0) continue
                val k = kv.substring(0, i).lowercase()
                val v = try { Uri.decode(kv.substring(i + 1)) } catch (_: Exception) { kv.substring(i + 1) }
                when (k) {
                    "server" -> server = v.trim().trimEnd('.')
                    "port" -> port = v.toIntOrNull() ?: 0
                    "secret" -> secret = v
                }
            }
            if (server.isEmpty() || secret.isEmpty()) return null
            if (!web && port <= 0) return null
            return TgProxy(server, port, secret, line, web)
        }

        fun parseMany(text: String): List<TgProxy> =
            text.lines().mapNotNull { parseLine(it) }
    }
}
