package com.iranunlocked.vpn.data

import org.json.JSONObject
import java.util.UUID

/** One server config (vless / vmess / trojan / shadowsocks / hysteria2). */
data class Profile(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var protocol: String = "vless",
    var address: String = "",
    var port: Int = 443,
    /** UUID for vless/vmess, password for trojan/ss/hysteria2 */
    var secret: String = "",
    /** vmess security / ss method / vless encryption */
    var method: String = "",
    var flow: String = "",
    var alterId: Int = 0,
    /** tcp, ws, grpc, httpupgrade, xhttp, kcp, quic */
    var network: String = "tcp",
    var headerType: String = "none",
    var host: String = "",
    var path: String = "",
    /** xhttp mode or grpc mode ("multi"/"gun") */
    var mode: String = "",
    var extra: String = "",
    /** none, tls, reality */
    var security: String = "none",
    var sni: String = "",
    var alpn: String = "",
    var fingerprint: String = "",
    var publicKey: String = "",
    var shortId: String = "",
    var spiderX: String = "",
    var allowInsecure: Boolean = false,
    /** hysteria2 obfs password (salamander) */
    var obfsPassword: String = "",
    var subscriptionId: String = "",
    /** last measured delay in ms; -1 = not tested, -2 = failed */
    var delay: Long = -1,
    var link: String = "",
    /** exit country measured through the proxy (most reliable), e.g. "DE" */
    var country: String = "",
    /** country of the server IP from the offline database; "CDN" when behind a CDN */
    var geoCountry: String = "",
    /** OpenVPN auth-user-pass credentials */
    var authUser: String = "",
    var authPass: String = "",
) {
    val isOpenVpn: Boolean get() = protocol == "openvpn"

    /** Best known country code, or null when unknown. */
    val countryCode: String?
        get() = country.ifEmpty { geoCountry.takeIf { it.length == 2 } ?: "" }.ifEmpty { null }

    val displayProtocol: String
        get() = when (protocol) {
            "shadowsocks" -> "SS"
            "hysteria2" -> "HY2"
            "wireguard" -> "WireGuard"
            "openvpn" -> "OpenVPN · " + network.uppercase()
            else -> protocol.uppercase()
        } + if (protocol == "vless" || protocol == "vmess" || protocol == "trojan") {
            " · " + network + if (security != "none" && security.isNotEmpty()) " · $security" else ""
        } else ""

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("protocol", protocol)
        put("address", address); put("port", port); put("secret", secret)
        put("method", method); put("flow", flow); put("alterId", alterId)
        put("network", network); put("headerType", headerType); put("host", host)
        put("path", path); put("mode", mode); put("extra", extra)
        put("security", security); put("sni", sni); put("alpn", alpn)
        put("fingerprint", fingerprint); put("publicKey", publicKey)
        put("shortId", shortId); put("spiderX", spiderX)
        put("allowInsecure", allowInsecure); put("obfsPassword", obfsPassword)
        put("subscriptionId", subscriptionId); put("delay", delay); put("link", link)
        put("country", country); put("geoCountry", geoCountry)
        put("authUser", authUser); put("authPass", authPass)
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name"),
            protocol = o.optString("protocol", "vless"),
            address = o.optString("address"),
            port = o.optInt("port", 443),
            secret = o.optString("secret"),
            method = o.optString("method"),
            flow = o.optString("flow"),
            alterId = o.optInt("alterId", 0),
            network = o.optString("network", "tcp"),
            headerType = o.optString("headerType", "none"),
            host = o.optString("host"),
            path = o.optString("path"),
            mode = o.optString("mode"),
            extra = o.optString("extra"),
            security = o.optString("security", "none"),
            sni = o.optString("sni"),
            alpn = o.optString("alpn"),
            fingerprint = o.optString("fingerprint"),
            publicKey = o.optString("publicKey"),
            shortId = o.optString("shortId"),
            spiderX = o.optString("spiderX"),
            allowInsecure = o.optBoolean("allowInsecure", false),
            obfsPassword = o.optString("obfsPassword"),
            subscriptionId = o.optString("subscriptionId"),
            delay = o.optLong("delay", -1),
            link = o.optString("link"),
            country = o.optString("country"),
            geoCountry = o.optString("geoCountry"),
            authUser = o.optString("authUser"),
            authPass = o.optString("authPass"),
        )
    }
}

data class Subscription(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var url: String = "",
    var enabled: Boolean = true,
    var lastUpdate: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("url", url)
        put("enabled", enabled); put("lastUpdate", lastUpdate)
    }

    companion object {
        fun fromJson(o: JSONObject) = Subscription(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name"),
            url = o.optString("url"),
            enabled = o.optBoolean("enabled", true),
            lastUpdate = o.optLong("lastUpdate", 0),
        )
    }
}
