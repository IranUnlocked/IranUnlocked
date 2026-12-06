package com.iranunlocked.vpn.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * On-device file encryption.
 *
 * Files are encrypted with AES-256-GCM. The key lives in the Android Keystore
 * ("AndroidKeyStore"), so the raw key never leaves the device's secure hardware
 * and never appears in the app's files. An encrypted blob copied off the device
 * (backup, adb pull, stolen phone with root) cannot be decrypted elsewhere.
 *
 * Blob layout:  [ 12-byte IV ][ ciphertext + 16-byte GCM tag ]
 */
object Crypt {

    private const val KEY_ALIAS = "iu_file_key_v1"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        val body = c.doFinal(plain)
        return iv + body
    }

    private fun decrypt(blob: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, blob, 0, IV_LEN))
        return c.doFinal(blob, IV_LEN, blob.size - IV_LEN)
    }

    /** Encrypt [text] and write it to [f] atomically. */
    fun writeText(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(encrypt(text.toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(f)) { f.writeBytes(tmp.readBytes()); tmp.delete() }
    }

    /** Read and decrypt [f]. Returns null if the file is missing or cannot be decrypted. */
    fun readText(f: File): String? {
        if (!f.exists()) return null
        return try { String(decrypt(f.readBytes()), Charsets.UTF_8) } catch (_: Exception) { null }
    }

    /**
     * If a legacy plaintext file [legacy] exists, encrypt it into [enc] and delete the plaintext.
     * Safe to call on every read; does nothing once migration has happened.
     */
    fun migrate(legacy: File, enc: File) {
        if (legacy.exists() && !enc.exists()) {
            try {
                writeText(enc, legacy.readText())
                legacy.delete()
            } catch (_: Exception) { }
        }
    }
}
