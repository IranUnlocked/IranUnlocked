package com.iranunlocked.vpn.core

import com.iranunlocked.vpn.data.Profile
import org.json.JSONArray
import org.json.JSONObject

/** Options that shape the generated Xray config. */
data class CoreOptions(
    val bypassIran: Boolean = true,
    val blockAds: Boolean = false,
    val blockQuic: Boolean = true,
    val dnsServers: List<String> = listOf("1.1.1.1", "8.8.8.8"),
    val mtu: Int = 1500,
    val ipv6: Boolean = false,
    val socksPort: Int = 10808,
    val logLevel: String = "warning",
    // Anti-censorship
    val fragmentEnabled: Boolean = false,
    val fragmentLength: String = "10-100",
    val fragmentInterval: String = "10-20",
    val fragmentPackets: String = "tlshello",
    val muxEnabled: Boolean = false,
    val muxConcurrency: Int = 8,
    val muxXudpConcurrency: Int = 16,
    val muxXudpProxyUDP443: String = "reject",
    val sniSpoof: String = "",
    val dnsMethod: String = "plain",
    val fakeDns: Boolean = false,
)

/** Builds Xray-core JSON configs (Xray "flat" outbound settings format). */
object ConfigBuilder {

    const val TAG_PROXY = "proxy"
    const val TAG_DIRECT = "direct"
    const val TAG_BLOCK = "block"
    const val TAG_DNS = "dns-out"
    const val TAG_TUN = "tun"

