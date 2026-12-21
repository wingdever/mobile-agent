package com.wing.mobileagent.notify

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.wing.mobileagent.MobileAgentApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The periodic background check (ledger/plans/relay.md §7.3): while the app
 * is not in front, every 15 minutes or so (Android's floor) with a network,
 * fetch from the relays without sending or signing anything, then notify.
 */
class TalkJobService : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val host = (application as MobileAgentApp).runtime
        job = host.scope.launch(Dispatchers.IO) {
            runCatching { host.talkBackgroundCheck() }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 4201

        /**
         * Schedules the check (again); does nothing when it is already scheduled.
         * Never throws: a phone that refuses the job loses background checks, not the app.
         */
        fun schedule(context: Context) {
            runCatching { scheduleOrThrow(context) }.onFailure { android.util.Log.w("TalkJobService", "not scheduled", it) }
        }

        private fun scheduleOrThrow(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, TalkJobService::class.java))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            scheduler.schedule(info)
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }
}
