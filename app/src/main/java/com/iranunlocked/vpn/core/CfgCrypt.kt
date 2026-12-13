package com.iranunlocked.vpn.core

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Lightweight obfuscation for the OpenVPN configs stored on GitHub so they can't be grabbed as-is.
 * AES-256-GCM with a fixed app key. This stops casual copying from the repo; it is not protection
 * against someone who decompiles the app (the key ships inside it).
 * Blob format: "IUENC1:" + base64( iv(12) | ciphertext+tag ).
 */
object CfgCrypt {
    private const val MAGIC = "IUENC1:"

    // 32-byte AES key (shared by the user app and the admin app).
    private val KEY = byteArrayOf(
        0x49, 0x55, 0x6b, 0x37, 0x51, 0x2d, 0x39, 0x66, 0x5a, 0x31, 0x78, 0x43, 0x76, 0x4e, 0x38, 0x77,
        0x62, 0x47, 0x33, 0x6a, 0x4d, 0x35, 0x70, 0x59, 0x32, 0x72, 0x44, 0x38, 0x51, 0x74, 0x4c, 0x30
    )

    fun isEncrypted(s: String): Boolean = s.trimStart().startsWith(MAGIC)

    fun encrypt(text: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(KEY, "AES"), GCMParameterSpec(128, iv))
        val ct = c.doFinal(text.toByteArray())
        return MAGIC + Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(s: String): String? = try {
        val blob = Base64.decode(s.trim().removePrefix(MAGIC), Base64.DEFAULT)
        val iv = blob.copyOfRange(0, 12)
        val ct = blob.copyOfRange(12, blob.size)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(KEY, "AES"), GCMParameterSpec(128, iv))
        String(c.doFinal(ct))
    } catch (e: Exception) { null }

    /** Returns the plaintext: decrypts an encrypted blob, otherwise returns the input unchanged. */
    fun open(s: String): String = if (isEncrypted(s)) (decrypt(s) ?: s) else s
}
