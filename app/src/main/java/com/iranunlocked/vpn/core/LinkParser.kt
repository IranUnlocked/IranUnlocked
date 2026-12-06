package com.iranunlocked.vpn.core

import com.iranunlocked.vpn.data.Profile
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64

/**
 * Parses share links: vless://, vmess://, trojan://, ss://, hy2:// / hysteria2://
 * and subscription bodies (plain or base64 list of links).
 */
object LinkParser {

    private val SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://", "hy2://", "hysteria2://")

    /** Extracts every config link found in arbitrary text (clipboard, Telegram message, subscription). */
    fun parseMany(text: String): List<Profile> {
        val body = decodeSubscriptionBody(text)
        val result = ArrayList<Profile>()
        for (line in body.lines()) {
            val starts = LINK_START.findAll(line).map { it.range.first }.toList()
            for ((i, s) in starts.withIndex()) {
                val end = if (i + 1 < starts.size) starts[i + 1] else line.length
                val candidate = line.substring(s, end).trim()
                parse(candidate)?.let { result.add(it) }
            }
        }
        return result
    }

    private val LINK_START = Regex("(?i)(?<![a-z0-9])(vless|vmess|trojan|ss|hy2|hysteria2)://")

    /** Subscription bodies are usually base64 of a newline separated list. */
    fun decodeSubscriptionBody(text: String): String {
        val trimmed = text.trim()
        if (SCHEMES.any { trimmed.contains(it, ignoreCase = true) }) return trimmed
        val decoded = b64(trimmed.replace("\n", "").replace("\r", ""))
        return if (decoded != null && SCHEMES.any { decoded.contains(it, ignoreCase = true) }) decoded else trimmed
    }

    fun parse(link: String): Profile? = try {
        var l = link.trim()
        // text after a space that is not part of the #name belongs to something else
        val hash = l.indexOf('#')
        val head = if (hash >= 0) l.substring(0, hash) else l
        val ws = head.indexOfFirst { it.isWhitespace() }
        if (ws >= 0) l = head.substring(0, ws)
        val lower = l.lowercase()
        when {
            lower.startsWith("vmess://") -> parseVmess(l)
            lower.startsWith("vless://") -> parseStandard(l, "vless")
            lower.startsWith("trojan://") -> parseStandard(l, "trojan")
            lower.startsWith("ss://") -> parseShadowsocks(l)
            lower.startsWith("hy2://") || lower.startsWith("hysteria2://") -> parseHysteria2(l)
            else -> null
        }?.also { it.link = l }
    } catch (e: Exception) {
        null
    }

    // ---------------------------------------------------------------- helpers

    fun b64(s: String): String? {
        var t = s.trim().replace('-', '+').replace('_', '/')
        if (t.isEmpty()) return null
        while (t.length % 4 != 0) t += "="
        return try {
            String(Base64.getDecoder().decode(t), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    fun urlDecode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: Exception) {
        s
    }

    /** Minimal, lenient URI split: scheme://userinfo@host:port/path?query#fragment */
    class Parts(
        val userInfo: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>,
        val fragment: String,
    )

    fun split(link: String): Parts {
        var rest = link.substringAfter("://")
        var fragment = ""
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            fragment = urlDecode(rest.substring(hashIdx + 1))
            rest = rest.substring(0, hashIdx)
        }
        var queryStr = ""
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) {
            queryStr = rest.substring(qIdx + 1)
            rest = rest.substring(0, qIdx)
        }
        rest = rest.trimEnd('/')
        val at = rest.lastIndexOf('@')
        val userInfo = if (at >= 0) urlDecode(rest.substring(0, at)) else ""
        var hostPort = if (at >= 0) rest.substring(at + 1) else rest
        // strip trailing path
        val slash = hostPort.indexOf('/')
        if (slash >= 0) hostPort = hostPort.substring(0, slash)

        val host: String
        val port: Int
        if (hostPort.startsWith("[")) {
            val end = hostPort.indexOf(']')
            host = hostPort.substring(1, end)
            port = hostPort.substring(end + 1).removePrefix(":").toIntOrNull() ?: 443
        } else {
            val c = hostPort.lastIndexOf(':')
            if (c >= 0) {
                host = hostPort.substring(0, c)
                port = hostPort.substring(c + 1).toIntOrNull() ?: 443
            } else {
                host = hostPort
                port = 443
            }
        }

        val query = LinkedHashMap<String, String>()
        if (queryStr.isNotEmpty()) {
            for (pair in queryStr.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                if (eq < 0) query[pair.lowercase()] = ""
                else query[pair.substring(0, eq).lowercase()] = urlDecode(pair.substring(eq + 1))
            }
        }
        return Parts(userInfo, host, port, query, fragment)
    }

    private fun isTrue(v: String?) = v == "1" || v.equals("true", ignoreCase = true)

