package com.nb3.studio.engine

import java.util.Base64
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.AsyncBatchJobRecord
import com.nb3.studio.model.BackgroundMode
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.GalleryRecord
import com.nb3.studio.model.GeneratedMediaOutput
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.TaskMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ApiKeyCheckResult(
    val ok: Boolean,
    val message: String,
    val hasNanoBanana3: Boolean,
    val availableImageModels: List<String>,
)

data class BatchImportResult(
    val records: List<GalleryRecord>,
    val errors: List<String>,
)

class GeminiRequestException(
    override val message: String,
    val statusCode: Int? = null,
    val retryable: Boolean = false,
) : Exception(message)

class GeminiApiClient(
    private val outputDir: File,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 3, TimeUnit.MINUTES))
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(240, TimeUnit.SECONDS)
        .readTimeout(360, TimeUnit.SECONDS)
        .callTimeout(480, TimeUnit.SECONDS)
        .build(),
    private val measureDimensions: (File) -> Pair<Int, Int> = { HighResImageEngine.measureDimensions(it) },
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun verifyApiKey(apiKey: String): ApiKeyCheckResult = withContext(Dispatchers.IO) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            return@withContext ApiKeyCheckResult(false, "APIキーを入力してください", false, emptyList())
        }
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/models?pageSize=100")
            .get()
            .header("x-goog-api-key", trimmed)
            .build()

        runCatching {
            httpClient.newBuilder()
                .callTimeout(25, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
                .newCall(req)
                .execute()
                .use { res ->
                    val bodyText = res.body.string()
                    if (!res.isSuccessful) {
                        val detail = extractErrorMessage(bodyText) ?: "HTTP ${res.code}"
                        return@withContext ApiKeyCheckResult(false, "認証エラー: $detail", false, emptyList())
                    }
                    val root = json.parseToJsonElement(bodyText).jsonObject
                    val models = (root["models"] as? JsonArray).orEmpty().mapNotNull { elem ->
                        ((elem as? JsonObject)?.get("name") as? JsonPrimitive)
                            ?.contentOrNull
                            ?.removePrefix("models/")
                            ?.takeIf { it.isNotBlank() }
                    }
                    val imageModels = models.filter {
                        it.contains("nano-banana", ignoreCase = true) || it.contains("image", ignoreCase = true)
                    }
                    val hasNb3 = models.any { it == "gemini-nano-banana-3" }
                    val msg = if (hasNb3) "接続済み" else "接続済み。NB3 は一覧にありません"
                    ApiKeyCheckResult(true, msg, hasNb3, imageModels)
                }
        }.getOrElse { err ->
            ApiKeyCheckResult(false, "通信エラー: ${err.message ?: err.javaClass.simpleName}", false, emptyList())
        }
    }

    /**
     * Submits an Official Gemini Async Batch Job (`POST /v1beta/models/{model}:batchGenerateContent`).
     * Automatically streams payloads >18MB through the Gemini Files API resumable upload protocol.
     * For `<2K -> 8K` upscales, automatically initiates Stage 1 (`2K Batch`) with `chainedTargetSize = S8K`
     * so `BatchExecutionWorker` seamlessly chains Stage 2 (`8K Batch`) on completion.
     */
    suspend fun submitAsyncBatchJob(
        apiKey: String,
        displayName: String,
        config: StudioConfig,
        items: List<BatchQueueItem>,
        allReferences: List<ReferenceAsset>,
        stageLabel: String? = null,
    ): AsyncBatchJobRecord = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw GeminiRequestException("APIキーを設定してください", 401)
        if (items.isEmpty()) throw GeminiRequestException("バッチ送信する項目がありません")

        // Check first item for auto multi-stage upscale planning (e.g. 1920x1080 -> 2K Batch -> 8K Batch)
        val firstEff = RequestBuilder.resolveEffectiveItemConfig(config, items.first(), allReferences, 0)
        val stages = if (stageLabel == null) RequestBuilder.resolveUpscaleStages(firstEff) else listOf(firstEff.imageSize)
        val effectiveConfig: StudioConfig
        val nextChainedTarget: ImageSizeOption?
        val effectiveStageLabel: String?

        if (stages.size > 1) {
            val firstStageSize = stages.first()
            effectiveConfig = config.copy(imageSize = firstStageSize)
            nextChainedTarget = stages.last()
            effectiveStageLabel = "${firstStageSize.wireValue}→${stages.last().wireValue} (1/2)"
        } else {
            effectiveConfig = config
            nextChainedTarget = null
            effectiveStageLabel = stageLabel
        }

        val safeName = displayName.trim().ifEmpty {
            val time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("MM/dd HH:mm:ss"))
            "$time · ${firstEff.imageSize.wireValue}"
        }

        outputDir.mkdirs()
        val tempJsonlFile = File(outputDir, ".req_jsonl_${UUID.randomUUID().toString().take(10)}.jsonl")
        val tempBodyFile = File(outputDir, ".req_batch_${UUID.randomUUID().toString().take(10)}.json")

        try {
            // Write JSONL line-by-line onto UFS 4.1 to measure exact size without holding full multi-image blob in RAM
            val entryKeysAndRequests = mutableListOf<AsyncBatchEntry>()
            var totalJsonlBytes = 0L
            tempJsonlFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                items.forEachIndexed { idx, item ->
                    val entry = RequestBuilder.buildAsyncBatchEntry(
                        config = effectiveConfig,
                        item = item,
                        allReferences = allReferences,
                        orderIndex = idx,
                        loadFileBase64 = ::encodeFileToBase64,
                    )
                    val line = buildJsonObject {
                        put("key", entry.key)
                        put("request", entry.request)
                    }.toString()
                    writer.write(line)
                    writer.newLine()
                    totalJsonlBytes += line.toByteArray(Charsets.UTF_8).size + 1L
                    // Keep entries in memory only while under the inline 18MB threshold
                    if (totalJsonlBytes <= INLINE_SAFE_LIMIT_BYTES) {
                        entryKeysAndRequests.add(entry)
                    } else if (entryKeysAndRequests.isNotEmpty()) {
                        entryKeysAndRequests.clear()
                    }
                }
            }

            // A tiny text input can produce hundreds of MB of inline images in the status GET.
            val useFile = totalJsonlBytes > INLINE_SAFE_LIMIT_BYTES || items.size > 4 ||
                (effectiveConfig.imageSize == ImageSizeOption.S8K && (items.size > 1 || allReferences.size > 1))
            val inputConfig = if (useFile) {
                val uploadedFileName = uploadJsonlFileViaFilesApi(key, tempJsonlFile, safeName)
                buildJsonObject { put("file_name", uploadedFileName) }
            } else {
                buildJsonObject {
                    putJsonObject("requests") {
                        put(
                            "requests",
                            buildJsonArray {
                                for (entry in entryKeysAndRequests) {
                                    add(
                                        buildJsonObject {
                                            put("request", entry.request)
                                            putJsonObject("metadata") { put("key", entry.key) }
                                        },
                                    )
                                }
                            },
                        )
                    }
                }
            }

            val modelId = effectiveConfig.model.removePrefix("models/")
            val body = buildJsonObject {
                putJsonObject("batch") {
                    put("display_name", safeName)
                    put("input_config", inputConfig)
                }
            }
            tempBodyFile.bufferedWriter(Charsets.UTF_8).use { it.write(body.toString()) }

            val req = Request.Builder()
                .url("$BASE_URL/v1beta/models/${URLEncoder.encode(modelId, "UTF-8")}:batchGenerateContent")
                .post(tempBodyFile.asRequestBody(JSON_MEDIA_TYPE))
                .header("x-goog-api-key", key)
                .header("Content-Type", "application/json")
                .build()

            // Batch creation is not idempotent. Never replay a POST after losing the response.
            httpClient.newBuilder().retryOnConnectionFailure(false).build().newCall(req).execute().use { res ->
                val text = res.body.string()
                if (!res.isSuccessful) {
                    throw GeminiRequestException(
                        message = "送信エラー: ${extractErrorMessage(text) ?: "HTTP ${res.code}"}",
                        statusCode = res.code,
                        retryable = res.code == 429 || res.code in 500..504,
                    )
                }
                val data = json.parseToJsonElement(text).jsonObject
                val baseRefPath = firstEff.resolvedReferences.firstOrNull()?.filePath
                val submitted = parseBatch(data, modelId).job
                submitted.copy(
                    requestCount = submitted.requestCount ?: items.size,
                    displayName = if (submitted.displayName == submitted.name) safeName else submitted.displayName,
                    taskMode = firstEff.taskMode,
                    imageSize = effectiveConfig.imageSize,
                    aspectRatio = firstEff.aspectRatio,
                    background = firstEff.background,
                    baseReferenceFilePath = baseRefPath,
                    chainedTargetSize = nextChainedTarget,
                    stageLabel = effectiveStageLabel,
                )
            }
        } catch (e: GeminiRequestException) {
            throw e
        } catch (e: IOException) {
            throw GeminiRequestException("送信状況不明。再送前に同期してください")
        } finally {
            runCatching { tempJsonlFile.delete() }
            runCatching { tempBodyFile.delete() }
        }
    }

    private fun uploadJsonlFileViaFilesApi(apiKey: String, jsonlFile: File, displayName: String): String {
        val startBody = buildJsonObject {
            putJsonObject("file") { put("display_name", displayName) }
        }
        val startReq = Request.Builder()
            .url("$BASE_URL/upload/v1beta/files")
            .post(startBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("x-goog-api-key", apiKey)
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", jsonlFile.length().toString())
            .header("X-Goog-Upload-Header-Content-Type", "application/jsonl")
            .header("Content-Type", "application/json")
            .build()

        val uploadUrl = httpClient.newCall(startReq).execute().use { res ->
            if (!res.isSuccessful) {
                throw GeminiRequestException("Files API開始エラー (${res.code}): ${res.body.string()}", res.code)
            }
            res.header("x-goog-upload-url")
                ?: throw GeminiRequestException("Files APIからアップロードURLが返却されませんでした")
        }

        val finalizeReq = Request.Builder()
            .url(uploadUrl)
            .post(jsonlFile.asRequestBody("application/jsonl".toMediaType()))
            .header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .header("Content-Type", "application/jsonl")
            .build()

        return httpClient.newCall(finalizeReq).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw GeminiRequestException("Files API転送エラー (${res.code}): $text", res.code)
            }
            val obj = json.parseToJsonElement(text).jsonObject
            val fileObj = obj["file"] as? JsonObject
            (fileObj?.get("name") as? JsonPrimitive)?.contentOrNull
                ?: throw GeminiRequestException("Files APIレスポンスにfile.nameがありません")
        }
    }

    suspend fun listAsyncBatchJobs(apiKey: String): List<AsyncBatchJobRecord> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw GeminiRequestException("APIキーが必要です", 401)
        val jobs = mutableListOf<AsyncBatchJobRecord>()
        val tokens = mutableSetOf<String>()
        var token = ""
        do {
            val page = if (token.isEmpty()) "" else "&pageToken=${URLEncoder.encode(token, "UTF-8")}"
            val req = Request.Builder()
                .url("$BASE_URL/v1beta/batches?pageSize=25$page")
                .header("x-goog-api-key", key)
                .build()
            token = httpClient.newCall(req).execute().use { res ->
                val text = res.body.string()
                if (!res.isSuccessful) {
                    throw GeminiRequestException("同期エラー: ${extractErrorMessage(text) ?: "HTTP ${res.code}"}", res.code)
                }
                val data = json.parseToJsonElement(text).jsonObject
                val ops = (data["operations"] ?: data["batches"]) as? JsonArray
                ops.orEmpty().forEach { jobs.add(parseBatch(it.jsonObject).job) }
                data.string("nextPageToken").orEmpty()
            }
        } while (token.isNotBlank() && tokens.add(token))
        jobs
    }

    suspend fun getBatchSnapshot(
        apiKey: String,
        existing: AsyncBatchJobRecord,
    ): BatchSnapshot = withContext(Dispatchers.IO) {
        val clean = existing.name.removePrefix("/")
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/$clean")
            .get()
            .header("x-goog-api-key", apiKey.trim())
            .build()
        httpClient.newCall(req).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw GeminiRequestException("状態確認エラー: ${extractErrorMessage(text) ?: "HTTP ${res.code}"}", res.code)
            }
            val raw = json.parseToJsonElement(text).jsonObject
            val snapshot = parseBatch(raw, existing.model)
            snapshot.copy(job = snapshot.job.withLocalData(existing))
        }
    }

    suspend fun cancelAsyncBatchJob(apiKey: String, jobName: String) = withContext(Dispatchers.IO) {
        val clean = jobName.removePrefix("/")
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/$clean:cancel")
            .post(ByteArray(0).toRequestBody(null))
            .header("x-goog-api-key", apiKey.trim())
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw GeminiRequestException("キャンセル失敗 (${res.code}): ${res.body.string()}", res.code)
            }
        }
    }

    suspend fun deleteAsyncBatchJob(apiKey: String, jobName: String) = withContext(Dispatchers.IO) {
        val clean = jobName.removePrefix("/")
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/$clean")
            .delete()
            .header("x-goog-api-key", apiKey.trim())
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw GeminiRequestException("削除失敗 (${res.code}): ${res.body.string()}", res.code)
            }
        }
    }

    suspend fun importAsyncBatchJobResults(
        apiKey: String,
        snapshot: BatchSnapshot,
        alphaCleanupThreshold: Int = 16,
    ): BatchImportResult = withContext(Dispatchers.IO) {
        val record = snapshot.job
        check(record.succeeded) { "未完了" }
        val records = mutableListOf<GalleryRecord>()
        val errors = mutableListOf<String>()

        suspend fun readEntry(item: JsonObject, index: Int) {
            val key = item.string("key") ?: (item["metadata"] as? JsonObject)?.string("key") ?: "#$index"
            val error = item["error"] as? JsonObject
            val response = item["response"] as? JsonObject ?: item
            val failure = error?.string("message") ?: error?.string("status") ?: item.string("message")
            if (error != null || failure != null) {
                errors.add("$key: ${failure ?: "処理失敗"}")
                return
            }
            val result = decodeGenerateContentCandidate(key, response, record, alphaCleanupThreshold)
            if (result != null) {
                records.add(result)
            } else {
                val candidate = (response["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
                val reason = (response["promptFeedback"] as? JsonObject)?.string("blockReason")
                    ?: candidate?.string("finishMessage") ?: candidate?.string("finishReason")
                errors.add("$key: 画像なし" + (reason?.let { " ($it)" } ?: ""))
            }
        }

        suspend fun readSafely(index: Int, parse: () -> JsonObject) {
            try {
                readEntry(parse(), index)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                // Do not persist raw JSON/base64 in an error message.
                errors.add("#$index: 結果を読み取れません")
            }
        }

        if (!snapshot.inline.isNullOrEmpty()) {
            snapshot.inline.forEachIndexed { index, element -> readSafely(index + 1) { element.jsonObject } }
        } else if (!record.destFileName.isNullOrBlank()) {
            val file = record.destFileName.removePrefix("/").removePrefix("files/")
            val request = Request.Builder()
                .url("$BASE_URL/download/v1beta/files/$file:download?alt=media")
                .header("x-goog-api-key", apiKey.trim())
                .build()
            httpClient.newCall(request).execute().use { res ->
                if (!res.isSuccessful) throw GeminiRequestException("結果取得エラー (${res.code})", res.code)
                res.body.charStream().buffered(65_536).use { reader ->
                    var index = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isNotBlank()) readSafely(++index) { json.parseToJsonElement(line).jsonObject }
                    }
                }
            }
        } else if ((record.failedCount ?: 0) == 0) {
            throw MissingBatchOutputException()
        }
        val missing = (record.requestCount ?: 0) - records.size - errors.size
        if (missing > 0 || (record.failedCount ?: 0) > errors.size) {
            errors.add("${maxOf(missing, record.failedCount ?: 0)}件の結果なし")
        }
        if (records.isEmpty() && errors.isEmpty()) errors.add("画像なし")
        BatchImportResult(records, errors)
    }

    private suspend fun decodeGenerateContentCandidate(
        entryKey: String,
        responseObj: JsonObject,
        job: AsyncBatchJobRecord,
        alphaCleanupThreshold: Int,
    ): GalleryRecord? {
        outputDir.mkdirs()
        val firstCand = (responseObj["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val parts = ((firstCand["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        val outputs = mutableListOf<GeneratedMediaOutput>()
        val texts = mutableListOf<String>()
        val isTransparent = job.taskMode == TaskMode.TRANSPARENT || job.background == BackgroundMode.TRANSPARENT
        val isLayer = job.taskMode == TaskMode.LAYER_DECOMPOSE

        for (partElem in parts) {
            val part = partElem as? JsonObject ?: continue
            if (part.string("thought") == "true") continue
            (part["text"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
            val inline = (part["inlineData"] as? JsonObject) ?: (part["inline_data"] as? JsonObject)
            val data = (inline?.get("data") as? JsonPrimitive)?.contentOrNull
            if (!data.isNullOrEmpty()) {
                val mime = (inline["mimeType"] as? JsonPrimitive)?.contentOrNull
                    ?: (inline["mime_type"] as? JsonPrimitive)?.contentOrNull
                    ?: "image/png"
                if (!mime.startsWith("image/")) continue
                outputs.add(
                    persistDecodedOutput(
                        base64Data = data,
                        mimeType = mime,
                        layerIdx = outputs.size,
                        alphaCleanupThreshold = alphaCleanupThreshold,
                        isTransparentMode = isTransparent,
                        isLayerMode = isLayer,
                    ),
                )
            }
        }
        if (outputs.isEmpty()) return null
        return GalleryRecord(
            id = "gal_${UUID.randomUUID().toString().take(12)}",
            title = "${job.displayName} · ${entryKey.substringBefore('-')}",
            prompt = texts.firstOrNull() ?: "${job.displayName} ($entryKey)",
            model = job.model.ifBlank { "gemini-nano-banana-3" },
            taskMode = job.taskMode,
            imageSize = job.imageSize,
            aspectRatio = job.aspectRatio,
            background = job.background,
            outputs = outputs,
            baseReferenceFilePath = job.baseReferenceFilePath,
            textOutput = texts.joinToString("\n"),
            sourceEngine = "async-batch-api",
        )
    }

    private suspend fun persistDecodedOutput(
        base64Data: String,
        mimeType: String,
        layerIdx: Int,
        alphaCleanupThreshold: Int,
        isTransparentMode: Boolean,
        isLayerMode: Boolean,
    ): GeneratedMediaOutput {
        val isSvg = mimeType.contains("svg", ignoreCase = true)
        val ext = when {
            isSvg -> "svg"
            mimeType.contains("jpeg", ignoreCase = true) || mimeType.contains("jpg", ignoreCase = true) -> "jpg"
            else -> "png"
        }
        val id = "out_${UUID.randomUUID().toString().take(12)}"
        val file = File(outputDir, "$id.$ext")

        var rawBytes = Base64.getDecoder().decode(base64Data)
        require(rawBytes.isNotEmpty())
        if (!isSvg && isTransparentMode && mimeType.contains("png", ignoreCase = true) && alphaCleanupThreshold > 0) {
            rawBytes = HighResImageEngine.applyAlphaFringeCleanup(rawBytes, alphaCleanupThreshold)
        }
        file.writeBytes(rawBytes)

        val (w, h) = if (isSvg) 0 to 0 else measureDimensions(file)
        if (!isSvg && (w <= 0 || h <= 0)) {
            file.delete()
            throw IllegalArgumentException("画像を読み取れません")
        }
        val label = when {
            isSvg -> "Layered SVG"
            isLayerMode && layerIdx == 0 -> "Layer 0 · 背景"
            isLayerMode -> "Layer $layerIdx · RGBA"
            else -> null
        }
        return GeneratedMediaOutput(
            id = id,
            mimeType = mimeType,
            filePath = file.absolutePath,
            width = w,
            height = h,
            isSvg = isSvg,
            layerLabel = label,
        )
    }

    private fun encodeFileToBase64(path: String): String {
        val bytes = File(path).readBytes()
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun extractErrorMessage(bodyText: String): String? = runCatching {
        val obj = json.parseToJsonElement(bodyText).jsonObject
        val err = obj["error"] as? JsonObject
        (err?.get("message") as? JsonPrimitive)?.contentOrNull
    }.getOrNull()

    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com"
        private const val INLINE_SAFE_LIMIT_BYTES = 18 * 1024 * 1024L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
