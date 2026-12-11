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
import com.nb3.studio.engine.GeminiRequestException
import com.nb3.studio.engine.RequestBuilder
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.BatchItemStatus
import com.nb3.studio.model.GalleryRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * WorkManager Foreground Service (`dataSync`) for Nano Banana 3 8K parallel batch processing.
 * Survives Xiaomi HyperOS 4 screen-off / background app switching and saves completed 8K outputs
 * directly into UFS 4.1 + MediaStore (`Pictures/NB3`).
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
            buildNotification(completed = 0, total = 1, activeText = "NB3 バッチ準備中…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    override suspend fun doWork(): Result {
        val repo = NB3Application.from(applicationContext).repository
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) {
            repo.setBatchRunning(false)
            return Result.failure()
        }

        val initialState = repo.state.value
        val runnable = initialState.queue
            .mapIndexed { idx, item -> idx to item }
            .filter { (_, item) ->
                item.status == BatchItemStatus.QUEUED || item.status == BatchItemStatus.FAILED
            }

        if (runnable.isEmpty()) {
            repo.setBatchRunning(false)
            return Result.success()
        }

        val totalCount = runnable.size
        val finishedCount = AtomicInteger(0)
        val failedCount = AtomicInteger(0)

        ensureNotificationChannel()
        runCatching {
            setForeground(
                ForegroundInfo(
                    NOTIFICATION_ID,
                    buildNotification(0, totalCount, "0 / $totalCount 処理開始"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                ),
            )
        }

        repo.setBatchRunning(true)
        val config = initialState.config
        val references = initialState.references
        val semaphore = Semaphore(config.concurrency.coerceIn(1, 8))

        try {
            coroutineScope {
                runnable.map { (orderIndex, item) ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            if (isStopped) return@withPermit

                            val validation = RequestBuilder.validateBatchItem(config, item, references, orderIndex)
                            val blockingError = validation.firstOrNull { it.isError }
                            if (blockingError != null) {
                                failedCount.incrementAndGet()
                                repo.updateStateAndPersist { st ->
                                    st.copy(
                                        queue = st.queue.map { q ->
                                            if (q.id == item.id) {
                                                q.copy(status = BatchItemStatus.FAILED, error = blockingError.message)
                                            } else {
                                                q
                                            }
                                        },
                                    )
                                }
                                finishedCount.incrementAndGet()
                                updateProgressNotification(finishedCount.get(), totalCount, item.title)
                                return@withPermit
                            }

                            val maxAttempts = config.maxRetries.coerceIn(0, 5) + 1
                            var attempt = 0
                            while (attempt < maxAttempts && !isStopped) {
                                attempt++
                                repo.updateStateAndPersist { st ->
                                    st.copy(
                                        queue = st.queue.map { q ->
                                            if (q.id == item.id) {
                                                q.copy(
                                                    status = if (attempt == 1) BatchItemStatus.RUNNING else BatchItemStatus.RETRYING,
                                                    statusNote = if (attempt > 1) "再試行 ($attempt/$maxAttempts)…" else null,
                                                    attempts = attempt,
                                                    error = null,
                                                )
                                            } else {
                                                q
                                            }
                                        },
                                    )
                                }

                                try {
                                    val result = repo.apiClient.executeInteractionItem(
                                        apiKey = apiKey,
                                        config = config,
                                        item = item,
                                        allReferences = references,
                                        orderIndex = orderIndex,
                                        onStageUpdate = { stageLabel ->
                                            repo.updateState { st ->
                                                st.copy(
                                                    queue = st.queue.map { q ->
                                                        if (q.id == item.id) q.copy(statusNote = stageLabel) else q
                                                    },
                                                )
                                            }
                                            updateProgressNotification(
                                                finishedCount.get(),
                                                totalCount,
                                                "${item.title}: $stageLabel",
                                            )
                                        },
                                    )

                                    val eff = RequestBuilder.resolveEffectiveItemConfig(config, item, references, orderIndex)
                                    val savedOutputs = if (config.autoSaveToGallery) {
                                        result.outputs.mapIndexed { outIdx, out ->
                                            val savedUri = HighResImageEngine.saveFileToGallery(
                                                context = applicationContext,
                                                sourceFile = File(out.filePath),
                                                mimeType = out.mimeType,
                                                displayName = "${item.title}_${eff.imageSize.wireValue}_${outIdx + 1}",
                                            )
                                            out.copy(savedMediaStoreUri = savedUri?.toString())
                                        }
                                    } else {
                                        result.outputs
                                    }

                                    val finalResult = result.copy(outputs = savedOutputs)
                                    val baseRefPath = eff.resolvedReferences.firstOrNull()?.filePath
                                    val galleryRecord = GalleryRecord(
                                        id = "gal_${UUID.randomUUID().toString().take(12)}",
                                        title = item.title,
                                        prompt = item.prompt.ifBlank { eff.taskMode.label },
                                        model = eff.model,
                                        taskMode = eff.taskMode,
                                        imageSize = eff.imageSize,
                                        aspectRatio = eff.aspectRatio,
                                        background = eff.background,
                                        interactionId = finalResult.interactionId,
                                        outputs = savedOutputs,
                                        baseReferenceFilePath = baseRefPath,
                                        textOutput = finalResult.textOutput,
                                        thoughtSummary = finalResult.thoughtSummary,
                                        searchQueries = finalResult.searchQueries,
                                        citations = finalResult.citations,
                                        usage = finalResult.usage,
                                        durationMs = finalResult.durationMs,
                                        sourceEngine = "live-batch",
                                    )

                                    repo.updateStateAndPersist { st ->
                                        st.copy(
                                            queue = st.queue.map { q ->
                                                if (q.id == item.id) {
                                                    q.copy(
                                                        status = BatchItemStatus.COMPLETED,
                                                        statusNote = null,
                                                        error = null,
                                                        result = finalResult,
                                                    )
                                                } else {
                                                    q
                                                }
                                            },
                                            gallery = listOf(galleryRecord) + st.gallery,
                                        )
                                    }
                                    break
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (err: Throwable) {
                                    val retryable = (err as? GeminiRequestException)?.retryable == true
                                    if (retryable && attempt < maxAttempts && !isStopped) {
                                        delay((2_000L * attempt * attempt).coerceAtMost(20_000L))
                                        continue
                                    }
                                    failedCount.incrementAndGet()
                                    repo.updateStateAndPersist { st ->
                                        st.copy(
                                            queue = st.queue.map { q ->
                                                if (q.id == item.id) {
                                                    q.copy(
                                                        status = BatchItemStatus.FAILED,
                                                        statusNote = null,
                                                        error = err.message ?: "生成エラー",
                                                    )
                                                } else {
                                                    q
                                                }
                                            },
                                        )
                                    }
                                    break
                                }
                            }

                            val done = finishedCount.incrementAndGet()
                            updateProgressNotification(done, totalCount, "$done / $totalCount 完了")
                        }
                    }
                }.awaitAll()
            }

            postCompletionNotification(
                succeeded = totalCount - failedCount.get(),
                failed = failedCount.get(),
            )
            return Result.success()
        } catch (_: CancellationException) {
            repo.updateStateAndPersist { st ->
                st.copy(
                    queue = st.queue.map { q ->
                        if (q.status == BatchItemStatus.RUNNING || q.status == BatchItemStatus.RETRYING) {
                            q.copy(status = BatchItemStatus.CANCELLED, error = "キャンセル")
                        } else {
                            q
                        }
                    },
                )
            }
            return Result.success()
        } finally {
            repo.setBatchRunning(false)
        }
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "NB3 8K バッチ処理",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Nano Banana 3 バックグラウンド並列生成の進捗"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(completed: Int, total: Int, activeText: String): Notification {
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
            .setContentTitle("NB3 バッチ生成 ($completed/$total)")
            .setContentText(activeText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(1), completed.coerceIn(0, total.coerceAtLeast(1)), false)
            .setContentIntent(openPending)
            .addAction(0, "停止", cancelPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateProgressNotification(completed: Int, total: Int, text: String) {
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(completed, total, text))
        }
    }

    private fun postCompletionNotification(succeeded: Int, failed: Int) {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            applicationContext,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val summary = if (failed == 0) "${succeeded}件 完了" else "${succeeded}件 完了 · ${failed}件 エラー"
        val doneNotif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("NB3 バッチ完了")
            .setContentText(summary)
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