    /** Applies the common transport/TLS query params used by vless and trojan links. */
    private fun applyQuery(p: Profile, q: Map<String, String>) {
        p.network = normalizeNetwork(q["type"] ?: "tcp")
        p.headerType = q["headertype"] ?: "none"
        p.host = q["host"] ?: ""
        p.path = when (p.network) {
            "grpc" -> q["servicename"] ?: q["path"] ?: ""
            "kcp" -> q["seed"] ?: q["path"] ?: ""
            else -> q["path"] ?: ""
        }
        p.mode = q["mode"] ?: ""
        p.extra = q["extra"] ?: ""
        p.security = (q["security"] ?: p.security).lowercase().ifEmpty { "none" }
        if (p.security == "xtls") p.security = "tls"
        p.sni = q["sni"] ?: q["peer"] ?: ""
        p.alpn = q["alpn"] ?: ""
        p.fingerprint = q["fp"] ?: ""
        p.publicKey = q["pbk"] ?: ""
        p.shortId = q["sid"] ?: ""
        p.spiderX = q["spx"] ?: ""
        p.flow = q["flow"] ?: ""
        p.allowInsecure = isTrue(q["allowinsecure"]) || isTrue(q["insecure"])
    }

    fun normalizeNetwork(n: String): String = when (n.lowercase()) {
        "", "raw", "tcp" -> "tcp"
        "websocket", "ws" -> "ws"
        "splithttp", "xhttp" -> "xhttp"
        "h2", "http" -> "xhttp" // HTTP/2 transport was removed from Xray; xhttp is its replacement
        "mkcp", "kcp" -> "kcp"
        else -> n.lowercase()
    }

    // ---------------------------------------------------------------- protocols

    private fun parseStandard(link: String, protocol: String): Profile {
        val parts = split(link)
        val p = Profile(protocol = protocol)
        p.secret = parts.userInfo
        p.address = parts.host
        p.port = parts.port
        p.security = if (protocol == "trojan") "tls" else "none"
        applyQuery(p, parts.query)
        if (protocol == "vless") p.method = parts.query["encryption"] ?: "none"
        p.name = parts.fragment.ifEmpty { "${parts.host}:${parts.port}" }
        return p
    }

    private fun parseVmess(link: String): Profile? {
        val payload = link.substringAfter("://").substringBefore('#')
        val json = b64(payload) ?: return parseStandard(link, "vmess").also { it.method = "auto" }
        if (!json.trim().startsWith("{")) return null
        val o = JSONObject(json)
        val p = Profile(protocol = "vmess")
        p.name = o.optString("ps").ifEmpty { o.optString("add") }
        p.address = o.optString("add")
        p.port = o.optString("port").trim().toIntOrNull() ?: 443
        p.secret = o.optString("id")
        p.alterId = o.optString("aid").toIntOrNull() ?: 0
        p.method = o.optString("scy").ifEmpty { "auto" }
        p.network = normalizeNetwork(o.optString("net", "tcp"))
        p.headerType = o.optString("type").ifEmpty { "none" }
        p.host = o.optString("host")
        p.path = o.optString("path")
        if (p.network == "grpc") {
            p.mode = if (p.headerType == "multi") "multi" else ""
            p.headerType = "none"
        }
        if (p.network == "xhttp" && p.headerType != "none") {
            p.mode = p.headerType
            p.headerType = "none"
        }
        p.security = o.optString("tls").lowercase().ifEmpty { "none" }
        p.sni = o.optString("sni")
        p.alpn = o.optString("alpn")
        p.fingerprint = o.optString("fp")
        p.allowInsecure = isTrue(o.optString("allowInsecure")) || isTrue(o.optString("insecure"))
        return p
    }

    private fun parseShadowsocks(link: String): Profile? {
        val p = Profile(protocol = "shadowsocks")
        var body = link.substringAfter("://")
        val name = if (body.contains('#')) urlDecode(body.substringAfter('#')) else ""
        body = body.substringBefore('#')

        if (!body.contains('@')) {
            // legacy: ss://base64(method:password@host:port)
            val decoded = b64(body.substringBefore('?')) ?: return null
            val at = decoded.lastIndexOf('@')
            if (at < 0) return null
            val cred = decoded.substring(0, at)
            val hp = split("ss://" + decoded.substring(at + 1))
            p.method = cred.substringBefore(':')
            p.secret = cred.substringAfter(':')
            p.address = hp.host
            p.port = hp.port
        } else {
            // SIP002: ss://base64(method:password)@host:port  (or plain method:password)
            val parts = split("ss://$body")
            val rawUser = body.substring(0, body.lastIndexOf('@'))
            val cred = if (rawUser.contains(':')) urlDecode(rawUser) else (b64(urlDecode(rawUser)) ?: return null)
            p.method = cred.substringBefore(':')
            p.secret = cred.substringAfter(':')
            p.address = parts.host
            p.port = parts.port
        }
        p.network = "tcp"
        p.name = name.ifEmpty { "${p.address}:${p.port}" }
        return p
    }

    private fun parseHysteria2(link: String): Profile {
        val parts = split(link)
        val q = parts.query
        val p = Profile(protocol = "hysteria2")
        p.secret = parts.userInfo
        p.address = parts.host
        p.port = parts.port
        p.security = "tls"
        p.network = "hysteria"
        p.sni = q["sni"] ?: q["peer"] ?: ""
        p.alpn = q["alpn"] ?: "h3"
        p.allowInsecure = isTrue(q["insecure"]) || isTrue(q["allowinsecure"])
        if ((q["obfs"] ?: "").equals("salamander", ignoreCase = true)) p.obfsPassword = q["obfs-password"] ?: ""
        p.name = parts.fragment.ifEmpty { "${parts.host}:${parts.port}" }
        return p
    }
}
