package com.nb3.studio.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nb3.studio.MainActivity
import com.nb3.studio.NB3Application
import com.nb3.studio.R
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.BatchItemOverride
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.TaskMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File

/**
 * Battery-sipping WorkManager Foreground Service (`dataSync`) that exclusively monitors active
 * Official Gemini Async Batch API jobs (`JOB_STATE_PENDING` / `JOB_STATE_RUNNING`):
 * - Uses adaptive exponential backoff (10s -> 15s -> 22s -> 30s) over reused HTTP/2 sockets
 * - Auto-chains 2-stage 8K upscale batches (`2K Batch` -> `8K Batch`, 50% OFF all the way)
 * - Auto-downloads 8K results, saves losslessly to `Pictures/NB3` via MediaStore, and notifies user
 * - Releases foreground service immediately once all cloud jobs reach a terminal state
 */
class BatchExecutionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    override suspend fun getForegroundInfo(): ForegroundInfo {
        ensureNotificationChannel()
        return ForegroundInfo(
            NOTIFICATION_ID,
            buildNotification("Batch 監視中…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    override suspend fun doWork(): Result {
        val repo = NB3Application.from(applicationContext).repository
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) {
            repo.setBatchRunning(false)
            return Result.success()
        }

        ensureNotificationChannel()
        repo.setBatchRunning(true)

        var pollDelayMs = 10_000L
        var totalImported = 0

        try {
            runCatching {
                setForeground(
                    ForegroundInfo(
                        NOTIFICATION_ID,
                        buildNotification("Google Batch API 処理監視中…"),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    ),
                )
            }

            while (!isStopped) {
                val state = repo.state.value
                val activeJobs = state.asyncJobs.filter { isPendingOrRunning(it.state) && it.name.isNotBlank() }
                if (activeJobs.isEmpty()) break

                updateNotification("Batch 処理中 (${activeJobs.size}件) · 自動取得待機")
                var progressed = false

                for (job in activeJobs) {
                    if (isStopped) break
                    val updated = runCatching {
                        repo.apiClient.getAsyncBatchJobStatus(apiKey, job)
                    }.getOrNull() ?: continue

                    if (updated.state == "JOB_STATE_SUCCEEDED") {
                        progressed = true
                        val imported = runCatching {
                            repo.apiClient.importAsyncBatchJobResults(
                                apiKey = apiKey,
                                existingJob = updated,
                                alphaCleanupThreshold = state.config.alphaCleanupThreshold,
                            )
                        }.getOrNull()

                        if (imported != null) {
                            val chainedTarget = updated.chainedTargetSize
                            if (chainedTarget != null && imported.records.isNotEmpty()) {
                                // Stage 1 (e.g. 2K Batch) completed -> auto-chain Stage 2 (8K Batch, 50% OFF!)
                                val tempStage1Files = mutableListOf<File>()
                                val stage2Refs = imported.records.flatMapIndexed { recIdx, rec ->
                                    rec.outputs.mapIndexed { outIdx, out ->
                                        val f = File(out.filePath)
                                        tempStage1Files.add(f)
                                        ReferenceAsset(
                                            id = "chain_${recIdx}_$outIdx",
                                            name = f.name,
                                            mimeType = out.mimeType,
                                            filePath = f.absolutePath,
                                            width = out.width,
                                            height = out.height,
                                            sizeBytes = f.length(),
                                        )
                                    }
                                }
                                val stage2Items = stage2Refs.mapIndexed { idx, ref ->
                                    BatchQueueItem(
                                        id = "s2_$idx",
                                        index = idx,
                                        title = "${updated.displayName} ${chainedTarget.wireValue}",
                                        prompt = "",
                                        referenceIds = listOf(ref.id),
                                        useGlobalReferences = false,
                                        overrides = BatchItemOverride(
                                            taskMode = TaskMode.UPSCALE,
                                            imageSize = chainedTarget,
                                        ),
                                    )
                                }
                                val stage2Result = runCatching {
                                    repo.apiClient.submitAsyncBatchJob(
                                        apiKey = apiKey,
                                        displayName = updated.displayName.replace("(1/2)", "(2/2)"),
                                        config = state.config.copy(
                                            model = updated.model.ifBlank { state.config.model },
                                            taskMode = TaskMode.UPSCALE,
                                            imageSize = chainedTarget,
                                        ),
                                        items = stage2Items,
                                        allReferences = stage2Refs,
                                        chainedTargetSize = null,
                                        stageLabel = "${updated.imageSize.wireValue}→${chainedTarget.wireValue} (2/2)",
                                    )
                                }
                                // Delete temporary Stage 1 2K files cleanly once uploaded to Stage 2 Batch
                                tempStage1Files.forEach { runCatching { it.delete() } }

                                stage2Result.onSuccess { stage2Job ->
                                    repo.updateStateAndPersist { cur ->
                                        cur.copy(
                                            asyncJobs = listOf(stage2Job) + cur.asyncJobs.map {
                                                if (it.name == updated.name) {
                                                    updated.copy(
                                                        importedToGallery = true,
                                                        stageLabel = "2/2へ自動連結済",
                                                    )
                                                } else {
                                                    it
                                                }
                                            },
                                        )
                                    }
                                    updateNotification("${chainedTarget.wireValue} Batch (2/2) 自動送信完了")
                                }.onFailure { err ->
                                    repo.updateStateAndPersist { cur ->
                                        cur.copy(
                                            asyncJobs = cur.asyncJobs.map {
                                                if (it.name == updated.name) {
                                                    updated.copy(errorMessage = "2段階目送信失敗: ${err.message}")
                                                } else {
                                                    it
                                                }
                                            },
                                        )
                                    }
                                }
                            } else {
                                // Final Batch succeeded: auto-save to Pictures/NB3 & add to Gallery!
                                val savedRecords = if (state.config.autoSaveToGallery) {
                                    imported.records.map { rec ->
                                        val savedOuts = rec.outputs.mapIndexed { outIdx, out ->
                                            val uri = HighResImageEngine.saveFileToGallery(
                                                context = applicationContext,
                                                sourceFile = File(out.filePath),
                                                mimeType = out.mimeType,
                                                displayName = "${rec.title}_${rec.imageSize.wireValue}_${outIdx + 1}",
                                            )
                                            out.copy(savedMediaStoreUri = uri?.toString())
                                        }
                                        rec.copy(outputs = savedOuts)
                                    }
                                } else {
                                    imported.records
                                }

                                totalImported += savedRecords.size
                                val firstError = imported.errors.firstOrNull()
                                repo.updateStateAndPersist { cur ->
                                    cur.copy(
                                        gallery = savedRecords + cur.gallery,
                                        asyncJobs = cur.asyncJobs.map {
                                            if (it.name == updated.name) {
                                                updated.copy(
                                                    importedToGallery = savedRecords.isNotEmpty(),
                                                    errorMessage = firstError ?: updated.errorMessage,
                                                )
                                            } else {
                                                it
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    } else if (updated.state != job.state || updated.errorMessage != job.errorMessage) {
                        progressed = true
                        repo.updateStateAndPersist { cur ->
                            cur.copy(
                                asyncJobs = cur.asyncJobs.map { if (it.name == updated.name) updated else it },
                            )
                        }
                    }
                }

                val stillActive = repo.state.value.asyncJobs.any { isPendingOrRunning(it.state) }
                if (!stillActive) break

                // Adaptive battery-friendly backoff: snappy right after submit/transition, calm while server queues
                pollDelayMs = if (progressed) 10_000L else (pollDelayMs * 3L / 2L).coerceAtMost(30_000L)
                delay(pollDelayMs)
            }

            if (totalImported > 0) {
                postCompletionNotification(totalImported)
            }
            return Result.success()
        } catch (_: CancellationException) {
            return Result.success()
        } finally {
            repo.setBatchRunning(false)
        }
    }

    private fun isPendingOrRunning(state: String): Boolean =
        state == "JOB_STATE_PENDING" || state == "JOB_STATE_RUNNING" || state == "JOB_STATE_UNSPECIFIED"

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "NB3 公式 Batch 自動取得",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Nano Banana 3 公式 Async Batch（半額）の自動監視・自動保存"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            applicationContext,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelPending = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)

        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("NB3 Batch")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, "監視停止", cancelPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(text: String) {
        runCatching { notificationManager.notify(NOTIFICATION_ID, buildNotification(text)) }
    }

    private fun postCompletionNotification(importedCount: Int) {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            applicationContext,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val doneNotif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("NB3 Batch 完了")
            .setContentText("${importedCount}枚を自動取得・保存しました")
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        runCatching { notificationManager.notify(DONE_NOTIFICATION_ID, doneNotif) }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "nb3_live_batch_execution"
        private const val CHANNEL_ID = "nb3_batch_channel"
        private const val NOTIFICATION_ID = 3701
        private const val DONE_NOTIFICATION_ID = 3702
    }
}
