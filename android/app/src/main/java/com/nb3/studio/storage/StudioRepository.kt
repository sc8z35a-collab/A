package com.nb3.studio.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.nb3.studio.engine.BatchMonitor
import com.nb3.studio.engine.GeminiApiClient
import com.nb3.studio.engine.batchState
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.BatchItemStatus
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.StudioPersistedState
import com.nb3.studio.security.SecureKeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Repository shared by the UI and WorkManager.
 * All 8K outputs, reference photos, and masks live directly on disk so RAM stays minimal and state
 * survives app kill / HyperOS 4 memory pressure.
 */
class StudioRepository(context: Context) {
    val appContext: Context = context.applicationContext
    val secureKeyStore = SecureKeyStore(appContext)

    val mediaRootDir = File(appContext.filesDir, "nb3_media").apply { mkdirs() }
    val refsDir = File(mediaRootDir, "refs").apply { mkdirs() }
    val masksDir = File(mediaRootDir, "masks").apply { mkdirs() }
    val outputsDir = File(mediaRootDir, "outputs").apply { mkdirs() }
    private val stateDir = File(appContext.filesDir, "nb3_state").apply { mkdirs() }
    private val stateFile = File(stateDir, "studio_state.json")

    val apiClient = GeminiApiClient(outputsDir)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val writeMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var debouncedPersistJob: kotlinx.coroutines.Job? = null

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<StudioPersistedState> = _state.asStateFlow()

    private val _saveFailed = MutableStateFlow(false)
    val saveFailed = _saveFailed.asStateFlow()

    val batchMonitor = BatchMonitor(
        apiClient, { state.value }, ::updateStateAndPersist, canSubmitNextStage = { !saveFailed.value },
    ) { output, name ->
        HighResImageEngine.saveFileToGallery(appContext, File(output.filePath), output.mimeType, name)?.toString()
    }

    init {
        ioScope.launch { cleanupOrphanFiles() }
    }

    fun updateState(transform: (StudioPersistedState) -> StudioPersistedState) {
        _state.update(transform)
        debouncedPersistJob?.cancel()
        ioScope.launch { persistNow() }
    }

    fun updateStateDebounced(transform: (StudioPersistedState) -> StudioPersistedState) {
        _state.update(transform)
        debouncedPersistJob?.cancel()
        debouncedPersistJob = ioScope.launch {
            kotlinx.coroutines.delay(400L)
            persistNow()
        }
    }

    suspend fun updateStateAndPersist(transform: (StudioPersistedState) -> StudioPersistedState): StudioPersistedState {
        _state.update(transform)
        debouncedPersistJob?.cancel()
        persistNow()
        return _state.value
    }

    private fun loadInitialState(): StudioPersistedState {
        if (!stateFile.exists()) return StudioPersistedState()
        return runCatching {
            val loaded = json.decodeFromString<StudioPersistedState>(stateFile.readText(Charsets.UTF_8))
            // Normalize interrupted RUNNING/RETRYING items back to QUEUED on process restart
            val normalizedQueue = loaded.queue.map { item ->
                if (item.status == BatchItemStatus.RUNNING || item.status == BatchItemStatus.RETRYING) {
                    item.copy(status = BatchItemStatus.QUEUED, statusNote = null, error = null)
                } else {
                    item
                }
            }
            // Drop any orphaned reference entries whose files no longer exist
            val existingRefs = loaded.references.filter { File(it.filePath).exists() }
            val existingMask = loaded.activeMask?.takeIf { File(it.maskFilePath).exists() }
            loaded.copy(
                queue = normalizedQueue,
                asyncJobs = loaded.asyncJobs.map { it.copy(state = batchState(it.state)) },
                references = existingRefs,
                activeMask = existingMask,
            )
        }.getOrElse { StudioPersistedState() }
    }

    private fun cleanupOrphanFiles() {
        runCatching {
            val st = _state.value
            val livePaths = hashSetOf<String>()
            st.references.forEach { livePaths.add(it.filePath) }
            st.activeMask?.let { livePaths.add(it.maskFilePath) }
            st.queue.forEach { q ->
                q.mask?.let { livePaths.add(it.maskFilePath) }
                q.result?.outputs?.forEach { livePaths.add(it.filePath) }
            }
            st.gallery.forEach { g ->
                g.baseReferenceFilePath?.let { livePaths.add(it) }
                g.outputs.forEach { livePaths.add(it.filePath) }
            }
            // Clean up any stale temporary request files or unreferenced orphaned files (> 10 minutes old)
            val cutoffMs = System.currentTimeMillis() - 10 * 60_000L
            listOf(refsDir, masksDir, outputsDir).forEach { dir ->
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && f.absolutePath !in livePaths && f.lastModified() < cutoffMs) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    private suspend fun persistNow() = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            // Read the latest state inside the lock. A delayed draft write must never
            // overwrite a more recent submission, download or manual sync.
            _saveFailed.value = runCatching {
                val tmp = File(stateDir, "studio_state.json.tmp")
                tmp.writeText(json.encodeToString(_state.value), Charsets.UTF_8)
                check(tmp.renameTo(stateFile))
            }.onFailure {
                android.util.Log.e("StudioRepository", "State write failed", it)
            }.isFailure
        }
    }

    /**
     * Imports user-selected or shared images directly onto UFS 4.1 (`filesDir/nb3_media/refs/`)
     * without decoding full bitmaps into heap memory.
     */
    suspend fun importReferenceUris(uris: List<Uri>): List<ReferenceAsset> = withContext(Dispatchers.IO) {
        refsDir.mkdirs()
        val resolver = appContext.contentResolver
        val imported = mutableListOf<ReferenceAsset>()

        for (uri in uris) {
            runCatching {
                val mime = resolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/png"
                val ext = when {
                    mime.contains("jpeg", true) || mime.contains("jpg", true) -> "jpg"
                    mime.contains("webp", true) -> "webp"
                    else -> "png"
                }
                val id = "ref_${UUID.randomUUID().toString().take(12)}"
                val dest = File(refsDir, "$id.$ext")
                resolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out, bufferSize = 65_536) }
                } ?: return@runCatching

                val (w, h) = HighResImageEngine.measureDimensions(dest)
                val displayName = resolveDisplayName(uri) ?: "ref_${imported.size + 1}.$ext"
                imported.add(
                    ReferenceAsset(
                        id = id,
                        name = displayName,
                        mimeType = mime,
                        filePath = dest.absolutePath,
                        width = w,
                        height = h,
                        sizeBytes = dest.length(),
                    ),
                )
            }
        }
        imported
    }

    suspend fun importFileAsReference(sourceFile: File, mimeType: String, name: String): ReferenceAsset? =
        withContext(Dispatchers.IO) {
            if (!sourceFile.exists()) return@withContext null
            refsDir.mkdirs()
            val ext = if (mimeType.contains("jpeg", true)) "jpg" else "png"
            val id = "ref_${UUID.randomUUID().toString().take(12)}"
            val dest = File(refsDir, "$id.$ext")
            sourceFile.copyTo(dest, overwrite = true)
            val (w, h) = HighResImageEngine.measureDimensions(dest)
            ReferenceAsset(
                id = id,
                name = name,
                mimeType = mimeType,
                filePath = dest.absolutePath,
                width = w,
                height = h,
                sizeBytes = dest.length(),
            )
        }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
