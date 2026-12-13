package com.nb3.studio.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nb3.studio.MainActivity
import com.nb3.studio.NB3Application
import com.nb3.studio.R
import com.nb3.studio.engine.needsCheck
import com.nb3.studio.model.AsyncBatchJobRecord
import java.util.concurrent.TimeUnit

/** One network check per run. WorkManager owns the wait, including across process restarts. */
class BatchExecutionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = NB3Application.from(applicationContext).repository
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return Result.success()
        val name = inputData.getString(JOB_NAME)
        // Workers enqueued by older versions have no job name.
        if (name == null) {
            schedule(applicationContext, repo.state.value.asyncJobs)
            return Result.success()
        }
        val count = repo.batchMonitor.check(apiKey, name)
        if (count > 0) runCatching { notifyCompletion(count) }
        val jobs = repo.state.value.asyncJobs
        if (jobs.any { it.name == name && it.needsCheck }) return Result.retry()
        // A completed first stage may have added another job.
        schedule(applicationContext, jobs)
        return Result.success()
    }

    private fun notifyCompletion(count: Int) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "出力", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            applicationContext, 101,
            Intent(applicationContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("${count}枚を出力しました")
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(3702, notification)
    }

    companion object {
        private const val JOB_NAME = "batch"
        private const val CHANNEL_ID = "nb3_batch_channel"

        fun schedule(context: Context, jobs: List<AsyncBatchJobRecord>) {
            val workManager = WorkManager.getInstance(context)
            for (job in jobs.filter { it.needsCheck }) {
                val request = OneTimeWorkRequestBuilder<BatchExecutionWorker>()
                    .setInputData(workDataOf(JOB_NAME to job.name))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                    .build()
                workManager.enqueueUniqueWork("nb3_${job.name}", ExistingWorkPolicy.KEEP, request)
            }
        }
    }
}
