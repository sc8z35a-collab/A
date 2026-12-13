package com.nb3.studio.engine

import com.nb3.studio.model.AsyncBatchJobRecord
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.GalleryRecord
import com.nb3.studio.model.GeneratedMediaOutput
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.StudioPersistedState
import com.nb3.studio.model.TaskMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** One owner for automatic and manual imports, including the second upscale submission. */
class BatchMonitor(
    private val api: GeminiApiClient,
    private val state: () -> StudioPersistedState,
    private val persist: suspend ((StudioPersistedState) -> StudioPersistedState) -> StudioPersistedState,
    private val canSubmitNextStage: () -> Boolean = { true },
    private val save: suspend (GeneratedMediaOutput, String) -> String?,
) {
    private val mutex = Mutex()

    suspend fun refresh(apiKey: String) = mutex.withLock {
        val jobs = api.listAsyncBatchJobs(apiKey)
        persist { it.copy(asyncJobs = mergeBatchList(it.asyncJobs, jobs)) }
    }

    suspend fun check(apiKey: String, name: String, manual: Boolean = false): Int = mutex.withLock {
        val current = state().asyncJobs.find { it.name == name } ?: return 0
        if (current.importedToGallery || (!manual && !current.needsCheck)) return 0
        var job = current.copy(manualRetry = false, errorMessage = null)
        val result = try {
            val snapshot = api.getBatchSnapshot(apiKey, job)
            job = snapshot.job
            if (!job.succeeded) {
                if (job != current) store(job)
                return 0
            }
            api.importAsyncBatchJobResults(apiKey, snapshot, state().config.alphaCleanupThreshold)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is MissingBatchOutputException) {
                val checks = job.missingOutputChecks + 1
                store(job.copy(errorMessage = e.message, missingOutputChecks = checks, manualRetry = checks >= 3))
                return 0
            }
            val retry = e is IOException || (e is GeminiRequestException &&
                (e.retryable || e.statusCode == 408 || e.statusCode == 429 || (e.statusCode ?: 0) >= 500))
            val message = when (e) {
                is GeminiRequestException -> e.message
                is IOException -> "通信・保存エラー"
                else -> "結果を読み取れません"
            }
            store(job.copy(errorMessage = message, manualRetry = !retry))
            return 0
        }
        if (state().asyncJobs.none { it.name == name }) return 0
        val issue = result.errors.firstOrNull()
        if (result.records.isEmpty()) {
            store(job.copy(errorMessage = issue ?: "画像なし", manualRetry = true))
            return 0
        }

        // Once there are usable images, commit them even if the caller leaves the screen.
        withContext(NonCancellable) {
            val target = job.chainedTargetSize
            var warning = issue
            if (target != null) {
                // Do not replay a paid second POST after process death or an ambiguous response.
                val intermediate = job.copy(
                    chainedTargetSize = null, manualRetry = true,
                    errorMessage = "拡大の送信状況を同期してください",
                )
                store(intermediate)
                val next = try {
                    check(canSubmitNextStage()) { "履歴を保存できません" }
                    submitUpscale(apiKey, job, result.records)
                } catch (e: Exception) {
                    warning = "拡大失敗。中間画像を保存しました。 ${e.message.orEmpty()}"
                    null
                }
                if (next != null) {
                    store(intermediate.copy(
                        importedToGallery = true, manualRetry = false, stageLabel = "1/2", errorMessage = issue,
                    ), next = next)
                    result.records.flatMap { it.outputs }.forEach { File(it.filePath).delete() }
                    return@withContext 0
                }
            }
            val records = if (!state().config.autoSaveToGallery) result.records else result.records.map { record ->
                record.copy(outputs = record.outputs.mapIndexed { index, output ->
                    val uri = try {
                        save(output, "${record.title}_${record.imageSize.wireValue}_${index + 1}")
                    } catch (_: Exception) {
                        null
                    }
                    if (uri == null && warning == null) warning = "端末への保存に失敗。アプリ内に保存済み"
                    output.copy(savedMediaStoreUri = uri)
                })
            }
            store(job.copy(
                importedToGallery = true, importedCount = records.size,
                errorMessage = warning, chainedTargetSize = null,
            ), records)
            records.sumOf { it.outputs.size }
        }
    }

    private suspend fun store(
        job: AsyncBatchJobRecord,
        records: List<GalleryRecord> = emptyList(),
        next: AsyncBatchJobRecord? = null,
    ) {
        persist { current ->
            val jobs = current.asyncJobs.map { if (it.name == job.name) job else it }
            current.copy(gallery = records + current.gallery, asyncJobs = listOfNotNull(next) + jobs)
        }
    }

    private suspend fun submitUpscale(
        apiKey: String,
        job: AsyncBatchJobRecord,
        records: List<GalleryRecord>,
    ): AsyncBatchJobRecord {
        val target = requireNotNull(job.chainedTargetSize)
        val refs = records.flatMap { it.outputs }.map { out ->
            val file = File(out.filePath)
            ReferenceAsset(out.id, file.name, out.mimeType, out.filePath, out.width, out.height, file.length())
        }
        val items = refs.mapIndexed { i, ref ->
            BatchQueueItem(
                id = "s2_$i", index = i, title = job.displayName, prompt = "",
                referenceIds = listOf(ref.id), useGlobalReferences = false,
            )
        }
        val config = state().config
        return api.submitAsyncBatchJob(
            apiKey = apiKey, displayName = job.displayName.replace("(1/2)", "(2/2)"),
            config = config.copy(model = job.model.ifBlank { config.model }, taskMode = TaskMode.UPSCALE, imageSize = target),
            items = items, allReferences = refs, stageLabel = "2/2",
        )
    }
}
