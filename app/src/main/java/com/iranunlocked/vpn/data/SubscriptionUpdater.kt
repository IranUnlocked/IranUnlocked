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
    /** Fetches [url]; if a GitHub raw URL fails, retries once via the jsDelivr CDN mirror. */
    fun fetch(url: String): String {
        return try {
            fetchRaw(url)
        } catch (e: Exception) {
            val mirror = mirrorOf(url)
            if (mirror != null) {
                try { return fetchRaw(mirror) } catch (_: Exception) { }
            }
            throw e
        }
    }

    /** raw.githubusercontent.com/OWNER/REPO/[refs/heads/]BRANCH/PATH → jsDelivr CDN. */
    private fun mirrorOf(url: String): String? {
        val m = Regex("https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/(?:refs/heads/)?([^/]+)/(.+)").find(url)
            ?: return null
        val (o, r, b, p) = m.destructured
        return "https://cdn.jsdelivr.net/gh/$o/$r@$b/$p"
    }

    private fun fetchRaw(url: String): String {
        val attempts = if (VpnState.running) {
            listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 10808)), Proxy.NO_PROXY)
        } else {
            listOf(Proxy.NO_PROXY)
        }
        var last: Exception? = null
        for (proxy in attempts) {
            try {
                val conn = URL(url).openConnection(proxy) as HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 30000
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

    /** A list of .ovpn file names/URLs (one per line), e.g. the index.txt built in the Sub repo. */
    private fun ovpnIndex(body: String): List<String>? {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.isEmpty()) return if (body.isBlank()) emptyList() else null
        return if (lines.all { it.endsWith(".ovpn", true) || it.endsWith(".conf", true) }) lines else null
    }

    /** Fetches the remote free-subscriptions list and caches it. Returns true on success. */
    fun refreshFreeSubsIndex(ctx: Context): Boolean {
        return try {
            val body = fetch(com.iranunlocked.vpn.App.FREE_SUBS_URL)
            if (com.iranunlocked.vpn.App.parseFreeSubs(body).isNotEmpty()) {
                Store.get(ctx).freeSubsRaw = body
                true
            } else false
        } catch (_: Exception) { false }
    }

    /** A subscription whose body is just a list of other http(s) subscription URLs (nested). */
    private fun subList(body: String): List<String>? {
        val lines = body.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
        if (lines.isEmpty()) return null
        return if (lines.all { it.startsWith("http://") || it.startsWith("https://") }) lines else null
    }

    private fun resolve(base: String, entry: String): String {
        if (entry.startsWith("http://") || entry.startsWith("https://")) return entry
        val enc = java.net.URLEncoder.encode(entry, "UTF-8").replace("+", "%20")
        return base.substringBeforeLast('/') + "/" + enc
    }

    /** Fetch a single entry with up to 3 retries. */
    private fun fetchWithRetry(url: String, maxRetries: Int = 3): String {
        var last: Exception? = null
        for (attempt in 1..maxRetries) {
            try {
                return fetch(url)
            } catch (e: Exception) {
                last = e
                if (attempt < maxRetries) Thread.sleep(500L * attempt)
            }
        }
        throw last ?: RuntimeException("fetch failed")
    }

    /** Downloads every .ovpn in the list and replaces this subscription's OpenVPN servers. */
    private fun updateOvpn(ctx: Context, sub: Subscription, entries: List<String>, single: String?): Result {
        val store = Store.get(ctx)
        val files = ArrayList<Pair<String, String>>() // text, file name
        if (single != null) files.add(com.iranunlocked.vpn.core.CfgCrypt.open(single) to sub.name)
        var failed = 0
        for (e in entries) {
            try {
                val text = com.iranunlocked.vpn.core.CfgCrypt.open(fetchWithRetry(resolve(sub.url, e)))
                if (com.iranunlocked.vpn.core.OvpnConfig.looksLikeOvpn(text)) files.add(text to e.substringAfterLast('/'))
            } catch (_: Exception) { failed++ }
        }
        if (files.isEmpty() && entries.isNotEmpty()) return Result(sub, 0, ctx.getString(com.iranunlocked.vpn.R.string.nothing_found))
        synchronized(store) {
            val old = store.profiles().filter { it.subscriptionId == sub.id }
            val byName = old.associateBy { it.name }
            val fresh = files.map { (text, name) ->
                com.iranunlocked.vpn.core.OvpnConfig.toProfile(text, name).also { p ->
                    p.subscriptionId = sub.id
                    byName[p.name]?.let { o ->
                        p.id = o.id // keeps the selection and saved credentials
                        p.authUser = o.authUser; p.authPass = o.authPass
                        if (o.address == p.address) { p.delay = o.delay; p.country = o.country; p.geoCountry = o.geoCountry }
                    }
                    com.iranunlocked.vpn.core.OvpnConfig.save(ctx, p.id, text)
                }
            }
            val keep = fresh.map { it.id }.toSet()
            old.filter { it.id !in keep }.forEach { com.iranunlocked.vpn.core.OvpnConfig.delete(ctx, it.id) }
            store.saveProfiles(store.profiles().filter { it.subscriptionId != sub.id } + fresh)
            val subs = store.subscriptions()
            subs.firstOrNull { it.id == sub.id }?.lastUpdate = System.currentTimeMillis()
            store.saveSubscriptions(subs)
            val err = if (failed > 0) "$failed config(s) failed to download" else null
            return Result(sub, fresh.size, err)
        }
    }

    fun update(ctx: Context, sub: Subscription): Result {
        val store = Store.get(ctx)
        return try {
            val body = fetch(sub.url)
            ovpnIndex(body)?.let { return updateOvpn(ctx, sub, it, null) }
            if (com.iranunlocked.vpn.core.OvpnConfig.looksLikeOvpn(body)) return updateOvpn(ctx, sub, emptyList(), body)
            // nested subscription (a list of other sub URLs, e.g. MahsaFreeConfig): parse each one
            // separately (each body may be base64) and merge, de-duplicating by link.
            val parsed = subList(body)?.let { urls ->
                urls.flatMap { u -> try { LinkParser.parseMany(fetch(u)) } catch (_: Exception) { emptyList() } }
                    .distinctBy { it.link }
            } ?: LinkParser.parseMany(body)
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

    /** The engine a subscription belongs to: "openvpn" for the default OVPN sub or any sub that has
     *  produced OpenVPN servers; "v2ray" otherwise. */
    fun engineOf(ctx: Context, sub: Subscription): String {
        if (sub.url == com.iranunlocked.vpn.App.DEFAULT_OVPN_SUB) return "openvpn"
        val profs = Store.get(ctx).profiles()
        return if (profs.any { it.subscriptionId == sub.id && it.isOpenVpn }) "openvpn" else "v2ray"
    }

    /** Updates only the enabled subscriptions that belong to the given engine ("v2ray" / "openvpn"). */
    fun updateEngine(ctx: Context, engine: String): List<Result> =
        Store.get(ctx).subscriptions()
            .filter { it.enabled && it.url.isNotBlank() && engineOf(ctx, it) == engine }
            .map { update(ctx, it) }
}
