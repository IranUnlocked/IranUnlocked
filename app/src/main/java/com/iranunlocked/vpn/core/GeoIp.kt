package com.iranunlocked.vpn.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Offline IPv4 -> country lookup built from Xray's geoip.dat (protobuf GeoIPList).
 * The parsed table is cached in a compact binary file so later starts are instant.
 * CDN ranges (Cloudflare, CloudFront, Fastly) are tracked separately: for those the
 * IP says nothing about where the server really is.
 */
class GeoIp private constructor(
    private val starts: IntArray,   // sign-flipped (ip xor MIN_VALUE) so signed compare == unsigned compare
    private val ends: IntArray,
    private val codes: ShortArray,
    private val codeNames: Array<String>,
    private val cdnStarts: IntArray,
    private val cdnEnds: IntArray,
) {
    /** Two-letter country code, or null. */
    fun country(ip: Int): String? {
        val i = find(starts, ends, ip)
        return if (i >= 0) codeNames[codes[i].toInt()] else null
    }

    fun isCdn(ip: Int): Boolean = find(cdnStarts, cdnEnds, ip) >= 0

    private fun find(s: IntArray, e: IntArray, ip: Int): Int {
        val k = ip xor Int.MIN_VALUE
        var lo = 0
        var hi = s.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (s[mid] <= k) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return if (best >= 0 && e[best] >= k) best else -1
    }

    companion object {
        private val CDN_TAGS = setOf("CLOUDFLARE", "CLOUDFRONT", "FASTLY")
        private const val CACHE_VERSION = 1

        @Volatile private var instance: GeoIp? = null

        /** Loads (and caches) the table. Call from a background thread. */
        fun get(dir: File): GeoIp? {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val dat = File(dir, "geoip.dat")
                val cache = File(dir, "geoip4.cache")
                instance = try {
                    if (cache.exists() && cache.lastModified() >= dat.lastModified()) readCache(cache)
                    else build(dat).also { writeCache(it, cache) }
                } catch (e: Exception) {
                    try { build(dat).also { writeCache(it, cache) } } catch (e2: Exception) { null }
                }
                return instance
            }
        }

        fun parseIpv4(s: String): Int? {
            val p = s.split('.')
            if (p.size != 4) return null
            var v = 0
            for (x in p) {
                val n = x.toIntOrNull() ?: return null
                if (n !in 0..255) return null
                v = (v shl 8) or n
            }
            return v
        }

        // ------------------------------------------------------------ protobuf parsing

        private class Reader(val b: ByteArray, var pos: Int, val end: Int) {
            fun varint(): Long {
                var r = 0L
                var shift = 0
                while (true) {
                    val c = b[pos++].toInt() and 0xFF
                    r = r or ((c and 0x7F).toLong() shl shift)
                    if (c < 0x80) return r
                    shift += 7
                }
            }
            fun more() = pos < end
        }

        fun build(dat: File): GeoIp {
            val bytes = dat.readBytes()
            val ranges = ArrayList<LongArray>(600_000)   // [start, end, codeIndex]
            val cdn = ArrayList<LongArray>(20_000)
            val names = ArrayList<String>()
            val top = Reader(bytes, 0, bytes.size)
            while (top.more()) {
                val key = top.varint().toInt()
                if (key and 7 != 2) { skip(top, key and 7); continue }
                val len = top.varint().toInt()
                val entryEnd = top.pos + len
                val e = Reader(bytes, top.pos, entryEnd)
                var code: String? = null
                val cidrs = ArrayList<LongArray>()
                while (e.more()) {
                    val k = e.varint().toInt()
                    val field = k ushr 3
                    if (k and 7 == 2) {
                        val l = e.varint().toInt()
                        if (field == 1) code = String(bytes, e.pos, l, Charsets.UTF_8)
                        else if (field == 2) parseCidr(bytes, e.pos, e.pos + l)?.let { cidrs.add(it) }
                        e.pos += l
                    } else skip(e, k and 7)
                }
                top.pos = entryEnd
                val c = code?.uppercase() ?: continue
                when {
                    c in CDN_TAGS -> cdn.addAll(cidrs)
                    c.length == 2 -> {
                        val idx = names.size
                        names.add(c)
                        for (r in cidrs) ranges.add(longArrayOf(r[0], r[1], idx.toLong()))
                    }
                }
            }
            ranges.sortBy { it[0] }
            cdn.sortBy { it[0] }
            return GeoIp(
                IntArray(ranges.size) { (ranges[it][0].toInt()) xor Int.MIN_VALUE },
                IntArray(ranges.size) { (ranges[it][1].toInt()) xor Int.MIN_VALUE },
                ShortArray(ranges.size) { ranges[it][2].toInt().toShort() },
                names.toTypedArray(),
                IntArray(cdn.size) { (cdn[it][0].toInt()) xor Int.MIN_VALUE },
                IntArray(cdn.size) { (cdn[it][1].toInt()) xor Int.MIN_VALUE },
            )
        }

        private fun skip(r: Reader, wire: Int) {
            when (wire) {
                0 -> r.varint()
                1 -> r.pos += 8
                2 -> { val l = r.varint().toInt(); r.pos += l }
                5 -> r.pos += 4
            }
        }

        /** CIDR { bytes ip = 1; uint32 prefix = 2; } -> [start, end] for IPv4 only */
        private fun parseCidr(b: ByteArray, from: Int, to: Int): LongArray? {
            val r = Reader(b, from, to)
            var ip: Long = -1
            var prefix = 32
            while (r.more()) {
                val k = r.varint().toInt()
                when {
                    k == (1 shl 3 or 2) -> {
                        val l = r.varint().toInt()
                        if (l == 4) {
                            ip = ((b[r.pos].toLong() and 0xFF) shl 24) or ((b[r.pos + 1].toLong() and 0xFF) shl 16) or
                                ((b[r.pos + 2].toLong() and 0xFF) shl 8) or (b[r.pos + 3].toLong() and 0xFF)
                        }
                        r.pos += l
                    }
                    k == (2 shl 3) -> prefix = r.varint().toInt()
                    else -> skip(r, k and 7)
                }
            }
            if (ip < 0 || prefix !in 0..32) return null
            val size = 1L shl (32 - prefix)
            val start = ip and (size - 1).inv() and 0xFFFFFFFFL
            return longArrayOf(start, start + size - 1)
        }

        // ------------------------------------------------------------ cache

        private fun writeCache(g: GeoIp, f: File) {
            DataOutputStream(f.outputStream().buffered()).use { o ->
                o.writeInt(CACHE_VERSION)
                o.writeInt(g.codeNames.size); g.codeNames.forEach { o.writeUTF(it) }
                o.writeInt(g.starts.size)
                for (i in g.starts.indices) { o.writeInt(g.starts[i]); o.writeInt(g.ends[i]); o.writeShort(g.codes[i].toInt()) }
                o.writeInt(g.cdnStarts.size)
                for (i in g.cdnStarts.indices) { o.writeInt(g.cdnStarts[i]); o.writeInt(g.cdnEnds[i]) }
            }
        }

        private fun readCache(f: File): GeoIp {
            DataInputStream(f.inputStream().buffered()).use { i ->
                if (i.readInt() != CACHE_VERSION) throw IllegalStateException("old cache")
                val names = Array(i.readInt()) { i.readUTF() }
                val n = i.readInt()
                val s = IntArray(n); val e = IntArray(n); val c = ShortArray(n)
                for (k in 0 until n) { s[k] = i.readInt(); e[k] = i.readInt(); c[k] = i.readShort() }
                val m = i.readInt()
                val cs = IntArray(m); val ce = IntArray(m)
                for (k in 0 until m) { cs[k] = i.readInt(); ce[k] = i.readInt() }
                return GeoIp(s, e, c, names, cs, ce)
            }
        }
    }
}
