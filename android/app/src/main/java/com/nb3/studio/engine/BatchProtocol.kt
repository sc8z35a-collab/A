package com.nb3.studio.engine

import com.nb3.studio.model.AsyncBatchJobRecord
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

// The REST Operation uses BATCH_STATE_*, the SDK and older stored jobs use JOB_STATE_*.
fun batchState(value: String): String =
    if (value.startsWith("BATCH_STATE_")) "JOB_STATE_" + value.removePrefix("BATCH_STATE_") else value

val AsyncBatchJobRecord.isActive: Boolean
    get() = batchState(state) in setOf("JOB_STATE_UNSPECIFIED", "JOB_STATE_PENDING", "JOB_STATE_RUNNING")

val AsyncBatchJobRecord.succeeded: Boolean
    get() = batchState(state) == "JOB_STATE_SUCCEEDED"

val AsyncBatchJobRecord.needsCheck: Boolean
    get() = name.isNotBlank() && !importedToGallery && !manualRetry && (isActive || succeeded)

internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

/** Keep inline image bytes out of persisted state. A completed GET is decoded only once. */
data class BatchSnapshot(val job: AsyncBatchJobRecord, val inline: JsonArray? = null)

class MissingBatchOutputException : Exception("結果が見つかりません")

internal fun parseBatch(raw: JsonObject, fallbackModel: String = ""): BatchSnapshot {
    val meta = raw["metadata"] as? JsonObject ?: raw
    val name = raw.string("name")?.takeIf { it.isNotBlank() }
        ?: throw GeminiRequestException("ジョブIDなし。再送前に同期してください")
    val error = (raw["error"] ?: meta["error"]) as? JsonObject
    val done = (raw["done"] as? JsonPrimitive)?.booleanOrNull == true
    val reported = batchState(meta.string("state") ?: raw.string("state").orEmpty())
    val state = when {
        reported in setOf("JOB_STATE_CANCELLED", "JOB_STATE_EXPIRED", "JOB_STATE_FAILED") -> reported
        error != null -> "JOB_STATE_FAILED"
        done && raw["response"] is JsonObject -> "JOB_STATE_SUCCEEDED"
        reported.isNotEmpty() -> reported
        done -> "JOB_STATE_SUCCEEDED"
        else -> "JOB_STATE_PENDING"
    }
    val response = raw["response"] as? JsonObject
    val outputs = listOfNotNull(
        response, response?.get("output") as? JsonObject, meta["output"] as? JsonObject,
        raw["output"] as? JsonObject, raw["dest"] as? JsonObject,
    )
    val inline = outputs.firstNotNullOfOrNull { out ->
        when (val wrapper = out["inlinedResponses"] ?: out["inlined_responses"]) {
            is JsonArray -> wrapper
            is JsonObject -> (wrapper["inlinedResponses"] ?: wrapper["inlined_responses"]) as? JsonArray
            else -> null
        }?.takeIf { it.isNotEmpty() }
    }
    val file = outputs.firstNotNullOfOrNull { out ->
        (out.string("responsesFile") ?: out.string("responses_file") ?: out.string("fileName")
            ?: out.string("file_name"))?.takeIf { it.isNotBlank() }
    }
    val stats = (meta["batchStats"] ?: meta["batch_stats"]) as? JsonObject
    val job = AsyncBatchJobRecord(
        name = name,
        displayName = meta.string("displayName") ?: meta.string("display_name") ?: name,
        model = (meta.string("model") ?: fallbackModel).removePrefix("models/"),
        state = state,
        createTime = meta.string("createTime"),
        updateTime = meta.string("updateTime"),
        endTime = meta.string("endTime"),
        requestCount = stats?.string("requestCount")?.toIntOrNull(),
        failedCount = stats?.string("failedRequestCount")?.toIntOrNull(),
        destFileName = file,
        hasInlinedResponses = inline != null,
        errorMessage = error?.let { it.string("message") ?: it.string("status") ?: "処理失敗" },
    )
    return BatchSnapshot(job, inline)
}

fun AsyncBatchJobRecord.withLocalData(local: AsyncBatchJobRecord): AsyncBatchJobRecord {
    require(name == local.name) { "ジョブIDが一致しません" }
    // A list response may predate a completed download or omit result fields.
    if (local.importedToGallery || (local.succeeded && isActive)) return local
    return copy(
        displayName = if (displayName == name) local.displayName else displayName,
        model = model.ifBlank { local.model },
        requestCount = requestCount ?: local.requestCount,
        failedCount = failedCount ?: local.failedCount,
        destFileName = destFileName ?: local.destFileName,
        createTime = createTime ?: local.createTime,
        taskMode = local.taskMode,
        imageSize = local.imageSize,
        aspectRatio = local.aspectRatio,
        background = local.background,
        baseReferenceFilePath = local.baseReferenceFilePath,
        chainedTargetSize = local.chainedTargetSize,
        stageLabel = local.stageLabel,
        missingOutputChecks = local.missingOutputChecks,
        manualRetry = local.manualRetry && (isActive || succeeded),
        errorMessage = errorMessage ?: local.errorMessage?.takeIf { local.manualRetry && (isActive || succeeded) },
    )
}

fun mergeBatchList(local: List<AsyncBatchJobRecord>, remote: List<AsyncBatchJobRecord>): List<AsyncBatchJobRecord> {
    val saved = local.associateBy { it.name }
    val current = remote.map { job ->
        // A completed job from a different client is available for explicit import.
        saved[job.name]?.let { job.withLocalData(it) } ?: job.copy(manualRetry = job.succeeded)
    }
    return (current + local).distinctBy { it.name }
}
