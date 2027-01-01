package io.github.jlyon9.dekphone

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Installs development versions once a day, while nobody is using the phone. */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            try {
                val policy = Policy(this)
                val updater = Updater(applicationContext, policy)
                if (policy.isActive && policy.developmentVersions) updater.newerVersion()?.let(updater::install)
            } catch (e: Exception) {
                Log.e(TAG, "Automatic update failed", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1

        fun schedule(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            when {
                !on -> jobs.cancel(ID)
                jobs.getPendingJob(ID) == null -> jobs.schedule(
                    JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
                        .setPeriodic(TimeUnit.DAYS.toMillis(1))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setRequiresDeviceIdle(true)
                        .setPersisted(true)
                        .build()
                )
            }
        }
    }
}
