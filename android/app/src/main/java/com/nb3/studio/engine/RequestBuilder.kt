package com.nb3.studio.engine

import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.BackgroundMode
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.HarmCategory
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.OutputMimeType
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.SafetyThresholdOption
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.TaskMode
import com.nb3.studio.model.ThinkingLevelOption
import com.nb3.studio.model.ValidationIssue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class EffectiveItemConfig(
    val model: String,
    val taskMode: TaskMode,
    val imageSize: ImageSizeOption,
    val aspectRatio: AspectRatioOption,
    val background: BackgroundMode,
    val mimeType: OutputMimeType,
    val thinkingLevel: ThinkingLevelOption,
    val seed: Long?,
    val resolvedReferences: List<ReferenceAsset>,
)

data class AsyncBatchEntry(
    val key: String,
    val request: JsonObject,
)

/**
 * Pure Official Gemini Async Batch API (`models/{model}:batchGenerateContent`) request builder.
 * Non-batch synchronous execution paths are intentionally absent so every job runs via 50% OFF Batch API.
 */
object RequestBuilder {
    private val LAYER_REGEX = Regex("layer|レイヤー|full-canvas", RegexOption.IGNORE_CASE)

    /**
     * Expands both multi-line batch prompts AND `{A, B}` Cartesian matrix tokens on every line.
     */
    fun expandBatchDraftPrompts(rawDraft: String, maxCombinations: Int = 200): List<String> {
        val lines = rawDraft.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.isEmpty()) return emptyList()

