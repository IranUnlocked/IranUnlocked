package com.iranunlocked.vpn.core

import android.content.Context
import com.iranunlocked.vpn.data.Profile
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.Subscription
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-protected backup of the user's subscriptions and configs, so it can be
 * restored on another phone. The password-derived key (PBKDF2) means the file is
 * portable, unlike the device-bound Keystore key used for at-rest storage.
 *
 * Layout: "IUBK1\n" | salt(16) | iv(12) | AES-256-GCM(ciphertext+tag)
 */
object Backup {

    private val MAGIC = "IUBK1\n".toByteArray(Charsets.US_ASCII)
    private const val SALT = 16
    private const val IV = 12
    private const val ITER = 120_000

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITER, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    fun export(ctx: Context, password: String): ByteArray {
        val store = Store.get(ctx)
        val root = JSONObject()
        root.put("v", 1)
        root.put("subs", JSONArray().apply { store.subscriptions().forEach { put(it.toJson()) } })
        root.put("profiles", JSONArray().apply { store.profiles().forEach { put(it.toJson()) } })
        val ovpn = JSONObject()
        store.profiles().filter { it.isOpenVpn }.forEach { p ->
            OvpnConfig.read(ctx, p.id)?.let { ovpn.put(p.id, it) }
        }
        root.put("ovpn", ovpn)

        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt))
        val body = c.doFinal(root.toString().toByteArray(Charsets.UTF_8))
        return MAGIC + salt + c.iv + body
    }

    /** Merges the backup into the current store. Returns how many new configs were added.
     *  Throws if the file is invalid or the password is wrong. */
    fun import(ctx: Context, data: ByteArray, password: String): Int {
        require(data.size > MAGIC.size + SALT + IV) { "bad backup file" }
        require(data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "bad backup file" }
        var off = MAGIC.size
        val salt = data.copyOfRange(off, off + SALT); off += SALT
        val iv = data.copyOfRange(off, off + IV); off += IV
        val body = data.copyOfRange(off, data.size)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val plain = c.doFinal(body) // throws AEADBadTagException on wrong password
        val root = JSONObject(String(plain, Charsets.UTF_8))

        val store = Store.get(ctx)
        // subscriptions (by url)
        root.optJSONArray("subs")?.let { arr ->
            val subs = store.subscriptions()
            val have = subs.map { it.url }.toHashSet()
            for (i in 0 until arr.length()) {
                val s = Subscription.fromJson(arr.getJSONObject(i))
                if (s.url !in have) { subs.add(s); have.add(s.url) }
            }
            store.saveSubscriptions(subs)
        }
        // profiles (by link) + their ovpn text
        val ovpn = root.optJSONObject("ovpn")
        val toAdd = ArrayList<Profile>()
        root.optJSONArray("profiles")?.let { arr ->
            val have = store.profiles().map { it.link }.toHashSet()
            for (i in 0 until arr.length()) {
                val p = Profile.fromJson(arr.getJSONObject(i))
                if (p.link.isNotEmpty() && p.link in have) continue
                ovpn?.optString(p.id)?.takeIf { it.isNotEmpty() }?.let { OvpnConfig.save(ctx, p.id, it) }
                toAdd.add(p)
            }
        }
        return store.addProfiles(toAdd)
    }
}
