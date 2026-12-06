package com.iranunlocked.vpn.data

import android.content.Context
import com.iranunlocked.vpn.core.LinkParser
import com.iranunlocked.vpn.service.VpnState
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

object SubscriptionUpdater {

    class Result(val sub: Subscription, val count: Int, val error: String?)

    /** Downloads a subscription body. Goes through the running tunnel when connected, else direct. */
    fun fetch(url: String): String {
        val attempts = if (VpnState.running) {
            listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 10808)), Proxy.NO_PROXY)
        } else {
            listOf(Proxy.NO_PROXY)
        }
        var last: Exception? = null
        for (proxy in attempts) {
            try {
                val conn = URL(url).openConnection(proxy) as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "v2rayNG/1.10.0")
                conn.setRequestProperty("Accept", "*/*")
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw RuntimeException("HTTP $code")
                    return conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: RuntimeException("unknown error")
    }

    fun update(ctx: Context, sub: Subscription): Result {
        val store = Store.get(ctx)
        return try {
            val body = fetch(sub.url)
            val parsed = LinkParser.parseMany(body)
            if (parsed.isEmpty()) return Result(sub, 0, ctx.getString(com.iranunlocked.vpn.R.string.nothing_found))
            parsed.forEach { it.subscriptionId = sub.id }
            synchronized(store) {
                val selected = store.profile(store.selectedId)
                val old = store.profiles().filter { it.subscriptionId == sub.id }.associateBy { it.link }
                parsed.forEach { p ->
                    old[p.link]?.let { o -> p.country = o.country; p.geoCountry = o.geoCountry; p.delay = o.delay }
                }
                val others = store.profiles().filter { it.subscriptionId != sub.id }
                // keep the selection if the same link still exists
                if (selected != null && selected.subscriptionId == sub.id) {
                    parsed.firstOrNull { it.link == selected.link }?.let {
                        it.id = selected.id
                    }
                }
                store.saveProfiles(others + parsed)
                val subs = store.subscriptions()
                subs.firstOrNull { it.id == sub.id }?.lastUpdate = System.currentTimeMillis()
                store.saveSubscriptions(subs)
            }
            Result(sub, parsed.size, null)
        } catch (e: Exception) {
            Result(sub, 0, e.message ?: e.javaClass.simpleName)
        }
    }

    fun updateAll(ctx: Context): List<Result> =
        Store.get(ctx).subscriptions().filter { it.enabled && it.url.isNotBlank() }.map { update(ctx, it) }
}