        val expanded = mutableListOf<String>()
        for (line in lines) {
            val remaining = maxCombinations - expanded.size
            if (remaining <= 0) break
            val res = PromptMatrix.expand(line, maxCombinations = remaining)
            expanded.addAll(res.prompts)
        }
        return expanded
    }

    fun resolveReferencesForItem(
        item: BatchQueueItem,
        allReferences: List<ReferenceAsset>,
    ): List<ReferenceAsset> {
        val byId = allReferences.associateBy { it.id }
        val picked = mutableListOf<ReferenceAsset>()
        val seen = hashSetOf<String>()

        for (id in item.referenceIds) {
            val asset = byId[id]
            if (asset != null && seen.add(asset.id)) {
                picked.add(asset)
            }
        }
        if (item.useGlobalReferences) {
            for (asset in allReferences) {
                if (seen.add(asset.id)) {
                    picked.add(asset)
                }
            }
        }
        return picked.take(14)
    }

    fun resolveEffectiveItemConfig(
        config: StudioConfig,
        item: BatchQueueItem,
        allReferences: List<ReferenceAsset>,
        orderIndex: Int = 0,
    ): EffectiveItemConfig {
        val taskMode = item.overrides.taskMode ?: config.taskMode
        var imageSize = item.overrides.imageSize ?: config.imageSize
        var aspectRatio = item.overrides.aspectRatio ?: config.aspectRatio
        var background = item.overrides.background ?: config.background
        var mimeType = item.overrides.mimeType ?: config.mimeType
        var thinkingLevel = config.thinkingLevel

        // Official Nano Banana 3 constraints
        if (config.model == "gemini-nano-banana-3" && imageSize == ImageSizeOption.S512) {
            imageSize = ImageSizeOption.S1K
        }

        when (taskMode) {
            TaskMode.TRANSPARENT -> {
                background = BackgroundMode.TRANSPARENT
                mimeType = OutputMimeType.PNG
            }
            TaskMode.LAYER_DECOMPOSE -> {
                background = BackgroundMode.AUTO
                mimeType = OutputMimeType.PNG
                thinkingLevel = ThinkingLevelOption.HIGH
            }
            TaskMode.DENSE_PERCEPTION -> {
                mimeType = OutputMimeType.PNG
            }
            TaskMode.SVG_LAYERING -> {
                if (thinkingLevel == ThinkingLevelOption.MINIMAL) {
                    thinkingLevel = ThinkingLevelOption.MEDIUM
                }
            }
            TaskMode.UPSCALE -> {
                aspectRatio = AspectRatioOption.AUTO
                if (imageSize == ImageSizeOption.S512) {
                    imageSize = ImageSizeOption.S2K
                }
            }
            else -> Unit
        }

        if (background == BackgroundMode.TRANSPARENT) {
            mimeType = OutputMimeType.PNG
        }

        val seed = when {
            item.overrides.hasSeedOverride -> item.overrides.seed
            config.seed != null -> if (config.autoIncrementSeed) config.seed + orderIndex else config.seed
            else -> null
        }

        return EffectiveItemConfig(
            model = config.model,
            taskMode = taskMode,
            imageSize = imageSize,
            aspectRatio = aspectRatio,
            background = background,
            mimeType = mimeType,
            thinkingLevel = thinkingLevel,
            seed = seed,
            resolvedReferences = resolveReferencesForItem(item, allReferences),
        )
    }

    /**
     * Plans minimal <=4x Nano Banana 3 upscale stages for chained Official Async Batch execution
     * (e.g. 1920x1080 -> [2K Batch, 8K Batch], 2752x1536 -> [8K Batch]).
     */
    fun resolveUpscaleStages(effective: EffectiveItemConfig): List<ImageSizeOption> {
        if (effective.taskMode != TaskMode.UPSCALE) return listOf(effective.imageSize)
        val measured = effective.resolvedReferences.filter { it.width > 0 && it.height > 0 }
        if (measured.isEmpty()) return listOf(effective.imageSize)

        val smallestPixels = measured.minOf { it.width.toLong() * it.height.toLong() }
        return when (effective.imageSize) {
            ImageSizeOption.S8K -> when {
                smallestPixels >= 3_800_000L -> listOf(ImageSizeOption.S8K)
                smallestPixels >= 240_000L -> listOf(ImageSizeOption.S2K, ImageSizeOption.S8K)
                else -> listOf(ImageSizeOption.S1K, ImageSizeOption.S4K, ImageSizeOption.S8K)
            }
            ImageSizeOption.S4K -> when {
                smallestPixels >= 900_000L -> listOf(ImageSizeOption.S4K)
                else -> listOf(ImageSizeOption.S1K, ImageSizeOption.S4K)
            }
            else -> listOf(effective.imageSize)
        }
    }

    fun validateBatchItem(
        config: StudioConfig,
        item: BatchQueueItem,
        allReferences: List<ReferenceAsset>,
        orderIndex: Int = 0,
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        val eff = resolveEffectiveItemConfig(config, item, allReferences, orderIndex)
        val refs = eff.resolvedReferences

        if (eff.taskMode == TaskMode.UPSCALE && refs.isEmpty()) {
            issues.add(ValidationIssue(true, "拡大には最低1枚の参考画像が必要です"))
        } else if (eff.taskMode != TaskMode.UPSCALE && item.prompt.isBlank() && eff.taskMode != TaskMode.DENSE_PERCEPTION) {
            issues.add(ValidationIssue(true, "プロンプトを入力してください"))
        }

        if (eff.taskMode == TaskMode.HARD_MASK && item.mask == null) {
            issues.add(ValidationIssue(true, "マスク編集にはマスク描画が必要です"))
        }

        if (eff.taskMode == TaskMode.DENSE_PERCEPTION && refs.isEmpty()) {
            issues.add(ValidationIssue(true, "視覚認識には参考画像が必要です"))
        }

        if (eff.imageSize == ImageSizeOption.S8K && config.model != "gemini-nano-banana-3") {
            issues.add(ValidationIssue(false, "8K解像度は Nano Banana 3 専用です"))
        }
        return issues
    }

    fun buildEffectivePromptText(config: StudioConfig, item: BatchQueueItem, taskMode: TaskMode): String {
        val userPrompt = item.prompt.trim()
        return when (taskMode) {
            TaskMode.LAYER_DECOMPOSE -> {
                val count = config.layerCount.coerceIn(3, 6)
                val guidance =
                    "Decompose into $count registered full-canvas PNG layers (Layer 0 opaque background, Layers 1-${count - 1} transparent RGBA foreground layers). Do not crop, zoom, or re-center any layer so all layers align pixel-for-pixel."
                when {
                    userPrompt.isEmpty() -> guidance
                    LAYER_REGEX.containsMatchIn(userPrompt) -> userPrompt
                    else -> "$userPrompt\n\n$guidance"
                }
            }
            TaskMode.DENSE_PERCEPTION -> {
                val prefix = config.perceptionPreset.promptPrefix
                if (userPrompt.isEmpty()) prefix else "$prefix\n\nAdditional guidance: $userPrompt"
            }
            else -> userPrompt
        }
    }

    /**
     * Builds a single spec-compliant entry for the Official Gemini Async Batch API
     * (`POST /v1beta/models/{model}:batchGenerateContent`).
     */
    fun buildAsyncBatchEntry(
        config: StudioConfig,
        item: BatchQueueItem,
        allReferences: List<ReferenceAsset>,
        orderIndex: Int,
        loadFileBase64: (String) -> String,
    ): AsyncBatchEntry {
        val eff = resolveEffectiveItemConfig(config, item, allReferences, orderIndex)
        val parts = mutableListOf<JsonObject>()

        if (eff.taskMode == TaskMode.HARD_MASK && item.mask != null) {
            val baseAsset = allReferences.firstOrNull { it.id == item.mask.baseAssetId }
                ?: eff.resolvedReferences.firstOrNull()
            if (baseAsset != null) {
                parts.add(
                    buildJsonObject {
                        putJsonObject("inlineData") {
                            put("mimeType", baseAsset.mimeType)
                            put("data", loadFileBase64(baseAsset.filePath))
                        }
                    },
                )
            }
            parts.add(
                buildJsonObject {
                    putJsonObject("inlineData") {
                        put("mimeType", "image/png")
                        put("data", loadFileBase64(item.mask.maskFilePath))
                    }
                },
            )
            for (ref in eff.resolvedReferences) {
                if (baseAsset != null && ref.id == baseAsset.id) continue
                if (parts.size >= 14) break
                parts.add(
                    buildJsonObject {
                        putJsonObject("inlineData") {
                            put("mimeType", ref.mimeType)
                            put("data", loadFileBase64(ref.filePath))
                        }
                    },
                )
            }
        } else {
            for (ref in eff.resolvedReferences.take(14)) {
                parts.add(
                    buildJsonObject {
                        putJsonObject("inlineData") {
                            put("mimeType", ref.mimeType)
                            put("data", loadFileBase64(ref.filePath))
                        }
                    },
                )
            }
        }

        if (eff.taskMode != TaskMode.UPSCALE) {
            val promptText = buildEffectivePromptText(config, item, eff.taskMode)
            if (promptText.isNotEmpty()) {
                parts.add(buildJsonObject { put("text", promptText) })
            }
        }

        val imageConfig = buildJsonObject {
            put("imageSize", eff.imageSize.wireValue)
            if (eff.taskMode != TaskMode.UPSCALE && eff.aspectRatio != AspectRatioOption.AUTO) {
                put("aspectRatio", eff.aspectRatio.wireValue)
            }
            if (eff.background != BackgroundMode.AUTO) {
                put("background", eff.background.wireValue.uppercase())
            }
            when (eff.taskMode) {
                TaskMode.UPSCALE -> put("task", "UPSCALE")
                TaskMode.SVG_LAYERING -> put("task", "SVG_LAYERING")
                else -> Unit
            }
            if (config.personGeneration != "default") {
                put("personGeneration", config.personGeneration.uppercase())
            }
            if (config.prominentPeople != "default") {
                put("prominentPeople", config.prominentPeople.uppercase())
            }
        }

        val generationConfig = buildJsonObject {
            putJsonArray("responseModalities") {
                if (eff.taskMode == TaskMode.UPSCALE || !config.includeTextModality) {
                    add(JsonPrimitive("IMAGE"))
                } else {
                    add(JsonPrimitive("TEXT"))
                    add(JsonPrimitive("IMAGE"))
                }
            }
            put("imageConfig", imageConfig)
            if (eff.taskMode != TaskMode.UPSCALE) {
                putJsonObject("thinkingConfig") {
                    put("thinkingLevel", eff.thinkingLevel.wireValue.uppercase())
                    put("includeThoughts", config.thinkingSummaries == "auto")
                }
            }
            eff.seed?.let { put("seed", it) }
        }

        val request = buildJsonObject {
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("parts", buildJsonArray { parts.forEach(::add) })
                    },
                )
            }
            put("generationConfig", generationConfig)

            val sys = config.systemInstruction.trim()
            if (sys.isNotEmpty() && eff.taskMode != TaskMode.UPSCALE) {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", sys) })
                    }
                }
            }

            if (eff.taskMode != TaskMode.UPSCALE && eff.taskMode != TaskMode.SVG_LAYERING) {
                if (config.enableWebSearch || config.enableImageSearch) {
                    putJsonArray("tools") {
                        add(
                            buildJsonObject {
                                putJsonObject("googleSearch") {
                                    putJsonObject("searchTypes") {
                                        if (config.enableWebSearch) putJsonObject("webSearch") {}
                                        if (config.enableImageSearch) putJsonObject("imageSearch") {}
                                    }
                                }
                            },
                        )
                    }
                }
            }

            val byWire = HarmCategory.entries.associateBy { it.wireKey }
            val safety = config.safetySettings.entries.filter { it.value != SafetyThresholdOption.DEFAULT }
            if (safety.isNotEmpty()) {
                putJsonArray("safetySettings") {
                    for ((k, v) in safety) {
                        add(
                            buildJsonObject {
                                put("category", byWire[k]?.generateContentCategory ?: k)
                                put("threshold", v.generateContentValue.ifEmpty { v.wireValue })
                            },
                        )
                    }
                }
            }
        }

        val key = "%03d-%s".format(orderIndex + 1, item.id)
        return AsyncBatchEntry(key = key, request = request)
    }
}
