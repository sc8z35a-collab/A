package com.nb3.studio.engine

import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.LabelEntry
import com.nb3.studio.model.TaskMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class MatrixExpansionResult(
    val prompts: List<String>,
    val truncated: Boolean,
    val totalCombinations: Int,
)

data class ParsedBatchImportItem(
    val title: String,
    val prompt: String,
    val imageSize: ImageSizeOption? = null,
    val aspectRatio: AspectRatioOption? = null,
    val taskMode: TaskMode? = null,
    val seed: Long? = null,
)

object PromptMatrix {
    private val TOKEN_REGEX = Regex("\\{([^{}]+)\\}")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")
    private val LABEL_SANITIZE_REGEX = Regex("[^a-z0-9_-]+")
    private val STARTS_WITH_LETTER_REGEX = Regex("^[a-z]")
    private val DIGITS_REGEX = Regex("^\\d+$")

    /**
     * Expands Cartesian prompt matrices using `{a, b, c}` or `{a | b | c}` syntax.
     */
    fun expand(template: String, maxCombinations: Int = 200): MatrixExpansionResult {
        val cleaned = template.trim()
        if (cleaned.isEmpty()) {
            return MatrixExpansionResult(emptyList(), truncated = false, totalCombinations = 0)
        }

        val segments = mutableListOf<List<String>>()
        var lastIndex = 0
        for (match in TOKEN_REGEX.findAll(cleaned)) {
            if (match.range.first > lastIndex) {
                segments.add(listOf(cleaned.substring(lastIndex, match.range.first)))
            }
            val rawOptions = match.groupValues[1]
            val options = if (rawOptions.contains('|')) {
                rawOptions.split('|')
            } else {
                rawOptions.split(',', '、')
            }.map { it.trim() }.filter { it.isNotEmpty() }
            segments.add(if (options.isNotEmpty()) options else listOf(match.value))
            lastIndex = match.range.last + 1
        }
        if (lastIndex < cleaned.length) {
            segments.add(listOf(cleaned.substring(lastIndex)))
        }
        if (segments.isEmpty()) {
            return MatrixExpansionResult(listOf(cleaned), truncated = false, totalCombinations = 1)
        }

        var total = 1L
        for (group in segments) {
            total = (total * group.size).coerceAtMost(1_000_000L)
        }

        var results = listOf("")
        var truncated = false
        for (group in segments) {
            val next = ArrayList<String>(minOf(results.size * group.size, maxCombinations))
            outer@ for (prefix in results) {
                for (option in group) {
                    if (next.size >= maxCombinations) {
                        truncated = true
                        break@outer
                    }
                    next.add(prefix + option)
                }
            }
            results = next
            if (truncated) break
        }

        val normalized = results.map { it.replace(MULTI_SPACE_REGEX, " ").trim() }
        return MatrixExpansionResult(
            prompts = normalized,
            truncated = truncated || total > maxCombinations,
            totalCombinations = total.toInt(),
        )
    }

    fun parseBulkPrompts(rawText: String): List<ParsedBatchImportItem> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        // 1. JSON array
        if (trimmed.startsWith("[")) {
            runCatching {
                val arr = Json.parseToJsonElement(trimmed).jsonArray
                val items = arr.mapIndexedNotNull { idx, elem ->
                    when (elem) {
                        is JsonPrimitive -> elem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            ParsedBatchImportItem(title = "Shot %02d".format(idx + 1), prompt = it)
                        }
                        is JsonObject -> normalizeImportObject(elem, idx)
                        else -> null
                    }
                }
                if (items.isNotEmpty()) return items
            }
        }

        val lines = trimmed.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.isEmpty()) return emptyList()

        // 2. JSONL
        if (lines.all { it.startsWith("{") && it.endsWith("}") }) {
            val parsed = mutableListOf<ParsedBatchImportItem>()
            var ok = true
            lines.forEachIndexed { idx, line ->
                runCatching {
                    val obj = Json.parseToJsonElement(line).jsonObject
                    normalizeImportObject(obj, idx)?.let(parsed::add)
                }.onFailure { ok = false }
            }
            if (ok && parsed.isNotEmpty()) return parsed
        }

        // 3. Plain lines (`Title :: Prompt` or raw line)
        return lines.mapIndexed { idx, line ->
            val sep = line.indexOf("::")
            if (sep in 1 until 48) {
                val title = line.substring(0, sep).trim()
                val prompt = line.substring(sep + 2).trim()
                if (title.isNotEmpty() && prompt.isNotEmpty()) {
                    return@mapIndexed ParsedBatchImportItem(title = title, prompt = prompt)
                }
            }
            ParsedBatchImportItem(title = "Shot %02d".format(idx + 1), prompt = line)
        }
    }

    private fun normalizeImportObject(obj: JsonObject, idx: Int): ParsedBatchImportItem? {
        val directPrompt = listOf("prompt", "input", "text")
            .firstNotNullOfOrNull { key -> (obj[key] as? JsonPrimitive)?.contentOrNull }
        val prompt = directPrompt ?: run {
            val req = obj["request"] as? JsonObject ?: return@run ""
            val contents = req["contents"] as? JsonArray ?: return@run ""
            contents.mapNotNull { c ->
                val parts = (c as? JsonObject)?.get("parts") as? JsonArray ?: return@mapNotNull null
                parts.mapNotNull { p -> ((p as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }
                    .joinToString("\n")
                    .takeIf { it.isNotBlank() }
            }.joinToString("\n")
        }
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) return null

        val title = listOf("title", "key", "name")
            .firstNotNullOfOrNull { key -> (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }
            ?: "Shot %02d".format(idx + 1)

        val size = listOf("imageSize", "image_size", "size")
            .firstNotNullOfOrNull { key -> (obj[key] as? JsonPrimitive)?.contentOrNull?.let(ImageSizeOption::fromWire) }
        val ratio = listOf("aspectRatio", "aspect_ratio", "ratio")
            .firstNotNullOfOrNull { key -> (obj[key] as? JsonPrimitive)?.contentOrNull?.let(AspectRatioOption::fromWire) }
        val mode = listOf("taskMode", "task_mode", "mode")
            .firstNotNullOfOrNull { key -> (obj[key] as? JsonPrimitive)?.contentOrNull?.let(TaskMode::fromWire) }
        val seed = (obj["seed"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { DIGITS_REGEX.matches(it) }?.toLongOrNull()

        return ParsedBatchImportItem(
            title = title,
            prompt = cleanPrompt,
            imageSize = size,
            aspectRatio = ratio,
            taskMode = mode,
            seed = seed,
        )
    }

    fun sanitizeLabels(entries: List<LabelEntry>): Map<String, String> {
        val out = linkedMapOf<String, String>()
        for (entry in entries) {
            val cleanKey = entry.key.trim().lowercase().replace(LABEL_SANITIZE_REGEX, "_").take(63)
            if (cleanKey.isEmpty() || !STARTS_WITH_LETTER_REGEX.containsMatchIn(cleanKey)) continue
            val cleanVal = entry.value.trim().lowercase().replace(LABEL_SANITIZE_REGEX, "_").take(63)
            out[cleanKey] = cleanVal
        }
        return out
    }
}
