package com.iranunlocked.vpn.core

import com.iranunlocked.vpn.data.Profile
import java.security.MessageDigest

/** Parses a standard WireGuard .conf (INI) into a Profile that the Xray wireguard outbound uses. */
object WgConfig {

    fun looksLike(text: String): Boolean =
        text.contains("[Interface]", true) &&
            text.contains("PrivateKey", true) &&
            text.contains("[Peer]", true)

    fun parse(text: String, name: String?): Profile? {
        val map = HashMap<String, String>()
        var section = ""
        for (raw in text.lines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[")) { section = line.trim('[', ']').lowercase(); continue }
            val eq = line.indexOf('=')
            if (eq < 0) continue
            map["$section." + line.substring(0, eq).trim().lowercase()] = line.substring(eq + 1).trim()
        }
        val priv = map["interface.privatekey"] ?: return null
        val pub = map["peer.publickey"] ?: return null
        val endpoint = map["peer.endpoint"] ?: return null
        val (host, port) = parseEndpoint(endpoint) ?: return null

        val p = Profile(
            name = (name?.removeSuffix(".conf")?.substringAfterLast('/')?.ifEmpty { null }) ?: host,
            protocol = "wireguard",
            address = host,
            port = port,
            secret = priv,
            publicKey = pub,
            obfsPassword = map["peer.presharedkey"] ?: "",
            host = map["interface.address"] ?: "172.16.0.2/32",
            shortId = map["interface.reserved"] ?: "",
            alterId = map["interface.mtu"]?.toIntOrNull() ?: 1420,
        )
        p.link = "wireguard://" + sha(priv + endpoint)
        return p
    }

    private fun parseEndpoint(e: String): Pair<String, Int>? {
        if (e.startsWith("[")) {
            val h = e.substringAfter('[').substringBefore(']')
            val pt = e.substringAfterLast(']').trimStart(':').toIntOrNull() ?: return null
            return h to pt
        }
        val h = e.substringBeforeLast(':')
        val pt = e.substringAfterLast(':').toIntOrNull() ?: return null
        return h to pt
    }

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
