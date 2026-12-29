package com.iranunlocked.admin

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECPublicKeySpec
import java.security.spec.ECPoint
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decodes AmirWeb Tunnel .amb config packages.
 *
 * Binary format: [AWT1(4)][locked(1)][salt(16)][iv(12)][ciphertext...][ECDSA-sig(64)]
 *
 * Decryption chain:
 *   1. ECDSA P-256 signature verification (last 64 bytes)
 *   2. AES-256-GCM decrypt with key from HKDF-SHA256
 *      - info = "AmirWeb/Tunnel/package/1" + optional PBKDF2 password factor
 *      - IKM  = AW_READER secret (base64url, extracted from APK)
 *   3. gzip decompress → JSON array of {name, message, config}
 */
object AmbDecoder {

    /** Default AmirWeb publisher ECDSA P-256 public key (from publisher.js) */
    private const val DEFAULT_PUB_X = "ePgFFZXvXyTsTSG3FRv0H6SBQ1vOTWlNqpjevMqyBSM"
    private const val DEFAULT_PUB_Y = "dhtpVKuvBMh7JbJBVLDJ21lC3AwYoOjJ1fn01ayhOL8"

    /** Default AW_READER from released APK v1.2.0 */
    private const val DEFAULT_READER = "8dgSsmYx4Es8tieVBHkzesu2rVwLVLBJM5N0BhohxQw"

    data class AmbConfig(
        val name: String,
        val message: String,
        val config: String,
        val type: String  // "OpenVPN" or "WireGuard"
    )

    data class AmbResult(
        val configs: List<AmbConfig>,
        val locked: Boolean,
        val signatureValid: Boolean
    )

    /**
     * Decode an .amb file.
     * @param data  raw base64url content of the .amb file (text, trimmed)
     * @param password  user password (may include leading @), or null
     * @param readerKey  AW_READER secret base64url, or null/empty for default
     * @param publisherJwk  publisher public key JWK JSON, or null/empty for default
     */
    fun decode(data: String, password: String?, readerKey: String? = null, publisherJwk: String? = null): AmbResult {
        val cleaned = data.trim().replace("amir://v1/", "").replace(Regex("\\s"), "")
        val bytes = base64urlDecode(cleaned)

        // Verify structure
        require(bytes.size >= 114) { "فایل خیلی کوچیکه" }
        val magic = String(bytes, 0, 4, Charsets.UTF_8)
        require(magic == "AWT1") { "فایل AMB نیست (magic: $magic)" }

        val locked = bytes[4].toInt() == 1
        val body = bytes.copyOfRange(0, bytes.size - 64)
        val sig = bytes.copyOfRange(bytes.size - 64, bytes.size)

        // Verify ECDSA P-256 signature
        val pubX: String
        val pubY: String
        if (!publisherJwk.isNullOrBlank()) {
            try {
                val jwk = org.json.JSONObject(publisherJwk)
                pubX = jwk.getString("x")
                pubY = jwk.getString("y")
            } catch (e: Exception) {
                throw IllegalArgumentException("کلید پابلیشر نامعتبره: ${e.message}")
            }
        } else {
            pubX = DEFAULT_PUB_X
            pubY = DEFAULT_PUB_Y
        }
        val sigValid = verifySignature(body, sig, pubX, pubY)

        val salt = body.copyOfRange(5, 21)
        val iv = body.copyOfRange(21, 33)
        val ciphertext = body.copyOfRange(33, body.size)
        val aad = body.copyOfRange(0, 33)

        val secret = readerKey ?: DEFAULT_READER

        // Try passwords in order
        val passwords = mutableListOf<String?>()
        if (password != null) {
            passwords.add(password)
            // also try with/without leading @
            if (password.startsWith("@")) passwords.add(password.removePrefix("@"))
            else passwords.add("@$password")
        }
        if (!locked) passwords.add(null)
        passwords.add(null) // always try without password too

        var lastError: Exception? = null
        for (pw in passwords.distinct()) {
            try {
                val key = deriveKey(secret, pw, salt)
                val plain = decryptAesGcm(key, iv, aad, ciphertext)
                val json = gunzip(plain)
                val list = parseConfigs(json)
                return AmbResult(list, locked, sigValid)
            } catch (e: Exception) {
                lastError = e
            }
        }

        throw lastError ?: IllegalStateException("رمزگشایی ناموفق")
    }