    /** Full config for running the VPN. */
    fun build(p: Profile, o: CoreOptions, withTun: Boolean): String {
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", o.logLevel))
        root.put("policy", JSONObject()
            .put("levels", JSONObject().put("8", JSONObject()
                .put("handshake", 4).put("connIdle", 300)
                .put("uplinkOnly", 1).put("downlinkOnly", 1)))
            .put("system", JSONObject()
                .put("statsOutboundUplink", true).put("statsOutboundDownlink", true)))
        root.put("stats", JSONObject())

        val destOverride = mutableListOf("http", "tls", "quic")
        if (o.fakeDns) destOverride.add("fakedns")
        val sniffing = JSONObject().put("enabled", true)
            .put("destOverride", JSONArray(destOverride))

        val inbounds = JSONArray()
        inbounds.put(JSONObject()
            .put("tag", "socks").put("listen", "127.0.0.1").put("port", o.socksPort)
            .put("protocol", "socks")
            .put("settings", JSONObject().put("auth", "noauth").put("udp", true).put("userLevel", 8))
            .put("sniffing", sniffing))
        if (withTun) {
            inbounds.put(JSONObject()
                .put("tag", TAG_TUN).put("protocol", "tun")
                .put("settings", JSONObject().put("name", "xray0").put("MTU", o.mtu).put("userLevel", 8))
                .put("sniffing", sniffing))
        }
        root.put("inbounds", inbounds)

        val outbounds = JSONArray()
        outbounds.put(outbound(p, o))
        outbounds.put(JSONObject().put("tag", TAG_DIRECT).put("protocol", "freedom")
            .put("settings", JSONObject().put("domainStrategy", if (o.ipv6) "UseIP" else "UseIPv4")))
        outbounds.put(JSONObject().put("tag", TAG_BLOCK).put("protocol", "blackhole")
            .put("settings", JSONObject().put("response", JSONObject().put("type", "http"))))
        outbounds.put(JSONObject().put("tag", TAG_DNS).put("protocol", "dns"))

        // ---- Fragment outbound: a "freedom" outbound with TLS fragment sockopt
        if (o.fragmentEnabled) {
            val fragSockopt = JSONObject()
            fragSockopt.put("TcpKeepAliveIdle", 100)
            fragSockopt.put("TcpNoDelay", true)
            val fragObj = JSONObject()
            fragObj.put("packets", o.fragmentPackets)
            fragObj.put("length", o.fragmentLength)
            fragObj.put("interval", o.fragmentInterval)
            fragSockopt.put("fragment", fragObj)
            outbounds.put(JSONObject()
                .put("tag", "fragment")
                .put("protocol", "freedom")
                .put("settings", JSONObject().put("domainStrategy", if (o.ipv6) "UseIP" else "UseIPv4"))
                .put("streamSettings", JSONObject().put("sockopt", fragSockopt)))
        }

        root.put("outbounds", outbounds)

        // ---- DNS config
        val dnsObj = JSONObject()
        val dnsServers = JSONArray()
        val rawServers = o.dnsServers.filter { it.isNotBlank() }.map { it.trim() }
        when (o.dnsMethod) {
            "doh" -> {
                // Wrap each server as DoH URL
                for (s in rawServers) {
                    if (s.startsWith("https://")) dnsServers.put(s)
                    else dnsServers.put("https://$s/dns-query")
                }
                if (dnsServers.length() == 0) dnsServers.put("https://1.1.1.1/dns-query")
            }
            "dot" -> {
                // DNS-over-TLS: use tcp:// prefix
                for (s in rawServers) {
                    if (s.startsWith("tcp://")) dnsServers.put(s)
                    else dnsServers.put("tcp://$s")
                }
                if (dnsServers.length() == 0) dnsServers.put("tcp://1.1.1.1")
            }
            else -> {
                rawServers.forEach { dnsServers.put(it) }
                if (dnsServers.length() == 0) dnsServers.put("1.1.1.1")
            }
        }
        dnsObj.put("servers", dnsServers)
        dnsObj.put("queryStrategy", if (o.ipv6) "UseIP" else "UseIPv4")
        if (o.fakeDns) {
            val fakePool = JSONObject().put("address", "198.18.0.0").put("size", 65535)
            dnsObj.put("fakedns", JSONArray().put(fakePool))
        }
        root.put("dns", dnsObj)

        val rules = JSONArray()
        if (withTun) {
            rules.put(rule().put("inboundTag", JSONArray().put(TAG_TUN))
                .put("port", "53").put("network", "udp").put("outboundTag", TAG_DNS))
        }
        if (o.blockQuic) {
            rules.put(rule().put("network", "udp").put("port", "443").put("outboundTag", TAG_BLOCK))
        }
        if (o.blockAds) {
            rules.put(rule().put("domain", JSONArray().put("geosite:category-ads-all")).put("outboundTag", TAG_BLOCK))
        }
        rules.put(rule().put("ip", JSONArray().put("geoip:private")).put("outboundTag", TAG_DIRECT))
        rules.put(rule().put("domain", JSONArray().put("geosite:private")).put("outboundTag", TAG_DIRECT))
        if (o.bypassIran) {
            rules.put(rule().put("domain", JSONArray(listOf("domain:ir", "geosite:category-ir"))).put("outboundTag", TAG_DIRECT))
            rules.put(rule().put("ip", JSONArray().put("geoip:ir")).put("outboundTag", TAG_DIRECT))
        }
        root.put("routing", JSONObject()
            .put("domainStrategy", if (o.bypassIran) "IPIfNonMatch" else "AsIs")
            .put("rules", rules))

        return root.toString(2)
    }

