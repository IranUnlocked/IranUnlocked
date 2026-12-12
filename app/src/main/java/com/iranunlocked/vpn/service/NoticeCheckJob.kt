package com.iranunlocked.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.iranunlocked.vpn.App
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.MainActivity

/**
 * Periodically checks notice.txt in the background and posts a system
 * notification whenever the content changes — even when the app is closed.
 */
class NoticeCheckJob : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            try { checkAndNotify(this) } catch (_: Exception) { }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true

    companion object {
        private const val JOB_ID = 1002
        private const val INTERVAL_MS = 15L * 60 * 1000 // 15 minutes
        private const val CHANNEL_ID = "notice"
        private const val NOTIF_ID = 4210

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            // Don't re-schedule if already pending/running
            for (j in js.allPendingJobs) if (j.id == JOB_ID) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, NoticeCheckJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(INTERVAL_MS)
                .setPersisted(true)
                .build()
            try { js.schedule(job) } catch (_: Exception) { }
        }

        /** Shared logic: fetch notice, compare hash, post notification if changed. */
        fun checkAndNotify(ctx: Context) {
            val text = try {
                java.net.URL(App.NOTICE_URL).openStream().bufferedReader().use { it.readText() }.trim()
            } catch (_: Exception) { return }
            if (text.isEmpty()) return
            val sp = ctx.getSharedPreferences("notice", Context.MODE_PRIVATE)
            if (sp.getInt("shown", 0) == text.hashCode()) return
            sp.edit().putInt("shown", text.hashCode()).apply()
            postNotice(ctx, text)
        }

        private fun postNotice(ctx: Context, text: String) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, ctx.getString(R.string.app_name),
                        NotificationManager.IMPORTANCE_DEFAULT))
            }
            val pi = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                Notification.Builder(ctx, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(ctx)
            val n = b.setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(ctx.getString(R.string.app_name))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(NOTIF_ID, n)
        }
    }
}
