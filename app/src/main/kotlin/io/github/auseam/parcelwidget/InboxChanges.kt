package io.github.auseam.parcelwidget

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.provider.Telephony
import android.util.Log

class InboxRestart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        val pending = goAsync()
        ParcelWork.arrivals.execute {
            try {
                InboxChanges.catchUp(app)
                PickupWidget.refresh(app)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Some messaging apps write the provider without sending a public SMS broadcast. */
class InboxChanges : JobService() {
    private val active = mutableMapOf<Int, JobParameters>()

    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId != REDRAW && !allowed(Manifest.permission.READ_SMS)) return false
        active[params.jobId] = params
        ParcelWork.queue.execute {
            var awaitingText = false
            try {
                if (params.jobId == REDRAW) {
                    PickupWidget.refresh(applicationContext, retryOnFailure = false)
                } else {
                    val days = options().getInt("days",14).coerceIn(1,90)
                    scanInbox(applicationContext, minOf(2, days)) { awaitingText = true }
                }
            }
            finally {
                mainExecutor.execute {
                    if (active.remove(params.jobId, params)) {
                        val permitted = allowed(Manifest.permission.READ_SMS)
                        val next = if (params.jobId == RETRY) params.extras.getInt("attempt") + 1 else 0
                        val retried = permitted && awaitingText && retryTextParts(next)
                        val replaced = permitted && params.jobId == ID && arm(this, replace = true)
                        if (!replaced && !(retried && params.jobId == RETRY)) {
                            jobFinished(params, permitted && params.jobId == ID)
                        }
                    }
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        active.remove(params.jobId)
        return params.jobId == REDRAW || allowed(Manifest.permission.READ_SMS)
    }

    // Some providers announce the header before writing its text parts and never notify again.
    private fun retryTextParts(attempt: Int): Boolean {
        val delays = longArrayOf(15_000, 45_000, 120_000)
        val delay = delays.getOrNull(attempt) ?: return false
        val scheduler = getSystemService(JobScheduler::class.java)
        if (attempt == 0 && scheduler.getPendingJob(RETRY) != null) return false
        val job = JobInfo.Builder(RETRY, ComponentName(this, InboxChanges::class.java))
            .setExtras(PersistableBundle().apply { putInt("attempt", attempt) })
            .setMinimumLatency(delay).setOverrideDeadline(delay + 10_000).build()
        return schedule(scheduler,job)
    }

    companion object {
        private const val RETRY = 103
        private const val ID = 102
        private const val CATCH_UP = 104
        private const val REDRAW = 105

        fun catchUp(context: Context) {
            MessageNotifications.ensureConnected(context)
            if (!context.allowed(Manifest.permission.READ_SMS)) return
            arm(context)
            scheduleOnce(context, CATCH_UP, 1_500)
        }

        fun redrawSoon(context: Context) = scheduleOnce(context, REDRAW, 5_000)

        @Synchronized private fun scheduleOnce(context: Context, id: Int, delay: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(id) != null) return
            val job = JobInfo.Builder(id, ComponentName(context, InboxChanges::class.java))
                .setMinimumLatency(delay).setOverrideDeadline(delay + 15_000).build()
            schedule(scheduler,job)
        }

        private fun schedule(scheduler: JobScheduler, job: JobInfo): Boolean {
            return try {
                scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
            } catch (_: IllegalStateException) {
                Log.w("ParcelWidget","Unable to schedule job ${job.id}")
                false
            }
        }

        fun arm(context: Context, replace: Boolean = false): Boolean {
            if (!context.allowed(Manifest.permission.READ_SMS)) return false
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!replace && scheduler.getPendingJob(ID) != null) return true
            val builder = JobInfo.Builder(ID, ComponentName(context, InboxChanges::class.java))
            for (uri in listOf(Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI, Telephony.MmsSms.CONTENT_URI)) {
                builder.addTriggerContentUri(JobInfo.TriggerContentUri(uri, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
            }
            return schedule(scheduler,builder.setTriggerContentUpdateDelay(1500).setTriggerContentMaxDelay(10000).build())
        }
    }
}
