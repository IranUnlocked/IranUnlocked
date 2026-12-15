package com.iranunlocked.vpn.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.SubscriptionUpdater

/** Periodically refreshes enabled subscriptions while the app is in the background. */
class SubUpdateJob : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            try {
                if (Store.get(this).autoUpdateSubs || Store.get(this).bgUpdate) {
                    SubscriptionUpdater.updateAll(this)
                }
            } catch (_: Exception) { }
            // Also recheck worker activation in background
            try { com.iranunlocked.vpn.core.License.recheckWorkerActivation(this) } catch (_: Exception) { }
            jobFinished(params, false)
        }.start()
        return true // work continues on the thread
    }

    override fun onStopJob(params: JobParameters?): Boolean = true // reschedule if interrupted

    companion object {
        private const val JOB_ID = 1001
        private const val EVERY_MS = 6L * 60 * 60 * 1000 // 6 hours

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, SubUpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(EVERY_MS)
                .setPersisted(true)
                .build()
            try { js.schedule(job) } catch (_: Exception) { }
        }

        fun cancel(ctx: Context) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            try { js.cancel(JOB_ID) } catch (_: Exception) { }
        }
    }
}
