package com.nb3.studio.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nb3.studio.NB3Application
import com.nb3.studio.engine.RequestBuilder
import com.nb3.studio.engine.needsCheck
import com.nb3.studio.engine.succeeded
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

    val persistedState: StateFlow<StudioPersistedState> = repo.state
    val saveFailed = repo.saveFailed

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
        ensureBatchMonitorRunning()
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
                        queue = cur.queue.filterNot { it in st.queue },
                        promptDraft = cur.promptDraft.takeUnless { it == st.promptDraft }.orEmpty(),
                        asyncJobs = listOf(job) + cur.asyncJobs.filterNot { it.name == job.name },
                    )
                }
                ensureBatchMonitorRunning()
            }.onFailure { err ->
                showToast(err.message ?: "Batch送信エラー")
            }
            _isSubmittingBatch.value = false
        }
    }

    private fun ensureBatchMonitorRunning() {
        if (repo.secureKeyStore.hasApiKey()) {
            BatchExecutionWorker.schedule(repo.appContext, persistedState.value.asyncJobs)
        }
    }

    fun refreshAsyncBatches() = runJobAction { key ->
        val synced = repo.batchMonitor.refresh(key)
        for (job in synced.asyncJobs) {
            if (job.needsCheck && job.succeeded) repo.batchMonitor.check(key, job.name)
        }
    }

    fun importAsyncBatchResults(job: AsyncBatchJobRecord) = runJobAction { key ->
        if (repo.batchMonitor.check(key, job.name, manual = true) > 0) {
            _activeTab.value = StudioTab.GALLERY
        }
    }

    fun cancelAsyncBatch(jobName: String) = runJobAction { key ->
        repo.apiClient.cancelAsyncBatchJob(key, jobName)
        repo.batchMonitor.check(key, jobName, manual = true)
    }

    fun deleteAsyncBatch(jobName: String) = runJobAction { key ->
        repo.apiClient.deleteAsyncBatchJob(key, jobName)
        repo.updateStateAndPersist { cur -> cur.copy(asyncJobs = cur.asyncJobs.filterNot { it.name == jobName }) }
    }

    private fun runJobAction(action: suspend (String) -> Unit) {
        val key = repo.secureKeyStore.loadApiKey()
        if (key.isBlank()) {
            _showApiDialog.value = true
            return
        }
        if (_isRefreshingJobs.value) return
        viewModelScope.launch {
            _isRefreshingJobs.value = true
            try {
                action(key)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.message ?: "同期エラー")
            } finally {
                _isRefreshingJobs.value = false
                ensureBatchMonitorRunning()
            }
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
        ensureBatchMonitorRunning()
        _apiVerifyMessage.value = if (_apiKeyConfigured.value) "保存済み" else "削除済み"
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
            if (result.ok) ensureBatchMonitorRunning()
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
}
