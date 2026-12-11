package com.nb3.studio.engine

import android.util.Base64
import com.nb3.studio.graphics.HighResImageEngine
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.AsyncBatchJobRecord
import com.nb3.studio.model.BackgroundMode
import com.nb3.studio.model.BatchItemResult
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.GalleryRecord
import com.nb3.studio.model.GeneratedMediaOutput
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.SearchCitation
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.TaskMode
import com.nb3.studio.model.UsageStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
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

class GeminiRequestException(
    override val message: String,
    val statusCode: Int? = null,
    val retryable: Boolean = false,
) : Exception(message)

/**
 * High-performance HTTP/2 OkHttp 5 client for Gemini Studio Nano Banana 3 Interactions API
 * and Official Async Batch API (`models/{model}:batchGenerateContent`).
 */
class GeminiApiClient(private val outputDir: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val baseHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(6, 3, TimeUnit.MINUTES))
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .readTimeout(360, TimeUnit.SECONDS)
        .callTimeout(420, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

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
            baseHttpClient.newBuilder()
                .callTimeout(25, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
                .newCall(req)
                .execute()
                .use { res ->
                    val bodyText = res.body.string()
                    if (!res.isSuccessful) {
                        val detail = extractErrorMessage(bodyText) ?: "HTTP ${res.statusCodeOrCode()}"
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
                    val msg = if (hasNb3) {
                        "接続OK · Nano Banana 3 (8K) 利用可能"
                    } else {
                        "接続OK (${models.size}モデル検出 · 8K/NB3はPaid Tier推奨)"
                    }
                    ApiKeyCheckResult(true, msg, hasNb3, imageModels)
                }
        }.getOrElse { err ->
            ApiKeyCheckResult(false, "通信エラー: ${err.message ?: err.javaClass.simpleName}", false, emptyList())
        }
    }

    suspend fun executeInteractionItem(
        apiKey: String,
        config: StudioConfig,
        item: BatchQueueItem,
        allReferences: List<ReferenceAsset>,
        orderIndex: Int,
        onStageUpdate: (suspend (String) -> Unit)? = null,
    ): BatchItemResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            throw GeminiRequestException("Gemini Studio APIキーが未設定です", 401, retryable = false)
        }

        val eff = RequestBuilder.resolveEffectiveItemConfig(config, item, allReferences, orderIndex)
        val plannedStages = RequestBuilder.resolveUpscaleStages(eff)

        if (plannedStages.size > 1) {
            return@withContext executeMultiStageUpscale(
                apiKey = key,
                config = config,
                item = item,
                initialReferences = eff.resolvedReferences,
                stages = plannedStages,
                orderIndex = orderIndex,
                onStageUpdate = onStageUpdate,
            )
        }

        try {
            executeSingleInteraction(key, config, item, allReferences, orderIndex)
        } catch (err: GeminiRequestException) {
            // Runtime safety net: if Nano Banana 3 rejects a 1-pass upscale due to >4x factor,
            // transparently fall back to 2-stage (2K -> target) upscale without failing the user!
            if (eff.taskMode == TaskMode.UPSCALE &&
                eff.imageSize == ImageSizeOption.S8K &&
                eff.resolvedReferences.isNotEmpty() &&
                isUpsamplingLimitError(err.message)
            ) {
                executeMultiStageUpscale(
                    apiKey = key,
                    config = config,
                    item = item,
                    initialReferences = eff.resolvedReferences,
                    stages = listOf(ImageSizeOption.S2K, ImageSizeOption.S8K),
                    orderIndex = orderIndex,
                    onStageUpdate = onStageUpdate,
                )
            } else {
                throw err
            }
        }
    }

    private suspend fun executeMultiStageUpscale(
        apiKey: String,
        config: StudioConfig,
        item: BatchQueueItem,
        initialReferences: List<ReferenceAsset>,
        stages: List<ImageSizeOption>,
        orderIndex: Int,
        onStageUpdate: (suspend (String) -> Unit)?,
    ): BatchItemResult {
        val startedNs = System.nanoTime()
        var currentRefs = initialReferences
        val tempIntermediateFiles = mutableListOf<File>()
        var lastResult: BatchItemResult? = null

        try {
            stages.forEachIndexed { idx, targetSize ->
                val stageNum = idx + 1
                val totalStages = stages.size
                onStageUpdate?.invoke("${targetSize.wireValue} 拡大中 ($stageNum/$totalStages)…")

                val stageItem = item.copy(
                    referenceIds = currentRefs.map { it.id },
                    useGlobalReferences = false,
                    overrides = item.overrides.copy(
                        taskMode = TaskMode.UPSCALE,
                        imageSize = targetSize,
                    ),
                )
                val res = executeSingleInteraction(
                    apiKey = apiKey,
                    config = config,
                    item = stageItem,
                    allReferences = currentRefs,
                    orderIndex = orderIndex,
                )
                lastResult = res

                if (idx < stages.lastIndex) {
                    val intermediateRefs = res.outputs.mapIndexed { outIdx, out ->
                        val f = File(out.filePath)
                        tempIntermediateFiles.add(f)
                        ReferenceAsset(
                            id = "stage_${idx}_$outIdx",
                            name = f.name,
                            mimeType = out.mimeType,
                            filePath = f.absolutePath,
                            width = out.width,
                            height = out.height,
                            sizeBytes = f.length(),
                        )
                    }
                    if (intermediateRefs.isEmpty()) {
                        throw GeminiRequestException("中間アップスケール(${targetSize.wireValue})の画像生成に失敗しました")
                    }
                    currentRefs = intermediateRefs
                }
            }
        } finally {
            // Delete temporary intermediate 1K/2K/4K files cleanly so UFS 4.1 stays spotless
            tempIntermediateFiles.forEach { runCatching { it.delete() } }
        }

        val finalRes = lastResult ?: throw GeminiRequestException("アップスケール結果が空です")
        val totalMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs)
        return finalRes.copy(durationMs = totalMs)
    }

    private suspend fun executeSingleInteraction(
        apiKey: String,
        config: StudioConfig,
        item: BatchQueueItem,
        allReferences: List<ReferenceAsset>,
        orderIndex: Int,
    ): BatchItemResult {
        val built = RequestBuilder.buildInteractionPayload(
            config = config,
            item = item,
            allReferences = allReferences,
            orderIndex = orderIndex,
            loadFileBase64 = ::encodeFileToBase64,
        )

        val timeoutSec = config.timeoutSeconds.coerceIn(60, 600).toLong()
        val client = baseHttpClient.newBuilder()
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec + 30L, TimeUnit.SECONDS)
            .build()

        val startedNs = System.nanoTime()
        outputDir.mkdirs()
        // Stream large request JSON via temporary file on UFS 4.1 to cut peak heap duplication
        val tempReqFile = File(outputDir, ".req_${UUID.randomUUID().toString().take(10)}.tmp")
        val bodyText: String
        try {
            tempReqFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(built.payload.toString())
            }
            val req = Request.Builder()
                .url("$BASE_URL/${built.apiVersion}/interactions")
                .post(tempReqFile.asRequestBody(JSON_MEDIA_TYPE))
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .header("Api-Revision", API_REVISION)
                .build()

            client.newCall(req).execute().use { res ->
                bodyText = res.body.string()
                if (!res.isSuccessful) {
                    val code = res.code
                    val msg = extractErrorMessage(bodyText) ?: "HTTP $code"
                    throw GeminiRequestException(
                        message = msg,
                        statusCode = code,
                        retryable = isRetryableStatus(code, msg),
                    )
                }
            }
        } catch (e: GeminiRequestException) {
            throw e
        } catch (e: IOException) {
            throw GeminiRequestException(
                message = "通信エラー: ${e.message ?: "Network error"}",
                retryable = true,
            )
        } finally {
            runCatching { tempReqFile.delete() }
        }

        val durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs)
        val root = json.parseToJsonElement(bodyText).jsonObject
        val parsed = parseInteractionResponse(
            interaction = root,
            durationMs = durationMs,
            alphaCleanupThreshold = config.alphaCleanupThreshold,
            isTransparentMode = built.effective.taskMode == TaskMode.TRANSPARENT,
            isLayerMode = built.effective.taskMode == TaskMode.LAYER_DECOMPOSE,
        )

        if (parsed.outputs.isEmpty() && parsed.textOutput.isBlank()) {
            throw GeminiRequestException(
                message = "画像が返却されませんでした（安全性フィルタまたはプロンプトをご確認ください）",
                retryable = false,
            )
        }
        return parsed
    }

    private fun isUpsamplingLimitError(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("upsampling") && lower.contains("not supported")
    }

    private suspend fun parseInteractionResponse(
        interaction: JsonObject,
        durationMs: Long,
        alphaCleanupThreshold: Int,
        isTransparentMode: Boolean,
        isLayerMode: Boolean,
    ): BatchItemResult {
        outputDir.mkdirs()
        val outputs = mutableListOf<GeneratedMediaOutput>()
        val textChunks = mutableListOf<String>()
        val thoughtChunks = mutableListOf<String>()
        val searchQueries = linkedSetOf<String>()
        val citations = mutableListOf<SearchCitation>()

        val steps = (interaction["steps"] as? JsonArray).orEmpty()
        for (stepElem in steps) {
            val step = stepElem as? JsonObject ?: continue
            when ((step["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()) {
                "thought" -> {
                    when (val summary = step["summary"]) {
                        is JsonPrimitive -> summary.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let(thoughtChunks::add)
                        is JsonArray -> summary.forEach { s ->
                            ((s as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.trim()
                                ?.takeIf { it.isNotEmpty() }?.let(thoughtChunks::add)
                        }
                        else -> Unit
                    }
                }
                "google_search_call" -> {
                    val args = step["arguments"] as? JsonObject
                    (args?.get("queries") as? JsonArray).orEmpty().forEach { q ->
                        (q as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let(searchQueries::add)
                    }
                }
                "google_search_result" -> {
                    (step["result"] as? JsonArray).orEmpty().forEach { r ->
                        val obj = r as? JsonObject ?: return@forEach
                        val url = (obj["url"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                        val title = (obj["title"] as? JsonPrimitive)?.contentOrNull ?: url
                        citations.add(SearchCitation(title = title, url = url))
                    }
                }
                "model_output" -> {
                    val content = (step["content"] as? JsonArray).orEmpty()
                    for (blockElem in content) {
                        val block = blockElem as? JsonObject ?: continue
                        when ((block["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()) {
                            "text" -> {
                                (block["text"] as? JsonPrimitive)?.contentOrNull?.let(textChunks::add)
                                (block["annotations"] as? JsonArray).orEmpty().forEach { annElem ->
                                    val ann = annElem as? JsonObject ?: return@forEach
                                    if ((ann["type"] as? JsonPrimitive)?.contentOrNull == "url_citation") {
                                        val url = (ann["url"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                                        val title = (ann["title"] as? JsonPrimitive)?.contentOrNull ?: url
                                        citations.add(SearchCitation(title = title, url = url))
                                    }
                                }
                            }
                            "image" -> {
                                val data = (block["data"] as? JsonPrimitive)?.contentOrNull
                                if (!data.isNullOrEmpty()) {
                                    val mime = (block["mime_type"] as? JsonPrimitive)?.contentOrNull ?: "image/png"
                                    val saved = persistDecodedOutput(
                                        base64Data = data,
                                        mimeType = mime,
                                        layerIdx = outputs.size,
                                        alphaCleanupThreshold = alphaCleanupThreshold,
                                        isTransparentMode = isTransparentMode,
                                        isLayerMode = isLayerMode,
                                    )
                                    outputs.add(saved)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Fallback convenience field `output_image`
        if (outputs.isEmpty()) {
            val oi = interaction["output_image"] as? JsonObject
            val data = (oi?.get("data") as? JsonPrimitive)?.contentOrNull
            if (!data.isNullOrEmpty()) {
                val mime = (oi["mime_type"] as? JsonPrimitive)?.contentOrNull ?: "image/png"
                outputs.add(
                    persistDecodedOutput(
                        base64Data = data,
                        mimeType = mime,
                        layerIdx = 0,
                        alphaCleanupThreshold = alphaCleanupThreshold,
                        isTransparentMode = isTransparentMode,
                        isLayerMode = isLayerMode,
                    ),
                )
            }
        }

        val rawUsage = interaction["usage"] as? JsonObject
        val usage = rawUsage?.let {
            UsageStats(
                inputTokens = (it["total_input_tokens"] as? JsonPrimitive)?.intOrNull,
                outputTokens = (it["total_output_tokens"] as? JsonPrimitive)?.intOrNull,
                thoughtTokens = (it["total_thought_tokens"] as? JsonPrimitive)?.intOrNull,
                totalTokens = (it["total_tokens"] as? JsonPrimitive)?.intOrNull,
            )
        }

        return BatchItemResult(
            interactionId = (interaction["id"] as? JsonPrimitive)?.contentOrNull,
            outputs = outputs,
            textOutput = textChunks.joinToString("\n").trim(),
            thoughtSummary = thoughtChunks.joinToString("\n\n").trim(),
            searchQueries = searchQueries.toList(),
            citations = citations,
            usage = usage,
            durationMs = durationMs,
            completedAt = System.currentTimeMillis(),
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

        var rawBytes = Base64.decode(base64Data, Base64.DEFAULT)
        if (!isSvg && isTransparentMode && mimeType.contains("png", ignoreCase = true) && alphaCleanupThreshold > 0) {
            rawBytes = HighResImageEngine.applyAlphaFringeCleanup(rawBytes, alphaCleanupThreshold)
        }
        file.writeBytes(rawBytes)

        val (w, h) = if (isSvg) 0 to 0 else HighResImageEngine.measureDimensions(file)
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

    // ─── Official Gemini Async Batch API (50% Cost / Large Scale) ───

    suspend fun submitAsyncBatchJob(
        apiKey: String,
        displayName: String,
        config: StudioConfig,
        items: List<BatchQueueItem>,
        allReferences: List<ReferenceAsset>,
    ): AsyncBatchJobRecord = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw GeminiRequestException("APIキーが必要です", 401)
        if (items.isEmpty()) throw GeminiRequestException("キューに最低1件必要です")

        val safeName = displayName.trim().ifEmpty { "nb3-batch-${System.currentTimeMillis() / 1000}" }
        val entries = items.mapIndexed { idx, item ->
            RequestBuilder.buildAsyncBatchEntry(config, item, allReferences, idx, ::encodeFileToBase64)
        }

        val jsonlText = entries.joinToString("\n") { entry ->
            buildJsonObject {
                put("key", entry.key)
                put("request", entry.request)
            }.toString()
        }
        val jsonlBytes = jsonlText.toByteArray(Charsets.UTF_8)

        val inputConfig = if (jsonlBytes.size > INLINE_SAFE_LIMIT_BYTES) {
            val fileName = uploadJsonlViaFilesApi(key, jsonlBytes, safeName)
            buildJsonObject { put("file_name", fileName) }
        } else {
            buildJsonObject {
                putJsonObject("requests") {
                    put(
                        "requests",
                        buildJsonArray {
                            for (entry in entries) {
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

        val modelId = config.model.removePrefix("models/")
        val body = buildJsonObject {
            putJsonObject("batch") {
                put("display_name", safeName)
                put("input_config", inputConfig)
            }
        }
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/models/${URLEncoder.encode(modelId, "UTF-8")}:batchGenerateContent")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("x-goog-api-key", key)
            .header("Content-Type", "application/json")
            .build()

        baseHttpClient.newCall(req).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw GeminiRequestException("Async Batch送信エラー: ${extractErrorMessage(text) ?: "HTTP ${res.code}"}", res.code)
            }
            val data = json.parseToJsonElement(text).jsonObject
            normalizeBatchRecord(data, modelId).let { rec ->
                if (rec.requestCount == null) rec.copy(requestCount = items.size) else rec
            }
        }
    }

    private fun uploadJsonlViaFilesApi(apiKey: String, jsonlBytes: ByteArray, displayName: String): String {
        val startBody = buildJsonObject {
            putJsonObject("file") { put("display_name", displayName) }
        }
        val startReq = Request.Builder()
            .url("$BASE_URL/upload/v1beta/files")
            .post(startBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("x-goog-api-key", apiKey)
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", jsonlBytes.size.toString())
            .header("X-Goog-Upload-Header-Content-Type", "application/jsonl")
            .header("Content-Type", "application/json")
            .build()

        val uploadUrl = baseHttpClient.newCall(startReq).execute().use { res ->
            if (!res.isSuccessful) {
                throw GeminiRequestException("Files API開始エラー (${res.code}): ${res.body.string()}", res.code)
            }
            res.header("x-goog-upload-url")
                ?: throw GeminiRequestException("Files APIからアップロードURLが返却されませんでした")
        }

        val finalizeReq = Request.Builder()
            .url(uploadUrl)
            .post(jsonlBytes.toRequestBody("application/jsonl".toMediaType()))
            .header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .header("Content-Type", "application/jsonl")
            .build()

        return baseHttpClient.newCall(finalizeReq).execute().use { res ->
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
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/batches?pageSize=25")
            .get()
            .header("x-goog-api-key", key)
            .build()
        baseHttpClient.newCall(req).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw GeminiRequestException("バッチ一覧取得エラー: ${extractErrorMessage(text) ?: "HTTP ${res.code}"}", res.code)
            }
            val data = json.parseToJsonElement(text).jsonObject
            val ops = (data["operations"] as? JsonArray) ?: (data["batches"] as? JsonArray) ?: JsonArray(emptyList())
            ops.mapNotNull { elem -> (elem as? JsonObject)?.let { normalizeBatchRecord(it) } }
        }
    }

    suspend fun cancelAsyncBatchJob(apiKey: String, jobName: String) = withContext(Dispatchers.IO) {
        val clean = jobName.removePrefix("/")
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/$clean:cancel")
            .post(ByteArray(0).toRequestBody(null))
            .header("x-goog-api-key", apiKey.trim())
            .build()
        baseHttpClient.newCall(req).execute().use { res ->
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
        baseHttpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw GeminiRequestException("削除失敗 (${res.code}): ${res.body.string()}", res.code)
            }
        }
    }

    suspend fun importAsyncBatchJobResults(
        apiKey: String,
        jobName: String,
    ): Pair<AsyncBatchJobRecord, List<GalleryRecord>> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        val clean = jobName.removePrefix("/")
        val req = Request.Builder()
            .url("$BASE_URL/v1beta/$clean")
            .get()
            .header("x-goog-api-key", key)
            .build()

        val raw: JsonObject = baseHttpClient.newCall(req).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw GeminiRequestException("ジョブ状態取得エラー: ${extractErrorMessage(text) ?: "HTTP ${res.code}"}", res.code)
            }
            json.parseToJsonElement(text).jsonObject
        }

        val record = normalizeBatchRecord(raw)
        if (record.state != "JOB_STATE_SUCCEEDED") {
            throw GeminiRequestException("未完了 (${record.state})")
        }

        val records = mutableListOf<GalleryRecord>()
        val respContainer = (raw["response"] as? JsonObject) ?: (raw["dest"] as? JsonObject) ?: JsonObject(emptyMap())
        val inlinedRaw = respContainer["inlinedResponses"] ?: respContainer["inlined_responses"]
        val inlinedList: List<JsonObject> = when (inlinedRaw) {
            is JsonArray -> inlinedRaw.mapNotNull { it as? JsonObject }
            is JsonObject -> ((inlinedRaw["inlinedResponses"] as? JsonArray).orEmpty()).mapNotNull { it as? JsonObject }
            else -> emptyList()
        }

        if (inlinedList.isNotEmpty()) {
            inlinedList.forEachIndexed { idx, item ->
                val meta = item["metadata"] as? JsonObject
                val entryKey = (meta?.get("key") as? JsonPrimitive)?.contentOrNull ?: "item-${idx + 1}"
                val respObj = item["response"] as? JsonObject ?: return@forEachIndexed
                decodeGenerateContentCandidate(entryKey, respObj, record)?.let(records::add)
            }
            return@withContext record to records
        }

        val destFile = record.destFileName
        if (!destFile.isNullOrBlank()) {
            val dlReq = Request.Builder()
                .url("$BASE_URL/download/v1beta/${destFile.removePrefix("/")}:download?alt=media")
                .get()
                .header("x-goog-api-key", key)
                .build()
            val text = baseHttpClient.newCall(dlReq).execute().use { res ->
                if (!res.isSuccessful) throw GeminiRequestException("結果DLエラー (${res.code})", res.code)
                res.body.string()
            }
            text.lineSequence().filter { it.isNotBlank() }.forEachIndexed { idx, line ->
                runCatching {
                    val obj = json.parseToJsonElement(line).jsonObject
                    val entryKey = (obj["key"] as? JsonPrimitive)?.contentOrNull ?: "line-${idx + 1}"
                    val respObj = obj["response"] as? JsonObject ?: return@runCatching
                    decodeGenerateContentCandidate(entryKey, respObj, record)?.let(records::add)
                }
            }
            return@withContext record to records
        }

        throw GeminiRequestException("完了ジョブに結果が見つかりませんでした")
    }

    private suspend fun decodeGenerateContentCandidate(
        entryKey: String,
        responseObj: JsonObject,
        job: AsyncBatchJobRecord,
    ): GalleryRecord? {
        outputDir.mkdirs()
        val firstCand = (responseObj["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val parts = ((firstCand["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        val outputs = mutableListOf<GeneratedMediaOutput>()
        val texts = mutableListOf<String>()

        for (partElem in parts) {
            val part = partElem as? JsonObject ?: continue
            (part["text"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
            val inline = (part["inlineData"] as? JsonObject) ?: (part["inline_data"] as? JsonObject)
            val data = (inline?.get("data") as? JsonPrimitive)?.contentOrNull
            if (!data.isNullOrEmpty()) {
                val mime = (inline["mimeType"] as? JsonPrimitive)?.contentOrNull
                    ?: (inline["mime_type"] as? JsonPrimitive)?.contentOrNull
                    ?: "image/png"
                outputs.add(
                    persistDecodedOutput(
                        base64Data = data,
                        mimeType = mime,
                        layerIdx = outputs.size,
                        alphaCleanupThreshold = 0,
                        isTransparentMode = false,
                        isLayerMode = false,
                    ),
                )
            }
        }
        if (outputs.isEmpty()) return null
        return GalleryRecord(
            id = "gal_${UUID.randomUUID().toString().take(12)}",
            title = "${job.displayName} · $entryKey",
            prompt = texts.firstOrNull() ?: "Async Batch ($entryKey)",
            model = job.model.ifBlank { "gemini-nano-banana-3" },
            taskMode = TaskMode.GENERATE,
            imageSize = ImageSizeOption.S4K,
            aspectRatio = AspectRatioOption.AUTO,
            background = BackgroundMode.AUTO,
            outputs = outputs,
            textOutput = texts.joinToString("\n"),
            sourceEngine = "async-batch-api",
        )
    }

    private fun normalizeBatchRecord(raw: JsonObject, fallbackModel: String = ""): AsyncBatchJobRecord {
        val meta = (raw["metadata"] as? JsonObject) ?: raw
        val dest = (raw["dest"] as? JsonObject)
            ?: (meta["output"] as? JsonObject)
            ?: (raw["response"] as? JsonObject)
        val errObj = raw["error"] as? JsonObject
        val done = (raw["done"] as? JsonPrimitive)?.booleanOrNull == true
        val state = (meta["state"] as? JsonPrimitive)?.contentOrNull
            ?: (raw["state"] as? JsonPrimitive)?.contentOrNull
            ?: if (done) "JOB_STATE_SUCCEEDED" else "JOB_STATE_PENDING"
        val destFile = listOf("responsesFile", "fileName", "file_name")
            .firstNotNullOfOrNull { (dest?.get(it) as? JsonPrimitive)?.contentOrNull }
        val hasInlined = dest?.get("inlinedResponses") != null ||
            dest?.get("inlined_responses") != null ||
            (raw["response"] as? JsonObject)?.get("inlinedResponses") != null
        val stats = meta["batchStats"] as? JsonObject
        val reqCount = (stats?.get("requestCount") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

        return AsyncBatchJobRecord(
            name = (raw["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            displayName = (meta["displayName"] as? JsonPrimitive)?.contentOrNull
                ?: (meta["display_name"] as? JsonPrimitive)?.contentOrNull
                ?: (raw["name"] as? JsonPrimitive)?.contentOrNull
                ?: "Batch Job",
            model = ((meta["model"] as? JsonPrimitive)?.contentOrNull ?: fallbackModel).removePrefix("models/"),
            state = state,
            createTime = (meta["createTime"] as? JsonPrimitive)?.contentOrNull,
            updateTime = (meta["updateTime"] as? JsonPrimitive)?.contentOrNull,
            endTime = (meta["endTime"] as? JsonPrimitive)?.contentOrNull,
            requestCount = reqCount,
            destFileName = destFile,
            hasInlinedResponses = hasInlined,
            errorMessage = errObj?.let { (it["message"] as? JsonPrimitive)?.contentOrNull ?: it.toString() },
        )
    }

    private fun encodeFileToBase64(path: String): String {
        val bytes = File(path).readBytes()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun extractErrorMessage(bodyText: String): String? = runCatching {
        val obj = json.parseToJsonElement(bodyText).jsonObject
        val err = obj["error"] as? JsonObject
        (err?.get("message") as? JsonPrimitive)?.contentOrNull
    }.getOrNull()

    private fun isRetryableStatus(code: Int, message: String): Boolean {
        if (code == 429 || code in 500..504) return true
        val lower = message.lowercase()
        return lower.contains("rate limit") ||
            lower.contains("quota") ||
            lower.contains("resource_exhausted") ||
            lower.contains("overloaded") ||
            lower.contains("timeout")
    }

    private fun okhttp3.Response.statusCodeOrCode(): Int = this.code

    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com"
        private const val API_REVISION = "2026-05-20"
        private const val INLINE_SAFE_LIMIT_BYTES = 18 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