    /** Minimal config used only for measuring a server's real delay. */
    fun buildForTest(p: Profile): String {
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "none"))
        root.put("outbounds", JSONArray().put(outbound(p)))
        return root.toString()
    }

    /** Config with only a local SOCKS inbound, used to find a server's real exit country. */
    fun buildProbe(p: Profile, socksPort: Int): String {
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "none"))
        root.put("inbounds", JSONArray().put(JSONObject()
            .put("tag", "probe").put("listen", "127.0.0.1").put("port", socksPort).put("protocol", "socks")
            .put("settings", JSONObject().put("auth", "noauth").put("udp", false))))
        root.put("outbounds", JSONArray().put(outbound(p)))
        return root.toString()
    }

    private fun rule() = JSONObject().put("type", "field")

    private fun csv(s: String): JSONArray =
        JSONArray(s.split(',').map { it.trim() }.filter { it.isNotEmpty() })

    private fun isIp(s: String) = s.matches(Regex("^[0-9.]+$")) || s.contains(':')

    fun outbound(p: Profile, o: CoreOptions? = null): JSONObject {
        val out = JSONObject().put("tag", TAG_PROXY)
        if (p.protocol == "wireguard") return wireguardOutbound(p, out)
        val settings = JSONObject().put("address", p.address).put("port", p.port)
        when (p.protocol) {
            "vless" -> {
                out.put("protocol", "vless")
                settings.put("id", p.secret).put("encryption", p.method.ifEmpty { "none" }).put("level", 8)
                if (p.flow.isNotEmpty()) settings.put("flow", p.flow)
            }
            "vmess" -> {
                out.put("protocol", "vmess")
                settings.put("id", p.secret).put("security", p.method.ifEmpty { "auto" }).put("level", 8)
            }
            "trojan" -> {
                out.put("protocol", "trojan")
                settings.put("password", p.secret).put("level", 8)
            }
            "shadowsocks" -> {
                out.put("protocol", "shadowsocks")
                settings.put("method", p.method).put("password", p.secret).put("level", 8)
            }
            "hysteria2" -> {
                out.put("protocol", "hysteria")
                settings.put("version", 2)
            }
            else -> throw IllegalArgumentException("Unsupported protocol: ${p.protocol}")
        }
        out.put("settings", settings)
        out.put("streamSettings", streamSettings(p, o))
        if (p.protocol != "hysteria2") {
            val mux = JSONObject()
            if (o != null && o.muxEnabled) {
                mux.put("enabled", true)
                mux.put("concurrency", o.muxConcurrency)
                mux.put("xudpConcurrency", o.muxXudpConcurrency)
                mux.put("xudpProxyUDP443", o.muxXudpProxyUDP443)
            } else {
                mux.put("enabled", false)
            }
            out.put("mux", mux)
        }
        return out
    }

    /**
     * WireGuard outbound (Xray). Field mapping on Profile:
     *   secret = private key, publicKey = peer public key, address:port = endpoint,
     *   host = interface address list (csv), obfsPassword = preshared key,
     *   shortId = reserved bytes csv (Cloudflare WARP), alterId = MTU.
     */
    private fun wireguardOutbound(p: Profile, out: JSONObject): JSONObject {
        out.put("protocol", "wireguard")
        val peer = JSONObject()
            .put("publicKey", p.publicKey)
            .put("endpoint", "${p.address}:${p.port}")
            .put("allowedIPs", JSONArray().put("0.0.0.0/0").put("::/0"))
        if (p.obfsPassword.isNotEmpty()) peer.put("preSharedKey", p.obfsPassword)
        val settings = JSONObject()
            .put("secretKey", p.secret)
            .put("address", csv(p.host.ifEmpty { "172.16.0.2/32" }))
            .put("peers", JSONArray().put(peer))
            .put("mtu", if (p.alterId in 1200..1500) p.alterId else 1420)
        val reserved = p.shortId.split(',').mapNotNull { it.trim().toIntOrNull() }
        if (reserved.size == 3) settings.put("reserved", JSONArray(reserved))
        out.put("settings", settings)
        return out
    }

    private fun streamSettings(p: Profile, o: CoreOptions? = null): JSONObject {
        val s = JSONObject()
        if (p.protocol == "shadowsocks") {
            s.put("network", "raw")
            return s
        }
        if (p.protocol == "hysteria2") {
            s.put("network", "hysteria")
            s.put("hysteriaSettings", JSONObject().put("version", 2).put("auth", p.secret))
            s.put("security", "tls")
            s.put("tlsSettings", tls(p, defaultAlpn = "h3"))
            if (p.obfsPassword.isNotEmpty()) {
                s.put("finalmask", JSONObject().put("udp", JSONArray().put(JSONObject()
                    .put("type", "salamander")
                    .put("settings", JSONObject().put("password", p.obfsPassword)))))
            }
            return s
        }

        when (p.network) {
            "tcp" -> {
                s.put("network", "raw")
                if (p.headerType == "http") {
                    val headers = JSONObject()
                    if (p.host.isNotEmpty()) headers.put("Host", csv(p.host))
                    s.put("rawSettings", JSONObject().put("header", JSONObject()
                        .put("type", "http")
                        .put("request", JSONObject()
                            .put("path", csv(p.path.ifEmpty { "/" }))
                            .put("headers", headers))))
                }
            }
            "ws" -> {
                s.put("network", "ws")
                s.put("wsSettings", JSONObject().put("path", p.path.ifEmpty { "/" }).put("host", p.host))
            }
            "httpupgrade" -> {
                s.put("network", "httpupgrade")
                s.put("httpupgradeSettings", JSONObject().put("path", p.path.ifEmpty { "/" }).put("host", p.host))
            }
            "grpc" -> {
                s.put("network", "grpc")
                val g = JSONObject().put("serviceName", p.path).put("multiMode", p.mode == "multi")
                if (p.host.isNotEmpty()) g.put("authority", p.host)
                s.put("grpcSettings", g)
            }
            "xhttp" -> {
                s.put("network", "xhttp")
                val x = JSONObject().put("path", p.path.ifEmpty { "/" }).put("host", p.host)
                    .put("mode", p.mode.ifEmpty { "auto" })
                if (p.extra.isNotEmpty()) {
                    try { x.put("extra", JSONObject(p.extra)) } catch (_: Exception) { }
                }
                s.put("xhttpSettings", x)
            }
            "kcp" -> {
                s.put("network", "kcp")
            }
            else -> s.put("network", p.network)
        }

        when (p.security) {
            "tls" -> {
                s.put("security", "tls")
                s.put("tlsSettings", tls(p, defaultAlpn = ""))
            }
            "reality" -> {
                s.put("security", "reality")
                s.put("realitySettings", JSONObject()
                    .put("serverName", p.sni.ifEmpty { p.address })
                    .put("fingerprint", p.fingerprint.ifEmpty { "chrome" })
                    .put("publicKey", p.publicKey)
                    .put("shortId", p.shortId)
                    .put("spiderX", p.spiderX))
            }
            else -> s.put("security", "none")
        }

        // ---- SNI Spoofing: override serverName in TLS/Reality settings
        if (o != null && o.sniSpoof.isNotBlank()) {
            if (s.has("tlsSettings")) {
                s.getJSONObject("tlsSettings").put("serverName", o.sniSpoof)
            }
            if (s.has("realitySettings")) {
                s.getJSONObject("realitySettings").put("serverName", o.sniSpoof)
            }
        }

        // ---- Fragment: add sockopt with TLS fragment settings
        if (o != null && o.fragmentEnabled && p.security == "tls") {
            val sockopt = JSONObject()
            sockopt.put("dialerProxy", "fragment")
            s.put("sockopt", sockopt)
        }

        return s
    }

    private fun tls(p: Profile, defaultAlpn: String): JSONObject {
        val t = JSONObject()
        val sni = p.sni.ifEmpty {
            val h = p.host.split(',').first().trim()
            if (h.isNotEmpty()) h else if (!isIp(p.address)) p.address else ""
        }
        if (sni.isNotEmpty()) t.put("serverName", sni)
        val alpn = p.alpn.ifEmpty { defaultAlpn }
        if (alpn.isNotEmpty()) t.put("alpn", csv(alpn))
        if (p.fingerprint.isNotEmpty()) t.put("fingerprint", p.fingerprint)
        else if (p.protocol != "hysteria2") t.put("fingerprint", "chrome")
        if (p.allowInsecure) t.put("allowInsecure", true)
        return t
    }
}
