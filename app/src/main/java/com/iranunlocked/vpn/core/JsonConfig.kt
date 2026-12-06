package com.iranunlocked.vpn.core

import com.iranunlocked.vpn.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest

/**
 * Imports a standard Xray/V2Ray JSON config: finds the proxy outbound(s) and maps them
 * to Profiles. Handles vless/vmess (vnext), trojan/shadowsocks (servers), wireguard, and
 * the common stream settings (tcp/ws/grpc/httpupgrade/xhttp, tls/reality).
 */
object JsonConfig {

    private val SKIP = setOf("freedom", "blackhole", "dns", "dokodemo-door", "loopback")

    fun looksLike(text: String): Boolean {
        val t = text.trimStart()
        return (t.startsWith("{") || t.startsWith("[")) &&
            (t.contains("\"outbounds\"") || t.contains("\"protocol\""))
    }

    fun parse(text: String, name: String?): List<Profile> {
        val root = try { JSONTokener(text).nextValue() } catch (_: Exception) { return emptyList() }
        val out = ArrayList<Profile>()
        for (ob in outbounds(root)) {
            try { parseOutbound(ob, name)?.let { out.add(it) } } catch (_: Exception) { }
        }
        return out
    }

    private fun outbounds(root: Any?): List<JSONObject> {
        val list = ArrayList<JSONObject>()
        fun fromObject(o: JSONObject) {
            when {
                o.has("outbounds") -> o.optJSONArray("outbounds")?.let { for (i in 0 until it.length()) it.optJSONObject(i)?.let(list::add) }
                o.has("protocol") -> list.add(o)
            }
        }
        when (root) {
            is JSONObject -> fromObject(root)
            is JSONArray -> for (i in 0 until root.length()) root.optJSONObject(i)?.let { fromObject(it) }
        }
        return list
    }

    private fun parseOutbound(ob: JSONObject, name: String?): Profile? {
        val proto = ob.optString("protocol")
        if (proto.isEmpty() || proto in SKIP) return null
        val s = ob.optJSONObject("settings") ?: JSONObject()
        val p = Profile(name = ob.optString("tag").takeIf { it.isNotEmpty() && it != "proxy" } ?: (name ?: ""))

        when (proto) {
            "vless", "vmess" -> {
                val node = s.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val user = node.optJSONArray("users")?.optJSONObject(0) ?: return null
                p.protocol = proto
                p.address = node.optString("address"); p.port = node.optInt("port", 443)
                p.secret = user.optString("id")
                p.method = if (proto == "vless") user.optString("encryption", "none") else user.optString("security", "auto")
                p.flow = user.optString("flow")
                stream(ob.optJSONObject("streamSettings"), p)
            }
            "trojan" -> {
                val node = s.optJSONArray("servers")?.optJSONObject(0) ?: return null
                p.protocol = "trojan"
                p.address = node.optString("address"); p.port = node.optInt("port", 443)
                p.secret = node.optString("password")
                stream(ob.optJSONObject("streamSettings"), p)
            }
            "shadowsocks" -> {
                val node = s.optJSONArray("servers")?.optJSONObject(0) ?: return null
                p.protocol = "shadowsocks"
                p.address = node.optString("address"); p.port = node.optInt("port", 443)
                p.method = node.optString("method"); p.secret = node.optString("password")
            }
            "wireguard" -> {
                val peer = s.optJSONArray("peers")?.optJSONObject(0) ?: return null
                p.protocol = "wireguard"
                val ep = peer.optString("endpoint")
                p.address = ep.substringBeforeLast(':').trim('[', ']')
                p.port = ep.substringAfterLast(':').toIntOrNull() ?: 51820
                p.secret = s.optString("secretKey")
                p.publicKey = peer.optString("publicKey")
                p.obfsPassword = peer.optString("preSharedKey")
                p.host = jsonArrayToCsv(s.optJSONArray("address"))
                p.alterId = s.optInt("mtu", 1420)
                p.shortId = jsonArrayToCsv(s.optJSONArray("reserved"))
            }
            else -> return null
        }
        if (p.address.isEmpty()) return null
        if (p.name.isEmpty()) p.name = p.address
        p.link = "json://" + sha(proto + p.address + p.port + p.secret + p.publicKey)
        return p
    }

    private fun stream(ss: JSONObject?, p: Profile) {
        if (ss == null) return
        p.network = ss.optString("network", "tcp")
        p.security = ss.optString("security", "none")
        ss.optJSONObject("tlsSettings")?.let { t ->
            p.sni = t.optString("serverName", p.sni)
            p.alpn = jsonArrayToCsv(t.optJSONArray("alpn"))
            p.fingerprint = t.optString("fingerprint", p.fingerprint)
            p.allowInsecure = t.optBoolean("allowInsecure", false)
        }
        ss.optJSONObject("realitySettings")?.let { r ->
            p.sni = r.optString("serverName", p.sni)
            p.publicKey = r.optString("publicKey", p.publicKey)
            p.shortId = r.optString("shortId", p.shortId)
            p.fingerprint = r.optString("fingerprint", p.fingerprint)
            p.spiderX = r.optString("spiderX", p.spiderX)
        }
        when (p.network) {
            "ws", "httpupgrade" -> ss.optJSONObject(p.network + "Settings")?.let {
                p.path = it.optString("path", "/")
                p.host = it.optString("host").ifEmpty { it.optJSONObject("headers")?.optString("Host") ?: "" }
            }
            "grpc" -> ss.optJSONObject("grpcSettings")?.let {
                p.path = it.optString("serviceName"); p.mode = if (it.optBoolean("multiMode")) "multi" else "gun"
            }
            "xhttp", "splithttp" -> ss.optJSONObject(p.network + "Settings")?.let {
                p.path = it.optString("path", "/"); p.host = it.optString("host"); p.mode = it.optString("mode")
                p.network = "xhttp"
            }
            "tcp" -> ss.optJSONObject("tcpSettings")?.optJSONObject("header")?.let { h ->
                if (h.optString("type") == "http") {
                    p.headerType = "http"
                    val req = h.optJSONObject("request")
                    p.path = req?.optJSONArray("path")?.optString(0) ?: "/"
                    p.host = req?.optJSONObject("headers")?.optJSONArray("Host")?.optString(0) ?: ""
                }
            }
        }
    }

    private fun jsonArrayToCsv(a: JSONArray?): String {
        if (a == null) return ""
        val sb = StringBuilder()
        for (i in 0 until a.length()) { if (i > 0) sb.append(','); sb.append(a.opt(i)?.toString() ?: "") }
        return sb.toString()
    }

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
