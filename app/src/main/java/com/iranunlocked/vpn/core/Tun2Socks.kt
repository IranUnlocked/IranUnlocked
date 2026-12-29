package com.iranunlocked.vpn.core

import android.util.Log
import java.io.File

/**
 * JNI wrapper for hev-socks5-tunnel — a lightweight native tun2socks.
 * Replaces XrayCore for Firefox engine to avoid dual Go runtime conflict.
 *
 * The native library (libhev-socks5-tunnel.so) is built with:
 *   PKGNAME=com/iranunlocked/vpn/core  CLSNAME=Tun2Socks
 * so JNI_OnLoad registers methods on this class.
 */
object Tun2Socks {
    private const val TAG = "Tun2Socks"

    init {
        try {
            System.loadLibrary("hev-socks5-tunnel")
            Log.i(TAG, "hev-socks5-tunnel native library loaded")
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "Failed to load hev-socks5-tunnel: ${e.message}")
        }
    }

    /**
     * Start the tunnel. Runs hev-socks5-tunnel in a native thread.
     * @param configPath path to the YAML config file
     * @param fd the TUN file descriptor from VpnService
     * @return true if started successfully
     */
    fun start(configPath: String, tunFd: Int): Boolean {
        if (TProxyIsRunning()) {
            Log.w(TAG, "Already running, stopping first")
            stop()
        }
        Log.i(TAG, "Starting tun2socks: config=$configPath fd=$tunFd")
        val ok = TProxyStartService(configPath, tunFd)
        Log.i(TAG, "tun2socks start result: $ok, running=${TProxyIsRunning()}")
        return ok
    }

    fun stop(): Boolean {
        Log.i(TAG, "Stopping tun2socks")
        val ok = TProxyStopService()
        Log.i(TAG, "tun2socks stop result: $ok")
        return ok
    }

    val isRunning: Boolean get() = try { TProxyIsRunning() } catch (_: Exception) { false }

    data class Stats(val txPackets: Long, val txBytes: Long, val rxPackets: Long, val rxBytes: Long)

    fun getStats(): Stats? {
        return try {
            val arr = TProxyGetStats() ?: return null
            if (arr.size >= 4) Stats(arr[0], arr[1], arr[2], arr[3]) else null
        } catch (_: Exception) { null }
    }

    /**
     * Write a hev-socks5-tunnel YAML config file.
     * Returns the absolute path to the config file.
     */
    fun writeConfig(
        cacheDir: File,
        socksHost: String,
        socksPort: Int,
        mtu: Int = 1500
    ): String {
        val config = buildString {
            appendLine("tunnel:")
            appendLine("  mtu: $mtu")
            appendLine("  ipv4:")
            appendLine("    address: 172.19.0.2")
            appendLine("    gateway: 172.19.0.1")
            appendLine("  ipv6:")
            appendLine("    address: 'fdfe:dcba:9876::2'")
            appendLine("    gateway: 'fdfe:dcba:9876::1'")
            appendLine()
            appendLine("socks5:")
            appendLine("  port: $socksPort")
            appendLine("  address: '$socksHost'")
            appendLine("  udp: 'udp'")
            appendLine()
            appendLine("misc:")
            appendLine("  log-level: warn")
        }
        val configFile = File(cacheDir, "tun2socks.yml")
        configFile.writeText(config)
        Log.i(TAG, "Config written: ${configFile.absolutePath}")
        return configFile.absolutePath
    }

    // Native methods — names must match hev-jni.c JNINativeMethod table
    @JvmStatic private external fun TProxyStartService(configPath: String, fd: Int): Boolean
    @JvmStatic private external fun TProxyStopService(): Boolean
    @JvmStatic private external fun TProxyIsRunning(): Boolean
    @JvmStatic private external fun TProxyGetStats(): LongArray?
}
