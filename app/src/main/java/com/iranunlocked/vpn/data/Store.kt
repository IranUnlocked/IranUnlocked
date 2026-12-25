package com.iranunlocked.vpn.data

import android.content.Context
import android.content.SharedPreferences
import com.iranunlocked.vpn.core.CoreOptions
import org.json.JSONArray
import java.io.File

/** Simple JSON/SharedPreferences persistence. All methods are synchronized. */
class Store private constructor(private val ctx: Context) {

    private val prefs: SharedPreferences = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val profilesFile = File(ctx.filesDir, "profiles.enc")
    private val subsFile = File(ctx.filesDir, "subscriptions.enc")
    private val legacyProfiles = File(ctx.filesDir, "profiles.json")
    private val legacySubs = File(ctx.filesDir, "subscriptions.json")
    private var cache: MutableList<Profile>? = null

    // ------------------------------------------------------------ profiles

    @Synchronized
    fun profiles(): MutableList<Profile> {
        cache?.let { return ArrayList(it) }
        com.iranunlocked.vpn.core.Crypt.migrate(legacyProfiles, profilesFile)
        val list = ArrayList<Profile>()
        com.iranunlocked.vpn.core.Crypt.readText(profilesFile)?.let { txt ->
            try {
                val arr = JSONArray(txt)
                for (i in 0 until arr.length()) list.add(Profile.fromJson(arr.getJSONObject(i)))
            } catch (_: Exception) { }
        }
        cache = list
        return ArrayList(list)
    }

    @Synchronized
    fun saveProfiles(list: List<Profile>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        com.iranunlocked.vpn.core.Crypt.writeText(profilesFile, arr.toString())
        cache = ArrayList(list)
    }

    @Synchronized
    fun addProfiles(newOnes: List<Profile>): Int {
        val list = profiles()
        val existing = list.map { it.link }.toHashSet()
        var added = 0
        for (p in newOnes) {
            if (p.link.isNotEmpty() && existing.contains(p.link)) continue
            list.add(p)
            existing.add(p.link)
            added++
        }
        saveProfiles(list)
        return added
    }

    @Synchronized
    fun updateDelay(id: String, delay: Long) {
        val list = profiles()
        list.firstOrNull { it.id == id }?.delay = delay
        saveProfiles(list)
    }

    @Synchronized
    fun updateDelays(delays: Map<String, Long>) {
        val list = profiles()
        list.forEach { p -> delays[p.id]?.let { p.delay = it } }
        saveProfiles(list)
    }

    @Synchronized
    fun updateCountries(exit: Map<String, String>, geo: Map<String, String>) {
        if (exit.isEmpty() && geo.isEmpty()) return
        val list = profiles()
        list.forEach { p ->
            exit[p.id]?.let { p.country = it }
            geo[p.id]?.let { p.geoCountry = it }
        }
        saveProfiles(list)
    }

    @Synchronized
    fun deleteProfile(id: String) {
        saveProfiles(profiles().filter { it.id != id })
        com.iranunlocked.vpn.core.OvpnConfig.delete(ctx, id)
    }

