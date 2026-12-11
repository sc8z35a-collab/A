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
import com.nb3.studio.engine.PromptMatrix
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.BatchItemOverride
import com.nb3.studio.model.BatchItemStatus
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.GalleryRecord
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
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class StudioTab(val label: String) {
    CREATE("作成"),
    ASYNC_BATCH("Batch"),
    GALLERY("出力"),
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = NB3Application.from(application).repository
    private val workManager = WorkManager.getInstance(application)

    val persistedState: StateFlow<StudioPersistedState> = repo.state
    val isBatchRunning: StateFlow<Boolean> = repo.isBatchRunning

    private val _activeTab = MutableStateFlow(StudioTab.CREATE)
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

    private val _isAsyncBusy = MutableStateFlow(false)
    val isAsyncBusy: StateFlow<Boolean> = _isAsyncBusy.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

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
                        val next = roles[(idx + 1) % roles.size]
                        ref.copy(role = next)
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
     * Enqueues the current draft (expanding `{A, B}` prompt matrix if present, or creating an upscale/perception job).
     */
    fun enqueueDraft(clearDraft: Boolean = true): Int {
        val st = persistedState.value
        val mode = st.config.taskMode
        val draft = st.promptDraft.trim()

        if (mode == TaskMode.UPSCALE && st.references.isEmpty()) {
            showToast("拡大には参考画像が必要です")
            return 0
        }
        if (mode == TaskMode.HARD_MASK && st.activeMask == null) {
            showToast("マスクを描画してください")
            return 0
        }
        if (draft.isEmpty() && mode != TaskMode.UPSCALE && mode != TaskMode.DENSE_PERCEPTION) {
            showToast("プロンプトを入力してください")
            return 0
        }

        val prompts = if (draft.isNotEmpty()) {
            PromptMatrix.expand(draft, maxCombinations = 200).prompts
        } else {
            listOf("")
        }

        val startIdx = st.queue.size
        val newItems = prompts.mapIndexed { offset, p ->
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

        repo.updateState { cur ->
            cur.copy(
                queue = cur.queue + newItems,
                promptDraft = if (clearDraft) "" else cur.promptDraft,
            )
        }
        if (newItems.size > 1) {
            showToast("${newItems.size}件を展開追加")
        }
        return newItems.size
    }

    fun executeBatch() {
        if (!repo.secureKeyStore.hasApiKey()) {
            _showApiDialog.value = true
            showToast("APIキーを設定してください")
            return
        }
        val st = persistedState.value
        val hasRunnable = st.queue.any {
            it.status == BatchItemStatus.QUEUED || it.status == BatchItemStatus.FAILED
        }
        if (!hasRunnable) {
            val added = enqueueDraft(clearDraft = true)
            if (added == 0) return
        }
        enqueueWorkerNow()
    }

    private fun enqueueWorkerNow() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<BatchExecutionWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(
            BatchExecutionWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
        showToast("バックグラウンド生成開始")
    }

    fun stopBatch() {
        workManager.cancelUniqueWork(BatchExecutionWorker.UNIQUE_WORK_NAME)
        repo.setBatchRunning(false)
        showToast("バッチ停止")
    }

    fun removeQueueItem(id: String) {
        repo.updateState { st -> st.copy(queue = st.queue.filterNot { it.id == id }) }
    }

    fun retryQueueItem(id: String) {
        repo.updateState { st ->
            st.copy(
                queue = st.queue.map { q ->
                    if (q.id == id) q.copy(status = BatchItemStatus.QUEUED, error = null) else q
                },
            )
        }
        if (!isBatchRunning.value && repo.secureKeyStore.hasApiKey()) {
            enqueueWorkerNow()
        }
    }

    fun clearCompletedQueue() {
        repo.updateState { st ->
            st.copy(
                queue = st.queue.filterNot {
                    it.status == BatchItemStatus.COMPLETED || it.status == BatchItemStatus.CANCELLED
                },
            )
        }
    }

    fun clearAllQueue() {
        if (isBatchRunning.value) stopBatch()
        repo.updateState { it.copy(queue = emptyList()) }
    }

    fun queueFollowUpEdit(record: GalleryRecord, followUpPrompt: String) {
        val text = followUpPrompt.trim()
        if (text.isEmpty()) return
        val item = BatchQueueItem(
            id = "job_${UUID.randomUUID().toString().take(10)}",
            index = persistedState.value.queue.size,
            title = "編集 · ${text.take(20)}",
            prompt = text,
            useGlobalReferences = false,
            overrides = BatchItemOverride(previousInteractionId = record.interactionId),
            status = BatchItemStatus.QUEUED,
        )
        repo.updateState { st -> st.copy(queue = st.queue + item) }
        _inspectingRecordId.value = null
        _activeTab.value = StudioTab.CREATE
        if (repo.secureKeyStore.hasApiKey()) {
            enqueueWorkerNow()
        } else {
            showToast("キューに追加しました")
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
                _activeTab.value = StudioTab.CREATE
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
            if (uri != null) {
                showToast("Pictures/NB3 に保存しました")
            } else {
                showToast("保存に失敗しました")
            }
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

    // ─── Official Async Batch API ───

    fun submitAsyncBatch(displayName: String) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) {
            _showApiDialog.value = true
            return
        }
        val st = persistedState.value
        val items = st.queue.ifEmpty {
            val draft = st.promptDraft.trim()
            if (draft.isEmpty()) emptyList() else PromptMatrix.expand(draft).prompts.mapIndexed { i, p ->
                BatchQueueItem(
                    id = "async_$i",
                    index = i,
                    title = "Shot %02d".format(i + 1),
                    prompt = p,
                )
            }
        }
        if (items.isEmpty()) {
            showToast("送信するキューまたはプロンプトがありません")
            return
        }

        viewModelScope.launch {
            _isAsyncBusy.value = true
            runCatching {
                repo.apiClient.submitAsyncBatchJob(
                    apiKey = apiKey,
                    displayName = displayName,
                    config = st.config,
                    items = items,
                    allReferences = st.references,
                )
            }.onSuccess { job ->
                repo.updateState { cur ->
                    cur.copy(asyncJobs = listOf(job) + cur.asyncJobs.filterNot { it.name == job.name })
                }
                showToast("Async Batch 送信完了")
            }.onFailure { err ->
                showToast(err.message ?: "送信失敗")
            }
            _isAsyncBusy.value = false
        }
    }

    fun refreshAsyncBatches() {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) {
            _showApiDialog.value = true
            return
        }
        viewModelScope.launch {
            _isAsyncBusy.value = true
            runCatching { repo.apiClient.listAsyncBatchJobs(apiKey) }
                .onSuccess { list ->
                    repo.updateState { cur ->
                        val importedNames = cur.asyncJobs.filter { it.importedToGallery }.map { it.name }.toSet()
                        cur.copy(
                            asyncJobs = list.map { it.copy(importedToGallery = it.name in importedNames) },
                        )
                    }
                    showToast("${list.size}件同期")
                }
                .onFailure { err -> showToast(err.message ?: "同期エラー") }
            _isAsyncBusy.value = false
        }
    }

    fun importAsyncBatchResults(jobName: String) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _isAsyncBusy.value = true
            runCatching { repo.apiClient.importAsyncBatchJobResults(apiKey, jobName) }
                .onSuccess { (job, records) ->
                    repo.updateState { cur ->
                        cur.copy(
                            gallery = records + cur.gallery,
                            asyncJobs = cur.asyncJobs.map {
                                if (it.name == job.name) job.copy(importedToGallery = true) else it
                            },
                        )
                    }
                    showToast("${records.size}枚を出力へ取込")
                    if (records.isNotEmpty()) _activeTab.value = StudioTab.GALLERY
                }
                .onFailure { err -> showToast(err.message ?: "取込エラー") }
            _isAsyncBusy.value = false
        }
    }

    fun cancelAsyncBatch(jobName: String) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _isAsyncBusy.value = true
            runCatching { repo.apiClient.cancelAsyncBatchJob(apiKey, jobName) }
                .onSuccess {
                    showToast("キャンセル要求済み")
                    refreshAsyncBatches()
                }
                .onFailure { err -> showToast(err.message ?: "キャンセル失敗") }
            _isAsyncBusy.value = false
        }
    }

    fun deleteAsyncBatch(jobName: String) {
        val apiKey = repo.secureKeyStore.loadApiKey()
        if (apiKey.isBlank()) return
        viewModelScope.launch {
            _isAsyncBusy.value = true
            runCatching { repo.apiClient.deleteAsyncBatchJob(apiKey, jobName) }
                .onSuccess {
                    repo.updateState { cur -> cur.copy(asyncJobs = cur.asyncJobs.filterNot { it.name == jobName }) }
                    showToast("ジョブ削除")
                }
                .onFailure { err -> showToast(err.message ?: "削除失敗") }
            _isAsyncBusy.value = false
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
}
