package com.iranunlocked.vpn.core

import android.content.Context
import com.iranunlocked.vpn.data.Profile
import com.iranunlocked.vpn.data.Store
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Works out which country each server is really in (never from the flag in its name). */
object CountryDetector {

    private val probeSlots = Semaphore(3)

    /**
     * Offline pass: resolves each server address and looks the IP up in geoip.dat.
     * Servers behind a CDN get "CDN" (their real country needs [probe]). Returns true if anything changed.
     */
    fun classifyOffline(ctx: Context, profiles: List<Profile>): Boolean {
        val todo = profiles.filter { it.geoCountry.isEmpty() }
        if (todo.isEmpty()) return false
        XrayCore.init(ctx) // makes sure geoip.dat has been copied out of the APK
        val geo = GeoIp.get(File(ctx.filesDir, "assets")) ?: return false
        val pool = Executors.newFixedThreadPool(8)
        val results = HashMap<String, String>()
        try {
            val futures = todo.map { p -> p.id to pool.submit(Callable { resolve(p.address) }) }
            for ((id, f) in futures) {
                val ip = try { f.get(4, TimeUnit.SECONDS) } catch (e: Exception) { null } ?: continue
                results[id] = when {
                    geo.isCdn(ip) -> "CDN"
                    else -> geo.country(ip) ?: "-"
                }
            }
        } finally {
            pool.shutdownNow()
        }
        Store.get(ctx).updateCountries(emptyMap(), results)
        profiles.forEach { p -> results[p.id]?.let { p.geoCountry = it } }
        return results.isNotEmpty()
    }

    private fun resolve(host: String): Int? {
        GeoIp.parseIpv4(host)?.let { return it }
        if (host.contains(':')) return null // IPv6 literal: not in the table
        return try {
            val a = InetAddress.getAllByName(host).firstOrNull { it is Inet4Address } ?: return null
            val b = a.address
            ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
        } catch (e: Exception) {
            null
        }
    }

    /** Measures the real exit country through the server (at most 3 at a time). Saves and returns it. */
    fun probe(ctx: Context, p: Profile): String? {
        probeSlots.acquire()
        try {
            val code = XrayCore.probeCountry(ctx, p) ?: return null
            p.country = code
            Store.get(ctx).updateCountries(mapOf(p.id to code), emptyMap())
            return code
        } finally {
            probeSlots.release()
        }
    }
}