    @Synchronized
    fun updateProfile(p: Profile) {
        val list = profiles()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) { list[i] = p; saveProfiles(list) }
    }

    fun profile(id: String?): Profile? = if (id == null) null else profiles().firstOrNull { it.id == id }

    /** "v2ray" or "openvpn": which list the home screen and servers screen work with */
    var engine: String
        get() = prefs.getString("engine", "openvpn") ?: "openvpn"
        set(v) = prefs.edit().putString("engine", v).apply()

    /** Selected server of the current engine (each engine remembers its own). */
    var selectedId: String?
        get() = prefs.getString(selectedKey(engine), null)
        set(v) = prefs.edit().putString(selectedKey(engine), v).apply()

    fun selectedIdFor(engine: String): String? =
        prefs.getString(selectedKey(engine), null)

    private fun selectedKey(e: String) = when (e) {
        "openvpn" -> "selected_ovpn"
        "psiphon" -> "selected_psiphon"
        "aether" -> "selected_aether"
        else -> "selected"
    }

    /** Profiles of the current engine only. */
    fun engineProfiles(): List<Profile> = profiles().filter {
        when (engine) {
            "openvpn" -> it.isOpenVpn
            "psiphon" -> it.protocol == "psiphon"
            "aether" -> false // Aether uses its own servers (WARP), no profiles needed
            else -> !it.isOpenVpn && it.protocol != "psiphon"
        }
    }

    // ------------------------------------------------------------ subscriptions

    @Synchronized
    fun subscriptions(): MutableList<Subscription> {
        com.iranunlocked.vpn.core.Crypt.migrate(legacySubs, subsFile)
        val list = ArrayList<Subscription>()
        com.iranunlocked.vpn.core.Crypt.readText(subsFile)?.let { txt ->
            try {
                val arr = JSONArray(txt)
                for (i in 0 until arr.length()) list.add(Subscription.fromJson(arr.getJSONObject(i)))
            } catch (_: Exception) { }
        }
        return list
    }

    @Synchronized
    fun saveSubscriptions(list: List<Subscription>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        com.iranunlocked.vpn.core.Crypt.writeText(subsFile, arr.toString())
    }

    // ------------------------------------------------------------ settings

    var bypassIran: Boolean
        get() = prefs.getBoolean("bypass_iran", true)
        set(v) = prefs.edit().putBoolean("bypass_iran", v).apply()

    var blockAds: Boolean
        get() = prefs.getBoolean("block_ads", false)
        set(v) = prefs.edit().putBoolean("block_ads", v).apply()

    var blockQuic: Boolean
        get() = prefs.getBoolean("block_quic", true)
        set(v) = prefs.edit().putBoolean("block_quic", v).apply()

    var ipv6: Boolean
        get() = prefs.getBoolean("ipv6", false)
        set(v) = prefs.edit().putBoolean("ipv6", v).apply()

    var dns: String
        get() = prefs.getString("dns", "1.1.1.1,8.8.8.8") ?: "1.1.1.1,8.8.8.8"
        set(v) = prefs.edit().putString("dns", v).apply()

    var mtu: Int
        get() = prefs.getInt("mtu", 1500)
        set(v) = prefs.edit().putInt("mtu", v).apply()

    var pingUrl: String
        get() = prefs.getString("ping_url", DEFAULT_PING_URL) ?: DEFAULT_PING_URL
        set(v) = prefs.edit().putString("ping_url", v).apply()

    /** "off", "proxy" (only selected apps use VPN), "bypass" (selected apps skip VPN) */
    var perAppMode: String
        get() = prefs.getString("per_app_mode", "off") ?: "off"
        set(v) = prefs.edit().putString("per_app_mode", v).apply()

    var perAppList: Set<String>
        get() = prefs.getStringSet("per_app_list", emptySet())?.toSet() ?: emptySet()
        set(v) = prefs.edit().putStringSet("per_app_list", HashSet(v)).apply()

    var autoUpdateSubs: Boolean
        get() = prefs.getBoolean("auto_update_subs", true)
        set(v) = prefs.edit().putBoolean("auto_update_subs", v).apply()

    /** Notify about a new app version on launch. */
    var autoUpdateCheck: Boolean
        get() = prefs.getBoolean("auto_update_check", true)
        set(v) = prefs.edit().putBoolean("auto_update_check", v).apply()

    /** Show the one-time first-run coach guide on each screen. */
    var showGuide: Boolean
        get() = prefs.getBoolean("show_guide", true)
        set(v) = prefs.edit().putBoolean("show_guide", v).apply()

    /** Auto-connect the last server when the device finishes booting. */
    var connectOnBoot: Boolean
        get() = prefs.getBoolean("connect_on_boot", false)
        set(v) = prefs.edit().putBoolean("connect_on_boot", v).apply()

    /** Cached raw text of the remote free-subscriptions list. */
    var freeSubsRaw: String
        get() = prefs.getString("free_subs_raw", "") ?: ""
        set(v) = prefs.edit().putString("free_subs_raw", v).apply()

    /** Periodically refresh enabled subscriptions in the background (JobScheduler). */
    var bgUpdate: Boolean
        get() = prefs.getBoolean("bg_update", false)
        set(v) = prefs.edit().putBoolean("bg_update", v).apply()

    /** Block all traffic (fail closed) if the tunnel drops, until it reconnects or the user stops. */
    var killSwitch: Boolean
        get() = prefs.getBoolean("kill_switch", false)
        set(v) = prefs.edit().putBoolean("kill_switch", v).apply()

    /** Automatically reconnect the current server if the tunnel drops unexpectedly. */
    var autoReconnect: Boolean
        get() = prefs.getBoolean("auto_reconnect", false)
        set(v) = prefs.edit().putBoolean("auto_reconnect", v).apply()

    var sortByPing: Boolean
        get() = prefs.getBoolean("sort_by_ping", true)
        set(v) = prefs.edit().putBoolean("sort_by_ping", v).apply()

    /** "system", "fa" or "en" */
    var language: String
        get() = prefs.getString("language", "fa") ?: "fa"
        set(v) = prefs.edit().putString("language", v).commit().let { }

    /** "system", "light" or "dark" */
    var theme: String
        get() = prefs.getString("theme", "dark") ?: "dark"
        set(v) = prefs.edit().putString("theme", v).commit().let { }

    var activationCode: String
        get() = prefs.getString("activation_code", "") ?: ""
        set(v) = prefs.edit().putString("activation_code", v).apply()

    /** Worker-based activation: cached expiry (unix seconds). 0 = not checked / not active. */
    var workerActivationExpiry: Long
        get() = prefs.getLong("worker_activation_exp", 0)
        set(v) = prefs.edit().putLong("worker_activation_exp", v).apply()

    /** Last time we checked worker activation (unix seconds). */
    var workerActivationCheckedAt: Long
        get() = prefs.getLong("worker_activation_checked", 0)
        set(v) = prefs.edit().putLong("worker_activation_checked", v).apply()

    /** True if the device has been revoked by admin — persists locally. */
    var deviceRevoked: Boolean
        get() = prefs.getBoolean("device_revoked", false)
        set(v) = prefs.edit().putBoolean("device_revoked", v).apply()

    /** "first" = first responder, "best" = best ping */
    var autoMode: String
        get() = prefs.getString("auto_mode", "first") ?: "first"
        set(v) = prefs.edit().putString("auto_mode", v).apply()

    // ------------------------------------------------------------ anti-censorship

    /** Enable TLS fragment (split ClientHello). */
    var fragmentEnabled: Boolean
        get() = prefs.getBoolean("fragment_enabled", false)
        set(v) = prefs.edit().putBoolean("fragment_enabled", v).apply()

    /** Fragment packet length range, e.g. "10-100". */
    var fragmentLength: String
        get() = prefs.getString("fragment_length", "10-100") ?: "10-100"
        set(v) = prefs.edit().putString("fragment_length", v).apply()

    /** Fragment interval in ms, e.g. "10-20". */
    var fragmentInterval: String
        get() = prefs.getString("fragment_interval", "10-20") ?: "10-20"
        set(v) = prefs.edit().putString("fragment_interval", v).apply()

    /** Fragment packets count, e.g. "tlshello" or "1-3". */
    var fragmentPackets: String
        get() = prefs.getString("fragment_packets", "tlshello") ?: "tlshello"
        set(v) = prefs.edit().putString("fragment_packets", v).apply()

    /** Enable MUX multiplexing. */
    var muxEnabled: Boolean
        get() = prefs.getBoolean("mux_enabled", false)
        set(v) = prefs.edit().putBoolean("mux_enabled", v).apply()

    /** MUX concurrency (max streams per connection). */
    var muxConcurrency: Int
        get() = prefs.getInt("mux_concurrency", 8)
        set(v) = prefs.edit().putInt("mux_concurrency", v).apply()

    /** MUX xudpConcurrency for UDP. */
    var muxXudpConcurrency: Int
        get() = prefs.getInt("mux_xudp_concurrency", 16)
        set(v) = prefs.edit().putInt("mux_xudp_concurrency", v).apply()

    /** MUX xudpProxyUDP443 — "reject", "allow" or "skip". */
    var muxXudpProxyUDP443: String
        get() = prefs.getString("mux_xudp_proxy_udp443", "reject") ?: "reject"
        set(v) = prefs.edit().putString("mux_xudp_proxy_udp443", v).apply()

    /** Custom SNI for spoofing (empty = use server SNI). */
    var sniSpoof: String
        get() = prefs.getString("sni_spoof", "") ?: ""
        set(v) = prefs.edit().putString("sni_spoof", v).apply()

    /** DNS method: "plain", "doh", "dot". */
    var dnsMethod: String
        get() = prefs.getString("dns_method", "plain") ?: "plain"
        set(v) = prefs.edit().putString("dns_method", v).apply()

    /** Enable FakeDNS for faster resolution. */
    var fakeDns: Boolean
        get() = prefs.getBoolean("fake_dns", false)
        set(v) = prefs.edit().putBoolean("fake_dns", v).apply()

    // ------------------------------------------------------------ Psiphon settings

    /** "auto", "direct", "cdn_fronting", "conduit" */
    var psiphonProtocol: String
        get() = prefs.getString("psiphon_protocol", "auto") ?: "auto"
        set(v) = prefs.edit().putString("psiphon_protocol", v).apply()

    var psiphonBeastMode: Boolean
        get() = prefs.getBoolean("psiphon_beast", false)
        set(v) = prefs.edit().putBoolean("psiphon_beast", v).apply()

    /** Comma/newline-separated CDN edge IPs or CIDRs */
    var psiphonCdnEdgeIps: String
        get() = prefs.getString("psiphon_cdn_edges", "") ?: ""
        set(v) = prefs.edit().putString("psiphon_cdn_edges", v).apply()

    /** Comma/newline-separated CDN SNI hostnames */
    var psiphonCdnSniHostnames: String
        get() = prefs.getString("psiphon_cdn_sni", "") ?: ""
        set(v) = prefs.edit().putString("psiphon_cdn_sni", v).apply()

    /** Share proxy on local network (HTTP + SOCKS5) */
    var psiphonNetworkShare: Boolean
        get() = prefs.getBoolean("psiphon_net_share", false)
        set(v) = prefs.edit().putBoolean("psiphon_net_share", v).apply()

    var psiphonShareSocksPort: Int
        get() = prefs.getInt("psiphon_share_socks_port", 0)
        set(v) = prefs.edit().putInt("psiphon_share_socks_port", v).apply()

    var psiphonShareHttpPort: Int
        get() = prefs.getInt("psiphon_share_http_port", 0)
        set(v) = prefs.edit().putInt("psiphon_share_http_port", v).apply()

    /** Psiphon egress region (ISO country code, empty = auto/best performance) */
    var psiphonRegion: String
        get() = prefs.getString("psiphon_region", "") ?: ""
        set(v) = prefs.edit().putString("psiphon_region", v).apply()

    /** Enable NFC bump for sharing connection data */
    var psiphonNfcBump: Boolean
        get() = prefs.getBoolean("psiphon_nfc_bump", false)
        set(v) = prefs.edit().putBoolean("psiphon_nfc_bump", v).apply()

    /** Heavy restriction mode — optimized for Iran national internet */
    var psiphonRestrictionMode: Boolean
        get() = prefs.getBoolean("psiphon_restriction_mode", false)
        set(v) = prefs.edit().putBoolean("psiphon_restriction_mode", v).apply()

    // ------------------------------------------------------------ Aether Core settings

    /** Aether connection mode: masque, gool, wg, mim */
    var aetherMode: String
        get() = prefs.getString("aether_mode", "masque") ?: "masque"
        set(v) = prefs.edit().putString("aether_mode", v).apply()

    /** Aether endpoint scan mode: turbo, balanced, thorough, stealth, ironclad */
    var aetherScanMode: String
        get() = prefs.getString("aether_scan", "balanced") ?: "balanced"
        set(v) = prefs.edit().putString("aether_scan", v).apply()

    /** Anti-DPI noise profile: none, firewall, iran */
    var aetherNoiseProfile: String
        get() = prefs.getString("aether_noise", "firewall") ?: "firewall"
        set(v) = prefs.edit().putString("aether_noise", v).apply()

    /** Force HTTP/2 instead of QUIC (when UDP is blocked) */
    var aetherForceH2: Boolean
        get() = prefs.getBoolean("aether_h2", true)
        set(v) = prefs.edit().putBoolean("aether_h2", v).apply()

    // ---- Scanner result cache
    var cachedEdgeIps: String
        get() = prefs.getString("cached_edge_ips", "") ?: ""
        set(v) = prefs.edit().putString("cached_edge_ips", v).apply()

    var cachedSniList: String
        get() = prefs.getString("cached_sni_list", "") ?: ""
        set(v) = prefs.edit().putString("cached_sni_list", v).apply()

    var scanCacheTime: Long
        get() = prefs.getLong("scan_cache_time", 0)
        set(v) = prefs.edit().putLong("scan_cache_time", v).apply()

    fun coreOptions() = CoreOptions(
        bypassIran = bypassIran,
        blockAds = blockAds,
        blockQuic = blockQuic,
        dnsServers = dns.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() },
        mtu = mtu,
        ipv6 = ipv6,
        fragmentEnabled = fragmentEnabled,
        fragmentLength = fragmentLength,
        fragmentInterval = fragmentInterval,
        fragmentPackets = fragmentPackets,
        muxEnabled = muxEnabled,
        muxConcurrency = muxConcurrency,
        muxXudpConcurrency = muxXudpConcurrency,
        muxXudpProxyUDP443 = muxXudpProxyUDP443,
        sniSpoof = sniSpoof,
        dnsMethod = dnsMethod,
        fakeDns = fakeDns,
    )

    companion object {
        const val DEFAULT_PING_URL = "https://www.gstatic.com/generate_204"

        @Volatile private var instance: Store? = null
        fun get(ctx: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(ctx.applicationContext).also { instance = it }
        }
    }
}
