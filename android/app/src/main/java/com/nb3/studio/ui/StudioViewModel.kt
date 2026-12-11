package com.nb3.studio.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.nb3.studio.NB3Application
import com.nb3.studio.engine.RequestBuilder
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.AsyncBatchJobRecord
import com.nb3.studio.model.BatchItemStatus
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.GeneratedMediaOutput
import com.nb3.studio.model.MaskData
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.ReferenceRole
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.StudioPersistedState
import com.nb3.studio.model.TaskMode
import com.nb3.studio.worker.BatchExecutionWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class StudioTab(val label: String) {
    BATCH("Batch"),
    GALLERY("出力"),
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = NB3Application.from(application).repository
    private val workManager = WorkManager.getInstance(application)

    val persistedState: StateFlow<StudioPersistedState> = repo.state
    val isMonitorActive: StateFlow<Boolean> = repo.isBatchRunning

    private val _activeTab = MutableStateFlow(StudioTab.BATCH)
    val activeTab: StateFlow<StudioTab> = _activeTab.asStateFlow()

    private val _isFullscreen = MutableStateFlow(false)
    val isFullscreen: StateFlow<Boolean> = _isFullscreen.asStateFlow()

    private val _showSettingsSheet = MutableStateFlow(false)
    val showSettingsSheet: StateFlow<Boolean> = _showSettingsSheet.asStateFlow()

    private val _showApiDialog = MutableStateFlow(false)
    val showApiDialog: StateFlow<Boolean> = _showApiDialog.asStateFlow()

    private val _inspectingRecordId = MutableStateFlow<String?>(null)
    val inspectingRecordId: StateFlow<String?> = _inspectingRecordId.asStateFlow()

    private val _maskEditingAsset = MutableStateFlow<ReferenceAsset?>(null)
    val maskEditingAsset: StateFlow<ReferenceAsset?> = _maskEditingAsset.asStateFlow()

    private val _apiKeyConfigured = MutableStateFlow(repo.secureKeyStore.hasApiKey())
    val apiKeyConfigured: StateFlow<Boolean> = _apiKeyConfigured.asStateFlow()

    private val _apiVerifyMessage = MutableStateFlow<String?>(null)
    val apiVerifyMessage: StateFlow<String?> = _apiVerifyMessage.asStateFlow()

    private val _isVerifyingKey = MutableStateFlow(false)
    val isVerifyingKey: StateFlow<Boolean> = _isVerifyingKey.asStateFlow()

    private val _isSubmittingBatch = MutableStateFlow(false)
    val isSubmittingBatch: StateFlow<Boolean> = _isSubmittingBatch.asStateFlow()

    private val _isRefreshingJobs = MutableStateFlow(false)
    val isRefreshingJobs: StateFlow<Boolean> = _isRefreshingJobs.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    init {
        // Resume lightweight cloud monitor automatically if any cloud Batch job is still pending/running
        val hasActiveCloudJobs = persistedState.value.asyncJobs.any { isJobActive(it.state) }
        if (hasActiveCloudJobs && repo.secureKeyStore.hasApiKey()) {
            ensureBatchMonitorRunning()
        }
    }

    fun setTab(tab: StudioTab) {
        _activeTab.value = tab
    }

    fun toggleFullscreen() {
        _isFullscreen.value = !_isFullscreen.value
    }

    fun setFullscreen(enabled: Boolean) {
        _isFullscreen.value = enabled
    }

    fun setShowSettings(show: Boolean) {
        _showSettingsSheet.value = show
    }

    fun setShowApiDialog(show: Boolean) {
        _showApiDialog.value = show
        if (!show) _apiVerifyMessage.value = null
    }

    fun openInspector(recordId: String?) {
        _inspectingRecordId.value = recordId
    }

    fun openMaskEditor(asset: ReferenceAsset?) {
        _maskEditingAsset.value = asset
    }

    fun toggleTheme() {
        repo.updateState { it.copy(darkTheme = !it.darkTheme) }
    }

    fun updatePromptDraft(text: String) {
        repo.updateStateDebounced { it.copy(promptDraft = text) }
    }

    fun updateConfig(transform: (StudioConfig) -> StudioConfig) {
        repo.updateState { it.copy(config = transform(it.config)) }
    }

    fun importReferencesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val currentCount = persistedState.value.references.size
            val room = (14 - currentCount).coerceAtLeast(0)
            if (room == 0) {
                showToast("参考画像は最大14枚です")
                return@launch
            }
            val imported = repo.importReferenceUris(uris.take(room))
            if (imported.isNotEmpty()) {
                repo.updateState { st ->
                    st.copy(references = (st.references + imported).take(14))
                }
                showToast("参考画像 +${imported.size}")
            }
        }
    }

    fun removeReference(id: String) {
        repo.updateState { st ->
            val removed = st.references.firstOrNull { it.id == id }
            removed?.let { runCatching { File(it.filePath).delete() } }
            val nextMask = st.activeMask?.takeUnless { it.baseAssetId == id }
            st.copy(
                references = st.references.filterNot { it.id == id },
                activeMask = nextMask,
            )
        }
    }

    fun cycleReferenceRole(id: String) {
        val roles = listOf(ReferenceRole.REFERENCE, ReferenceRole.CHARACTER, ReferenceRole.OBJECT, ReferenceRole.STYLE)
        repo.updateState { st ->
            st.copy(
                references = st.references.map { ref ->
                    if (ref.id == id) {
                        val idx = roles.indexOf(ref.role)
                        ref.copy(role = roles[(idx + 1) % roles.size])
                    } else {
                        ref
                    }
                },
            )
        }
    }

    fun saveHardMask(baseAsset: ReferenceAsset, maskBitmap: Bitmap) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.masksDir.mkdirs()
            val file = File(repo.masksDir, "mask_${UUID.randomUUID().toString().take(12)}.png")
            FileOutputStream(file).use { out ->
                maskBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val maskData = MaskData(
                baseAssetId = baseAsset.id,
                maskFilePath = file.absolutePath,
                width = maskBitmap.width,
                height = maskBitmap.height,
            )
            repo.updateStateAndPersist { st ->
                st.copy(
                    activeMask = maskData,
                    config = st.config.copy(taskMode = TaskMode.HARD_MASK),
                )
            }
            _maskEditingAsset.value = null
            showToast("マスク保存完了")
        }
    }

    /**
     * Adds multi-line / `{A, B}` matrix draft prompts into the Batch staging queue.
     */
    fun enqueueDraftToBatch(clearDraft: Boolean = true): Int {
        val st = persistedState.value
        val items = buildItemsFromDraft(st)
        if (items.isEmpty()) return 0

        repo.updateState { cur ->
            cur.copy(
                queue = cur.queue + items,
                promptDraft = if (clearDraft) "" else cur.promptDraft,
            )
        }
        showToast(if (items.size > 1) "${items.size}件をバッチキューに追加" else "バッチキューに追加")
        return items.size
    }

    private fun buildItemsFromDraft(st: StudioPersistedState): List<BatchQueueItem> {
        val mode = st.config.taskMode
        val draft = st.promptDraft.trim()

        if (mode == TaskMode.UPSCALE && st.references.isEmpty()) {
            showToast("拡大には参考画像が必要です")
            return emptyList()
        }
        if (mode == TaskMode.HARD_MASK && st.activeMask == null) {
            showToast("マスクを描画してください")
            return emptyList()
        }
        if (mode == TaskMode.DENSE_PERCEPTION && st.references.isEmpty()) {
            showToast("視覚認識には参考画像が必要です")
            return emptyList()
        }
        if (draft.isEmpty() && mode != TaskMode.UPSCALE && mode != TaskMode.DENSE_PERCEPTION) {
            showToast("プロンプトを入力してください")
            return emptyList()
        }

        val prompts = if (draft.isNotEmpty()) {
            RequestBuilder.expandBatchDraftPrompts(draft, maxCombinations = 200)
        } else {
            listOf("")
        }

        val startIdx = st.queue.size
        return prompts.mapIndexed { offset, p ->
            val num = startIdx + offset + 1
            val title = when {
                mode == TaskMode.UPSCALE -> "拡大 %02d".format(num)
                p.isBlank() -> "${mode.shortLabel} %02d".format(num)
                else -> p.take(26)
            }
            BatchQueueItem(
                id = "job_${UUID.randomUUID().toString().take(10)}",
                index = startIdx + offset,
                title = title,
                prompt = p,
                useGlobalReferences = true,
                mask = if (mode == TaskMode.HARD_MASK) st.activeMask else null,
                status = BatchItemStatus.QUEUED,
            )
        }
    }

    fun removeQueueItem(id: String) {
        repo.updateState { st -> st.copy(queue = st.queue.filterNot { it.id == id }) }
    }

    fun clearStagingQueue() {
        repo.updateState { it.copy(queue = emptyList()) }
    }

    /**
     * Submits staged queue items (plus any unsent draft lines) strictly via the Official Gemini Async Batch API
     * (`models/{model}:batchGenerateContent`, 50% OFF) and starts background auto-monitoring.
     */
    fun submitOfficialBatch(displayName: String = "") {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) {
            _showApiDialog.value = true
            showToast("APIキーを設定してください")
            return
        }
        if (_isSubmittingBatch.value) return

        val st = persistedState.value
        val draftItems = if (st.promptDraft.isNotBlank() || st.queue.isEmpty()) {
            buildItemsFromDraft(st)
        } else {
            emptyList()
        }
        val allItems = st.queue + draftItems
        if (allItems.isEmpty()) return

        // Validate all items before calling the Batch API
        for ((idx, item) in allItems.withIndex()) {
            val err = RequestBuilder.validateBatchItem(st.config, item, st.references, idx)
                .firstOrNull { it.isError }
            if (err != null) {
                showToast(err.message)
                return
            }
        }

        viewModelScope.launch {
            _isSubmittingBatch.value = true
            runCatching {
                repo.apiClient.submitAsyncBatchJob(
                    apiKey = apiKey,
                    displayName = displayName,
                    config = st.config,
                    items = allItems,
                    allReferences = st.references,
                )
            }.onSuccess { job ->
                repo.updateStateAndPersist { cur ->
                    cur.copy(
                        queue = emptyList(),
                        promptDraft = "",
                        asyncJobs = listOf(job) + cur.asyncJobs.filterNot { it.name == job.name },
                    )
                }
                ensureBatchMonitorRunning()
                val stageInfo = job.stageLabel?.let { " ($it)" } ?: ""
                showToast("Batch送信完了 · ${allItems.size}件$stageInfo")
            }.onFailure { err ->
                showToast(err.message ?: "Batch送信エラー")
            }
            _isSubmittingBatch.value = false
        }
    }

    private fun ensureBatchMonitorRunning() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<BatchExecutionWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(
            BatchExecutionWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun refreshAsyncBatches() {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) {
            _showApiDialog.value = true
            return
        }
        if (_isRefreshingJobs.value) return

        viewModelScope.launch {
            _isRefreshingJobs.value = true
            runCatching { repo.apiClient.listAsyncBatchJobs(apiKey) }
                .onSuccess { remoteList ->
                    val existingByName = persistedState.value.asyncJobs.associateBy { it.name }
                    val merged = remoteList.map { remote ->
                        val local = existingByName[remote.name]
                        if (local != null) {
                            remote.copy(
                                importedToGallery = local.importedToGallery,
                                taskMode = local.taskMode,
                                imageSize = local.imageSize,
                                aspectRatio = local.aspectRatio,
                                background = local.background,
                                baseReferenceFilePath = local.baseReferenceFilePath,
                                chainedTargetSize = local.chainedTargetSize,
                                stageLabel = local.stageLabel,
                                errorMessage = remote.errorMessage ?: local.errorMessage,
                            )
                        } else {
                            remote
                        }
                    }
                    repo.updateStateAndPersist { it.copy(asyncJobs = merged) }
                    if (merged.any { isJobActive(it.state) }) {
                        ensureBatchMonitorRunning()
                    }
                    showToast("${merged.size}件同期")
                }
                .onFailure { err -> showToast(err.message ?: "同期エラー") }
            _isRefreshingJobs.value = false
        }
    }

    fun importAsyncBatchResults(job: AsyncBatchJobRecord) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _isRefreshingJobs.value = true
            val cfg = persistedState.value.config
            runCatching {
                repo.apiClient.importAsyncBatchJobResults(
                    apiKey = apiKey,
                    existingJob = job,
                    alphaCleanupThreshold = cfg.alphaCleanupThreshold,
                )
            }.onSuccess { result ->
                val savedRecords = if (cfg.autoSaveToGallery) {
                    result.records.map { rec ->
                        val savedOuts = rec.outputs.mapIndexed { outIdx, out ->
                            val uri = HighResImageEngine.saveFileToGallery(
                                context = repo.appContext,
                                sourceFile = File(out.filePath),
                                mimeType = out.mimeType,
                                displayName = "${rec.title}_${rec.imageSize.wireValue}_${outIdx + 1}",
                            )
                            out.copy(savedMediaStoreUri = uri?.toString())
                        }
                        rec.copy(outputs = savedOuts)
                    }
                } else {
                    result.records
                }

                val firstErr = result.errors.firstOrNull()
                repo.updateStateAndPersist { cur ->
                    cur.copy(
                        gallery = savedRecords + cur.gallery,
                        asyncJobs = cur.asyncJobs.map {
                            if (it.name == job.name) {
                                result.job.copy(
                                    importedToGallery = savedRecords.isNotEmpty(),
                                    errorMessage = firstErr ?: result.job.errorMessage,
                                )
                            } else {
                                it
                            }
                        },
                    )
                }
                when {
                    savedRecords.isNotEmpty() -> {
                        showToast("${savedRecords.size}枚を出力へ取込")
                        _activeTab.value = StudioTab.GALLERY
                    }
                    firstErr != null -> showToast(firstErr)
                    else -> showToast("画像が含まれていませんでした")
                }
            }.onFailure { err -> showToast(err.message ?: "取込エラー") }
            _isRefreshingJobs.value = false
        }
    }

    fun cancelAsyncBatch(jobName: String) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _isRefreshingJobs.value = true
            runCatching { repo.apiClient.cancelAsyncBatchJob(apiKey, jobName) }
                .onSuccess {
                    showToast("キャンセル要求済み")
                    refreshAsyncBatches()
                }
                .onFailure { err -> showToast(err.message ?: "キャンセル失敗") }
            _isRefreshingJobs.value = false
        }
    }

    fun deleteAsyncBatch(jobName: String) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _isRefreshingJobs.value = true
            runCatching { repo.apiClient.deleteAsyncBatchJob(apiKey, jobName) }
                .onSuccess {
                    repo.updateState { cur -> cur.copy(asyncJobs = cur.asyncJobs.filterNot { it.name == jobName }) }
                    showToast("ジョブ削除")
                }
                .onFailure { err -> showToast(err.message ?: "削除失敗") }
            _isRefreshingJobs.value = false
        }
    }

    fun reuseOutputAsReference(output: GeneratedMediaOutput, title: String) {
        viewModelScope.launch {
            if (persistedState.value.references.size >= 14) {
                showToast("参考画像は最大14枚です")
                return@launch
            }
            val asset = repo.importFileAsReference(File(output.filePath), output.mimeType, title)
            if (asset != null) {
                repo.updateState { st -> st.copy(references = (st.references + asset).take(14)) }
                _inspectingRecordId.value = null
                _activeTab.value = StudioTab.BATCH
                showToast("参考画像に追加しました")
            }
        }
    }

    fun saveOutputToGallery(output: GeneratedMediaOutput, title: String) {
        viewModelScope.launch {
            val uri = HighResImageEngine.saveFileToGallery(
                context = repo.appContext,
                sourceFile = File(output.filePath),
                mimeType = output.mimeType,
                displayName = title,
            )
            showToast(if (uri != null) "Pictures/NB3 に保存しました" else "保存に失敗しました")
        }
    }

    fun deleteGalleryRecord(recordId: String) {
        repo.updateState { st ->
            val target = st.gallery.firstOrNull { it.id == recordId }
            target?.outputs?.forEach { out -> runCatching { File(out.filePath).delete() } }
            st.copy(gallery = st.gallery.filterNot { it.id == recordId })
        }
        if (_inspectingRecordId.value == recordId) {
            _inspectingRecordId.value = null
        }
    }

    // ─── Secure Keystore API Key ───

    fun loadApiKeyForEditing(): String = repo.secureKeyStore.loadApiKey()

    fun saveApiKey(rawKey: String) {
        repo.secureKeyStore.saveApiKey(rawKey)
        _apiKeyConfigured.value = repo.secureKeyStore.hasApiKey()
        _apiVerifyMessage.value = if (_apiKeyConfigured.value) "Hardware Keystore に暗号化保存" else "削除しました"
    }

    fun verifyApiKey(rawKey: String) {
        viewModelScope.launch {
            _isVerifyingKey.value = true
            val keyToCheck = rawKey.trim().ifEmpty { repo.secureKeyStore.loadApiKey() }
            if (rawKey.isNotBlank()) {
                repo.secureKeyStore.saveApiKey(rawKey)
                _apiKeyConfigured.value = true
            }
            val result = repo.apiClient.verifyApiKey(keyToCheck)
            _apiVerifyMessage.value = result.message
            _isVerifyingKey.value = false
        }
    }

    fun clearApiKey() {
        repo.secureKeyStore.clearApiKey()
        _apiKeyConfigured.value = false
        _apiVerifyMessage.value = "APIキーを削除しました"
    }

    fun showToast(message: String) {
        viewModelScope.launch {
            _toastMessage.value = message
            delay(2600)
            if (_toastMessage.value == message) {
                _toastMessage.value = null
            }
        }
    }

    companion object {
        fun isJobActive(state: String): Boolean =
            state == "JOB_STATE_PENDING" || state == "JOB_STATE_RUNNING" || state == "JOB_STATE_UNSPECIFIED"
    }
}
