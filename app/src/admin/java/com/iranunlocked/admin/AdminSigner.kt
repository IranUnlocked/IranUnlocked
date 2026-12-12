package com.iranunlocked.admin

import com.iranunlocked.vpn.core.Activation
import org.json.JSONObject
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec

/**
 * Signs activation codes offline with the bot's ECDSA P-256 private key (JWK), producing exactly the
 * same format the app verifies: code = "IU-" + base64url( payload(19) | signature r||s (64) ),
 * payload = version(1) | device(6) | expiry unix seconds(4, BE) | telegram user id(8, BE).
 */
object AdminSigner {
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    private fun p256(): ECParameterSpec {
        val p = java.security.AlgorithmParameters.getInstance("EC")
        p.init(ECGenParameterSpec("secp256r1"))
        return p.getParameterSpec(ECParameterSpec::class.java)
    }

    private fun privateFromJwk(jwkJson: String): java.security.PrivateKey {
        val o = JSONObject(jwkJson.trim())
        val d = BigInteger(1, Activation.b64urlDecode(o.getString("d")) ?: error("bad d"))
        return KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(d, p256()))
    }

    /** Reverse of Activation.deviceCode: 10 Crockford chars → 6 device bytes. */
    fun deviceBytes(code: String): ByteArray? {
        val norm = code.uppercase().filter { it != '-' && it != ' ' }
            .map { when (it) { 'O' -> '0'; 'I' -> '1'; 'L' -> '1'; else -> it } }
            .joinToString("")
        if (norm.length != 10) return null
        var bits = BigInteger.ZERO
        for (ch in norm) {
            val v = CROCKFORD.indexOf(ch)
            if (v < 0) return null
            bits = bits.shiftLeft(5).or(BigInteger.valueOf(v.toLong()))
        }
        val mask = BigInteger.ONE.shiftLeft(48).subtract(BigInteger.ONE)
        var b = bits.and(mask)
        val out = ByteArray(6)
        for (i in 5 downTo 0) { out[i] = b.and(BigInteger.valueOf(0xFF)).toInt().toByte(); b = b.shiftRight(8) }
        return out
    }

    /** Builds a signed activation code. [expirySeconds] is an absolute unix time. */
    fun makeCode(jwkJson: String, device: ByteArray, expirySeconds: Long, userId: Long = 0): String {
        val payload = ByteArray(19)
        payload[0] = 1
        System.arraycopy(device, 0, payload, 1, 6)
        putUInt(payload, 7, 4, expirySeconds)
        putUInt(payload, 11, 8, userId)
        val s = Signature.getInstance("SHA256withECDSA")
        s.initSign(privateFromJwk(jwkJson))
        s.update(payload)
        val raw = derToRaw(s.sign())
        return "IU-" + b64url(payload + raw)
    }

    private fun putUInt(b: ByteArray, off: Int, len: Int, v: Long) {
        for (i in 0 until len) b[off + i] = ((v shr (8 * (len - 1 - i))) and 0xFF).toByte()
    }

    /** ASN.1 DER SEQUENCE{INTEGER r, INTEGER s} → raw 64-byte r||s. */
    private fun derToRaw(der: ByteArray): ByteArray {
        var i = 0
        require(der[i].toInt() == 0x30); i++
        if (der[i].toInt() and 0x80 != 0) i += (der[i].toInt() and 0x7f) + 1 else i++
        require(der[i].toInt() == 0x02); i++
        val rlen = der[i].toInt() and 0xFF; i++
        val r = der.copyOfRange(i, i + rlen); i += rlen
        require(der[i].toInt() == 0x02); i++
        val slen = der[i].toInt() and 0xFF; i++
        val sv = der.copyOfRange(i, i + slen)
        return to32(r) + to32(sv)
    }

    private fun to32(x: ByteArray): ByteArray {
        var st = 0
        while (st < x.size - 1 && x[st].toInt() == 0) st++
        val v = x.copyOfRange(st, x.size)
        val out = ByteArray(32)
        System.arraycopy(v, 0, out, 32 - v.size, v.size)
        return out
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private fun b64url(data: ByteArray): String {
        val sb = StringBuilder()
        var buf = 0; var bits = 0
        for (by in data) {
            buf = (buf shl 8) or (by.toInt() and 0xFF); bits += 8
            while (bits >= 6) { bits -= 6; sb.append(B64[(buf shr bits) and 0x3F]) }
        }
        if (bits > 0) sb.append(B64[(buf shl (6 - bits)) and 0x3F])
        return sb.toString()
    }
}