    private fun verifySignature(body: ByteArray, sig: ByteArray, pubXb64: String = DEFAULT_PUB_X, pubYb64: String = DEFAULT_PUB_Y): Boolean {
        return try {
            val params = AlgorithmParameters.getInstance("EC")
            params.init(ECGenParameterSpec("secp256r1"))
            val ecSpec = params.getParameterSpec(ECParameterSpec::class.java)

            val x = BigInteger(1, base64urlDecode(pubXb64))
            val y = BigInteger(1, base64urlDecode(pubYb64))
            val point = ECPoint(x, y)
            val pubKeySpec = ECPublicKeySpec(point, ecSpec)
            val pubKey = KeyFactory.getInstance("EC").generatePublic(pubKeySpec)

            // Convert raw 64-byte sig (r||s) to DER for Java
            val r = BigInteger(1, sig.copyOfRange(0, 32))
            val s = BigInteger(1, sig.copyOfRange(32, 64))
            val derSig = encodeEcdsaDer(r, s)

            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initVerify(pubKey)
            signer.update(body)
            signer.verify(derSig)
        } catch (_: Exception) { false }
    }

    /** Encode r,s integers into ASN.1 DER ECDSA signature */
    private fun encodeEcdsaDer(r: BigInteger, s: BigInteger): ByteArray {
        val rb = r.toByteArray()
        val sb = s.toByteArray()
        val seq = ByteArrayOutputStream()
        seq.write(0x30) // SEQUENCE tag
        val body = ByteArrayOutputStream()
        body.write(0x02); body.write(rb.size); body.write(rb)
        body.write(0x02); body.write(sb.size); body.write(sb)
        val bodyBytes = body.toByteArray()
        seq.write(bodyBytes.size)
        seq.write(bodyBytes)
        return seq.toByteArray()
    }

    /**
     * Derive AES-256 key: HKDF-SHA256(IKM=reader, salt=salt, info="AmirWeb/Tunnel/package/1" + factor)
     * factor = PBKDF2-SHA256(password, salt, 600000 iters, 256 bits) if password given
     */
    private fun deriveKey(secret: String, password: String?, salt: ByteArray): ByteArray {
        val ikm = base64urlDecode(secret)

        var factor = ByteArray(0)
        if (password != null) {
            val spec = PBEKeySpec(
                java.text.Normalizer.normalize(password, java.text.Normalizer.Form.NFC).toCharArray(),
                salt, 600000, 256
            )
            factor = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }

        val info = "AmirWeb/Tunnel/package/1".toByteArray(Charsets.UTF_8) + factor
        return hkdfSha256(ikm, salt, info, 32)
    }

    /** HKDF-SHA256 extract-and-expand */
    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        // Extract
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)

        // Expand
        val mac2 = Mac.getInstance("HmacSHA256")
        mac2.init(SecretKeySpec(prk, "HmacSHA256"))

        val result = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var i = 1
        while (offset < length) {
            mac2.reset()
            mac2.update(t)
            mac2.update(info)
            mac2.update(byteArrayOf(i.toByte()))
            t = mac2.doFinal()
            val toCopy = minOf(t.size, length - offset)
            System.arraycopy(t, 0, result, offset, toCopy)
            offset += toCopy
            i++
        }
        return result
    }

    private fun decryptAesGcm(key: ByteArray, iv: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    private fun gunzip(data: ByteArray): String {
        val bos = ByteArrayOutputStream()
        GZIPInputStream(data.inputStream()).use { it.copyTo(bos) }
        return bos.toString("UTF-8")
    }

    private fun parseConfigs(json: String): List<AmbConfig> {
        val arr = JSONArray(json)
        val list = mutableListOf<AmbConfig>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val name = obj.optString("name", "config_$i")
            val msg = obj.optString("message", "")
            val config = obj.optString("config", "")
            val type = detectType(config)
            list.add(AmbConfig(name, msg, config, type))
        }
        return list
    }

    private fun detectType(config: String): String {
        val trimmed = config.trim()
        return if (trimmed.contains("[Interface]") && trimmed.contains("[Peer]")) "WireGuard"
        else "OpenVPN"
    }

    private fun base64urlDecode(s: String): ByteArray {
        val std = s.replace('-', '+').replace('_', '/')
        return Base64.decode(std, Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
