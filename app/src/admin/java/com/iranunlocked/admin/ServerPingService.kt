package com.iranunlocked.admin

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.iranunlocked.vpn.R
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Background ping monitor: pings OpenVPN servers every N hours.
 * When a server doesn't respond, sends a notification.
 * Scheduling is via AlarmManager repeating alarm.
 */
class ServerPingService : Service() {

    companion object {
        const val CHANNEL = "server_ping"
        const val NOTIF_ID = 9920
        const val RESULT_NOTIF_ID = 9921
        private const val PREF = "server_ping_pref"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_INTERVAL = "interval_hours"
        private const val KEY_LAST_RUN = "last_run"
        private const val KEY_LAST_RESULT = "last_result"

        fun isEnabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
            if (on) schedule(ctx) else cancel(ctx)
        }

        fun intervalHours(ctx: Context): Int =
            ctx.getSharedPreferences(PREF, MODE_PRIVATE).getInt(KEY_INTERVAL, 6)

        fun setInterval(ctx: Context, hours: Int) {
            ctx.getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_INTERVAL, hours).apply()
            if (isEnabled(ctx)) schedule(ctx)
        }

        fun lastRun(ctx: Context): Long =
            ctx.getSharedPreferences(PREF, MODE_PRIVATE).getLong(KEY_LAST_RUN, 0)

        fun lastResult(ctx: Context): String =
            ctx.getSharedPreferences(PREF, MODE_PRIVATE).getString(KEY_LAST_RESULT, "") ?: ""

        fun schedule(ctx: Context) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val pi = pendingIntent(ctx)
            am.cancel(pi)
            val interval = intervalHours(ctx) * 3600_000L
            am.setRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + interval,
                interval,
                pi
            )
        }

        fun cancel(ctx: Context) {
            ctx.getSystemService(AlarmManager::class.java).cancel(pendingIntent(ctx))
        }

        /** Run once now (also used from admin UI). */
        fun runNow(ctx: Context) {
            val i = Intent(ctx, ServerPingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        private fun pendingIntent(ctx: Context): PendingIntent {
            val i = Intent(ctx, PingAlarmReceiver::class.java)
            return PendingIntent.getBroadcast(ctx, 9920, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL, "پینگ سرورها", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        startForeground(NOTIF_ID, buildNotif("در حال پینگ سرورها…"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread {
            try {
                doPing()
            } catch (_: Exception) {
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }

    private fun doPing() {
        val token = AdminStore.token(this)
        if (token.isEmpty()) return

        // Fetch config list from GitHub
        val repo = AdminConfig.APP_REPO
        val indexPath = AdminConfig.OVPN_INDEX
        val url = "https://api.github.com/repos/$repo/contents/$indexPath"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/vnd.github.v3.raw")
        conn.connectTimeout = 15000; conn.readTimeout = 15000
        val indexText = conn.inputStream.bufferedReader().readText()
        val names = indexText.lines().map { it.trim() }.filter { it.isNotEmpty() }

        if (names.isEmpty()) return

        // For each server, try to extract IP/host from config and ping
        val dead = mutableListOf<String>()
        val alive = mutableListOf<String>()

        for (name in names) {
            try {
                val cfgUrl = "https://api.github.com/repos/$repo/contents/${AdminConfig.OVPN_DIR}$name"
                val c2 = URL(cfgUrl).openConnection() as HttpURLConnection
                c2.setRequestProperty("Authorization", "Bearer $token")
                c2.setRequestProperty("Accept", "application/vnd.github.v3.raw")
                c2.connectTimeout = 10000; c2.readTimeout = 10000
                val raw = c2.inputStream.bufferedReader().readText()

                // Decrypt if encrypted
                val cfg = try { com.iranunlocked.vpn.core.CfgCrypt.decrypt(raw) ?: raw } catch (_: Exception) { raw }

                // Extract remote host and port
                val remoteLine = cfg.lines().firstOrNull { it.trimStart().startsWith("remote ") } ?: continue
                val parts = remoteLine.trim().split("\\s+".toRegex())
                if (parts.size < 3) continue
                val host = parts[1]
                val port = parts[2].toIntOrNull() ?: 443

                // TCP connect test
                val socket = java.net.Socket()
                try {
                    socket.connect(java.net.InetSocketAddress(host, port), 5000)
                    alive.add(name)
                } catch (_: Exception) {
                    dead.add(name)
                } finally {
                    try { socket.close() } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                dead.add(name)
            }
        }

        val now = System.currentTimeMillis()
        val pref = getSharedPreferences(PREF, MODE_PRIVATE)
        pref.edit()
            .putLong(KEY_LAST_RUN, now)
            .putString(KEY_LAST_RESULT, "alive=${alive.size},dead=${dead.size},total=${names.size}")
            .apply()

        // Also save to admin_server_check for main screen card
        getSharedPreferences("admin_server_check", MODE_PRIVATE).edit()
            .putLong("time", now)
            .putInt("total", names.size)
            .putInt("alive", alive.size)
            .putInt("dead", dead.size)
            .putInt("noResponse", 0)
            .apply()

        AdminLog.log(this, "پینگ خودکار", "alive=${alive.size}, dead=${dead.size}, total=${names.size}")

        // Notify if any dead
        if (dead.isNotEmpty()) {
            val nm = getSystemService(NotificationManager::class.java)
            // Alert channel
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel("server_ping_alert", "هشدار سرور", NotificationManager.IMPORTANCE_HIGH)
                nm.createNotificationChannel(ch)
            }
            val text = "⚠️ ${dead.size} سرور از ${names.size} پاسخ نداد"
            val detail = dead.take(5).joinToString("\n")
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                Notification.Builder(this, "server_ping_alert")
            else @Suppress("DEPRECATION") Notification.Builder(this)

            builder.setSmallIcon(R.drawable.ic_shield_check)
                .setContentTitle("وضعیت سرورها")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText("$text\n$detail"))
                .setAutoCancel(true)
            nm.notify(RESULT_NOTIF_ID, builder.build())
        }
    }

    private fun buildNotif(text: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        b.setSmallIcon(R.drawable.ic_shield_check)
        b.setContentText(text)
        b.setOngoing(true)
        return b.build()
    }
}

/** Receives alarm broadcasts to start the ping service. */
class PingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        if (ServerPingService.isEnabled(ctx)) {
            ServerPingService.runNow(ctx)
        }
    }
}
