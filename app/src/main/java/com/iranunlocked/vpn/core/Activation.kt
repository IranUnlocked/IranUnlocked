package com.iranunlocked.vpn.core

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Offline activation codes issued by the Telegram bot.
 * code = "IU-" + base64url( payload(19) | signature(64, r||s) )
 * payload = version(1) | device(6) | expiry unix seconds(4, BE) | telegram user id(8, BE)
 */
object Activation {

    /** ECDSA P-256 public key (SPKI, base64) matching the bot's PRIVATE_KEY. */
    private const val PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEHOrGiM5hKzJYnZdQJjg+9KyBYU/GAmryhoGwfp/E9+runR9ez4KayUxB9BCO3wX68GJn9gnIBQ9QzFB4NnbRsQ=="

    const val BOT_USERNAME = "IranUnlocked_bot"
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    class Result(val valid: Boolean, val expiresAt: Long, val userId: Long, val reason: Reason)
    enum class Reason { OK, MALFORMED, BAD_SIGNATURE, OTHER_DEVICE, EXPIRED, REVOKED }

    /** 6 bytes derived from a stable per-install id. */
    fun deviceBytes(androidId: String, packageName: String): ByteArray {
        val d = MessageDigest.getInstance("SHA-256").digest("IranUnlocked-device:$androidId:$packageName".toByteArray())
        return d.copyOf(6)
    }

    /** 10-char Crockford base32 code shown to the user (e.g. "K7QX2MPA9F"). */
    fun deviceCode(bytes: ByteArray): String {
        var bits = BigInteger(1, bytes)
        val sb = StringBuilder()
        repeat(10) {
            sb.insert(0, CROCKFORD[bits.and(BigInteger.valueOf(31)).toInt()])
            bits = bits.shiftRight(5)
        }
        return sb.toString()
    }

    fun formatDeviceCode(code: String) = code.substring(0, 5) + "-" + code.substring(5)

    /** Finds an activation code inside arbitrary text (e.g. a copied Telegram message). */
    fun extract(text: String): String? = Regex("IU-[A-Za-z0-9_-]{100,}").find(text)?.value

    fun verify(code: String, device: ByteArray, nowSeconds: Long = System.currentTimeMillis() / 1000): Result {
        val raw = extract(code.trim()) ?: return Result(false, 0, 0, Reason.MALFORMED)
        val all = b64urlDecode(raw.removePrefix("IU-")) ?: return Result(false, 0, 0, Reason.MALFORMED)
        if (all.size != 19 + 64 || all[0].toInt() != 1) return Result(false, 0, 0, Reason.MALFORMED)
        val payload = all.copyOfRange(0, 19)
        val sig = all.copyOfRange(19, 83)

        val ok = try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(b64Decode(PUBLIC_KEY)))
            val s = Signature.getInstance("SHA256withECDSA")
            s.initVerify(key)
            s.update(payload)
            s.verify(rawToDer(sig))
        } catch (e: Exception) {
            false
        }
        val expiry = readLong(payload, 7, 4)
        val user = readLong(payload, 11, 8)
        if (!ok) return Result(false, expiry, user, Reason.BAD_SIGNATURE)
        if (!payload.copyOfRange(1, 7).contentEquals(device)) return Result(false, expiry, user, Reason.OTHER_DEVICE)
        if (expiry <= nowSeconds) return Result(false, expiry, user, Reason.EXPIRED)
        return Result(true, expiry, user, Reason.OK)
    }

    private fun readLong(b: ByteArray, off: Int, len: Int): Long {
        var v = 0L
        for (i in 0 until len) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    /** WebCrypto returns r||s; Java expects ASN.1 DER SEQUENCE { INTEGER r, INTEGER s }. */
    private fun rawToDer(sig: ByteArray): ByteArray {
        fun int(x: ByteArray): ByteArray {
            var i = 0
            while (i < x.size - 1 && x[i].toInt() == 0) i++
            var v = x.copyOfRange(i, x.size)
            if (v[0].toInt() and 0x80 != 0) v = byteArrayOf(0) + v
            return byteArrayOf(0x02, v.size.toByte()) + v
        }
        val body = int(sig.copyOfRange(0, 32)) + int(sig.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun b64Decode(s: String): ByteArray = b64urlDecode(s.replace('+', '-').replace('/', '_').trimEnd('='))!!

    /** Minimal base64url decoder (works on every API level and on the JVM). */
    fun b64urlDecode(s: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buf = 0
        var bits = 0
        for (ch in s) {
            val c = when (ch) { '-' -> '+'; '_' -> '/'; else -> ch }
            val v = B64.indexOf(c)
            if (v < 0) return null
            buf = (buf shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buf shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}
