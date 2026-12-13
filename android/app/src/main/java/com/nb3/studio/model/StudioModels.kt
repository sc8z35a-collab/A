package com.nb3.studio.model

import kotlinx.serialization.Serializable

@Serializable
enum class TaskMode(
    val wireValue: String,
    val label: String,
    val shortLabel: String,
    val requiresV1Beta: Boolean,
) {
    GENERATE("generate", "生成", "生成", false),
    TRANSPARENT("transparent", "透過PNG", "透過", true),
    UPSCALE("upscale", "アップスケール", "拡大", true),
    SVG_LAYERING("svg_layering", "レイヤーSVG", "SVG", true),
    HARD_MASK("hard_mask", "マスク編集", "マスク", true),
    LAYER_DECOMPOSE("layer_decompose", "レイヤー分解", "分解", true),
    DENSE_PERCEPTION("dense_perception", "視覚認識", "認識", true);

    companion object {
        fun fromWire(value: String): TaskMode? =
            entries.firstOrNull { it.wireValue.equals(value.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class PerceptionPreset(val wireValue: String, val label: String, val promptPrefix: String) {
    SEGMENTATION(
        "segmentation",
        "セグメンテーション",
        "Generate a pixel-aligned dense instance segmentation map of the reference image. Assign a distinct, uniform, high-contrast flat RGB color to every individual object instance with crisp pixel boundaries and pure black background. Do not alter camera framing, perspective, or crop.",
    ),
    DEPTH(
        "depth",
        "深度マップ",
        "Generate a pixel-aligned steerable monocular metric depth map of the reference image using a smooth perceptual depth colormap (bright warm near, deep dark far). Preserve exact geometric edges, silhouettes, and framing without cropping or re-centering.",
    ),
    NORMALS(
        "normals",
        "法線マップ",
        "Generate a pixel-aligned 3D surface normal map of the reference image encoded in standard tangent-space RGB (R=X, G=Y, B=Z facing camera). Maintain exact pixel alignment with fine micro-surface geometry and zero cropping.",
    ),
}

@Serializable
enum class ImageSizeOption(val wireValue: String) {
    S512("512"),
    S1K("1K"),
    S2K("2K"),
    S4K("4K"),
    S8K("8K");

    companion object {
        fun fromWire(value: String): ImageSizeOption? =
            entries.firstOrNull { it.wireValue.equals(value.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class AspectRatioOption(val wireValue: String, val label: String) {
    AUTO("auto", "Auto"),
    R1_1("1:1", "1:1"),
    R16_9("16:9", "16:9"),
    R9_16("9:16", "9:16"),
    R3_2("3:2", "3:2"),
    R2_3("2:3", "2:3"),
    R4_3("4:3", "4:3"),
    R3_4("3:4", "3:4"),
    R4_5("4:5", "4:5"),
    R5_4("5:4", "5:4"),
    R21_9("21:9", "21:9"),
    R4_1("4:1", "4:1"),
    R1_4("1:4", "1:4"),
    R8_1("8:1", "8:1"),
    R1_8("1:8", "1:8");

    companion object {
        fun fromWire(value: String): AspectRatioOption? =
            entries.firstOrNull { it.wireValue.equals(value.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class BackgroundMode(val wireValue: String, val label: String) {
    AUTO("auto", "Auto"),
    OPAQUE("opaque", "不透明"),
    TRANSPARENT("transparent", "透過"),
}

@Serializable
enum class OutputMimeType(val wireValue: String, val label: String, val ext: String) {
    PNG("image/png", "PNG", "png"),
    JPEG("image/jpeg", "JPEG", "jpg"),
}

@Serializable
enum class ThinkingLevelOption(val wireValue: String, val label: String) {
    MINIMAL("minimal", "Minimal"),
    MEDIUM("medium", "Medium"),
    HIGH("high", "High"),
}

@Serializable
enum class ServiceTierOption(val wireValue: String, val label: String) {
    STANDARD("standard", "Standard"),
    FLEX("flex", "Flex"),
    PRIORITY("priority", "Priority"),
}

@Serializable
enum class ReferenceRole(val wireValue: String, val label: String) {
    REFERENCE("reference", "参照"),
    CHARACTER("character", "人物"),
    OBJECT("object", "物体"),
    STYLE("style", "画風"),
    BASE_IMAGE("base_image", "ベース"),
    MASK("mask", "マスク"),
}

@Serializable
enum class MediaResolutionOption(val wireValue: String, val label: String) {
    DEFAULT("default", "Auto"),
    LOW("low", "Low"),
    MEDIUM("medium", "Med"),
    HIGH("high", "High"),
}

@Serializable
enum class SafetyThresholdOption(val wireValue: String, val label: String, val generateContentValue: String) {
    DEFAULT("default", "既定", ""),
    BLOCK_LOW_AND_ABOVE("block_low_and_above", "厳格", "BLOCK_LOW_AND_ABOVE"),
    BLOCK_MEDIUM_AND_ABOVE("block_medium_and_above", "標準", "BLOCK_MEDIUM_AND_ABOVE"),
    BLOCK_ONLY_HIGH("block_only_high", "高のみ", "BLOCK_ONLY_HIGH"),
    BLOCK_NONE("block_none", "緩和", "BLOCK_NONE"),
    OFF("off", "Off", "OFF"),
}

@Serializable
enum class HarmCategory(
    val wireKey: String,
    val label: String,
    val generateContentCategory: String,
) {
    IMAGE_HATE("image_hate", "画像: ヘイト", "HARM_CATEGORY_IMAGE_HATE"),
    IMAGE_DANGEROUS("image_dangerous_content", "画像: 危険", "HARM_CATEGORY_IMAGE_DANGEROUS_CONTENT"),
    IMAGE_HARASSMENT("image_harassment", "画像: ハラスメント", "HARM_CATEGORY_IMAGE_HARASSMENT"),
    IMAGE_SEXUAL("image_sexually_explicit", "画像: 成人向け", "HARM_CATEGORY_IMAGE_SEXUALLY_EXPLICIT"),
    HATE_SPEECH("hate_speech", "文字: ヘイト", "HARM_CATEGORY_HATE_SPEECH"),
    DANGEROUS("dangerous_content", "文字: 危険", "HARM_CATEGORY_DANGEROUS_CONTENT"),
    HARASSMENT("harassment", "文字: ハラスメント", "HARM_CATEGORY_HARASSMENT"),
    SEXUAL("sexually_explicit", "文字: 成人向け", "HARM_CATEGORY_SEXUALLY_EXPLICIT"),
    CIVIC_INTEGRITY("civic_integrity", "文字: 選挙/市民", "HARM_CATEGORY_CIVIC_INTEGRITY"),
}

@Serializable
enum class BatchItemStatus {
    QUEUED,
    RUNNING,
    RETRYING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class ModelMetadata(
    val id: String,
    val name: String,
    val shortName: String,
    val badge: String,
    val supports8K: Boolean,
    val supports512: Boolean,
    val supportsAlpha: Boolean,
    val supportsUpscale: Boolean,
    val supportsSvg: Boolean,
    val supportsHardMask: Boolean,
)

val STUDIO_MODELS: List<ModelMetadata> = listOf(
    ModelMetadata(
        id = "gemini-nano-banana-3",
        name = "Nano Banana 3",
        shortName = "NB3",
        badge = "8K",
        supports8K = true,
        supports512 = false,
        supportsAlpha = true,
        supportsUpscale = true,
        supportsSvg = true,
        supportsHardMask = true,
    ),
    ModelMetadata(
        id = "gemini-nano-banana-2.1",
        name = "Nano Banana 2.1",
        shortName = "NB2.1",
        badge = "4K",
        supports8K = false,
        supports512 = false,
        supportsAlpha = false,
        supportsUpscale = false,
        supportsSvg = false,
        supportsHardMask = false,
    ),
    ModelMetadata(
        id = "gemini-3-pro-image",
        name = "Nano Banana Pro",
        shortName = "Pro",
        badge = "4K",
        supports8K = false,
        supports512 = false,
        supportsAlpha = false,
        supportsUpscale = false,
        supportsSvg = false,
        supportsHardMask = false,
    ),
    ModelMetadata(
        id = "gemini-3.1-flash-lite-image",
        name = "Nano Banana 2 Lite",
        shortName = "Lite",
        badge = "FAST",
        supports8K = false,
        supports512 = true,
        supportsAlpha = false,
        supportsUpscale = false,
        supportsSvg = false,
        supportsHardMask = false,
    ),
)

data class ResolutionSpec(val width: Int, val height: Int, val estTokens: Int)

private val RESOLUTION_TABLE: Map<AspectRatioOption, Map<ImageSizeOption, ResolutionSpec>> = mapOf(
    AspectRatioOption.R1_1 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(512, 512, 747),
        ImageSizeOption.S1K to ResolutionSpec(1024, 1024, 1120),
        ImageSizeOption.S2K to ResolutionSpec(2048, 2048, 1680),
        ImageSizeOption.S4K to ResolutionSpec(4096, 4096, 2520),
        ImageSizeOption.S8K to ResolutionSpec(8192, 8192, 4480),
    ),
    AspectRatioOption.R16_9 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(688, 384, 747),
        ImageSizeOption.S1K to ResolutionSpec(1376, 768, 1120),
        ImageSizeOption.S2K to ResolutionSpec(2752, 1536, 1680),
        ImageSizeOption.S4K to ResolutionSpec(5504, 3072, 2520),
        ImageSizeOption.S8K to ResolutionSpec(10880, 6120, 4480),
    ),
    AspectRatioOption.R9_16 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(384, 688, 747),
        ImageSizeOption.S1K to ResolutionSpec(768, 1376, 1120),
        ImageSizeOption.S2K to ResolutionSpec(1536, 2752, 1680),
        ImageSizeOption.S4K to ResolutionSpec(3072, 5504, 2520),
        ImageSizeOption.S8K to ResolutionSpec(6120, 10880, 4480),
    ),
    AspectRatioOption.R3_2 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(632, 424, 747),
        ImageSizeOption.S1K to ResolutionSpec(1264, 848, 1120),
        ImageSizeOption.S2K to ResolutionSpec(2528, 1696, 1680),
        ImageSizeOption.S4K to ResolutionSpec(5056, 3392, 2520),
        ImageSizeOption.S8K to ResolutionSpec(10112, 6784, 4480),
    ),
    AspectRatioOption.R2_3 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(424, 632, 747),
        ImageSizeOption.S1K to ResolutionSpec(848, 1264, 1120),
        ImageSizeOption.S2K to ResolutionSpec(1696, 2528, 1680),
        ImageSizeOption.S4K to ResolutionSpec(3392, 5056, 2520),
        ImageSizeOption.S8K to ResolutionSpec(6784, 10112, 4480),
    ),
    AspectRatioOption.R4_3 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(600, 448, 747),
        ImageSizeOption.S1K to ResolutionSpec(1200, 896, 1120),
        ImageSizeOption.S2K to ResolutionSpec(2400, 1792, 1680),
        ImageSizeOption.S4K to ResolutionSpec(4800, 3584, 2520),
        ImageSizeOption.S8K to ResolutionSpec(9600, 7168, 4480),
    ),
    AspectRatioOption.R3_4 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(448, 600, 747),
        ImageSizeOption.S1K to ResolutionSpec(896, 1200, 1120),
        ImageSizeOption.S2K to ResolutionSpec(1792, 2400, 1680),
        ImageSizeOption.S4K to ResolutionSpec(3584, 4800, 2520),
        ImageSizeOption.S8K to ResolutionSpec(7168, 9600, 4480),
    ),
    AspectRatioOption.R4_5 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(464, 576, 747),
        ImageSizeOption.S1K to ResolutionSpec(928, 1152, 1120),
        ImageSizeOption.S2K to ResolutionSpec(1856, 2304, 1680),
        ImageSizeOption.S4K to ResolutionSpec(3712, 4608, 2520),
        ImageSizeOption.S8K to ResolutionSpec(7424, 9216, 4480),
    ),
    AspectRatioOption.R5_4 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(576, 464, 747),
        ImageSizeOption.S1K to ResolutionSpec(1152, 928, 1120),
        ImageSizeOption.S2K to ResolutionSpec(2304, 1856, 1680),
        ImageSizeOption.S4K to ResolutionSpec(4608, 3712, 2520),
        ImageSizeOption.S8K to ResolutionSpec(9216, 7424, 4480),
    ),
    AspectRatioOption.R21_9 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(792, 336, 747),
        ImageSizeOption.S1K to ResolutionSpec(1584, 672, 1120),
        ImageSizeOption.S2K to ResolutionSpec(3168, 1344, 1680),
        ImageSizeOption.S4K to ResolutionSpec(6336, 2688, 2520),
        ImageSizeOption.S8K to ResolutionSpec(12672, 5376, 4480),
    ),
    AspectRatioOption.R4_1 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(1024, 256, 747),
        ImageSizeOption.S1K to ResolutionSpec(2048, 512, 1120),
        ImageSizeOption.S2K to ResolutionSpec(4096, 1024, 1680),
        ImageSizeOption.S4K to ResolutionSpec(8192, 2048, 2520),
        ImageSizeOption.S8K to ResolutionSpec(16384, 4096, 4480),
    ),
    AspectRatioOption.R1_4 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(256, 1024, 747),
        ImageSizeOption.S1K to ResolutionSpec(512, 2048, 1120),
        ImageSizeOption.S2K to ResolutionSpec(1024, 4096, 1680),
        ImageSizeOption.S4K to ResolutionSpec(2048, 8192, 2520),
        ImageSizeOption.S8K to ResolutionSpec(4096, 16384, 4480),
    ),
    AspectRatioOption.R8_1 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(1536, 192, 747),
        ImageSizeOption.S1K to ResolutionSpec(3072, 384, 1120),
        ImageSizeOption.S2K to ResolutionSpec(6144, 768, 1680),
        ImageSizeOption.S4K to ResolutionSpec(12288, 1536, 2520),
        ImageSizeOption.S8K to ResolutionSpec(24576, 3072, 4480),
    ),
    AspectRatioOption.R1_8 to mapOf(
        ImageSizeOption.S512 to ResolutionSpec(192, 1536, 747),
        ImageSizeOption.S1K to ResolutionSpec(384, 3072, 1120),
        ImageSizeOption.S2K to ResolutionSpec(768, 6144, 1680),
        ImageSizeOption.S4K to ResolutionSpec(1536, 12288, 2520),
        ImageSizeOption.S8K to ResolutionSpec(3072, 24576, 4480),
    ),
)

fun getResolutionSpec(aspectRatio: AspectRatioOption, imageSize: ImageSizeOption): ResolutionSpec {
    val ratio = if (aspectRatio == AspectRatioOption.AUTO) AspectRatioOption.R16_9 else aspectRatio
    return RESOLUTION_TABLE[ratio]?.get(imageSize) ?: ResolutionSpec(10880, 6120, 4480)
}

@Serializable
data class LabelEntry(val key: String, val value: String)

@Serializable
data class ReferenceAsset(
    val id: String,
    val name: String,
    val mimeType: String,
    val filePath: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val role: ReferenceRole = ReferenceRole.REFERENCE,
    val resolution: MediaResolutionOption = MediaResolutionOption.DEFAULT,
)

@Serializable
data class MaskData(
    val baseAssetId: String,
    val maskFilePath: String,
    val width: Int,
    val height: Int,
)

@Serializable
data class StudioConfig(
    val model: String = "gemini-nano-banana-3",
    val apiVersion: String = "v1beta",
    val taskMode: TaskMode = TaskMode.GENERATE,
    val perceptionPreset: PerceptionPreset = PerceptionPreset.SEGMENTATION,
    val layerCount: Int = 4,
    val imageSize: ImageSizeOption = ImageSizeOption.S8K,
    val aspectRatio: AspectRatioOption = AspectRatioOption.R16_9,
    val background: BackgroundMode = BackgroundMode.AUTO,
    val mimeType: OutputMimeType = OutputMimeType.PNG,
    val includeTextModality: Boolean = true,
    val thinkingLevel: ThinkingLevelOption = ThinkingLevelOption.MEDIUM,
    val thinkingSummaries: String = "auto",
    val enableWebSearch: Boolean = false,
    val enableImageSearch: Boolean = false,
    val serviceTier: ServiceTierOption = ServiceTierOption.STANDARD,
    val storeInteractions: Boolean = true,
    val personGeneration: String = "default",
    val prominentPeople: String = "default",
    val seed: Long? = null,
    val autoIncrementSeed: Boolean = false,
    val temperature: Double? = null,
    val topP: Double? = null,
    val systemInstruction: String = "",
    val videoReferenceUri: String = "",
    val timeoutSeconds: Int = 360,
    val concurrency: Int = 3,
    val maxRetries: Int = 2,
    val alphaCleanupThreshold: Int = 16,
    val autoSaveToGallery: Boolean = true,
    val safetySettings: Map<String, SafetyThresholdOption> = HarmCategory.entries.associate {
        it.wireKey to SafetyThresholdOption.DEFAULT
    },
    val labels: List<LabelEntry> = emptyList(),
)

@Serializable
data class BatchItemOverride(
    val taskMode: TaskMode? = null,
    val imageSize: ImageSizeOption? = null,
    val aspectRatio: AspectRatioOption? = null,
    val background: BackgroundMode? = null,
    val mimeType: OutputMimeType? = null,
    val seed: Long? = null,
    val hasSeedOverride: Boolean = false,
    val previousInteractionId: String? = null,
)

@Serializable
data class GeneratedMediaOutput(
    val id: String,
    val mimeType: String,
    val filePath: String,
    val width: Int,
    val height: Int,
    val isSvg: Boolean = false,
    val layerLabel: String? = null,
    val savedMediaStoreUri: String? = null,
)

@Serializable
data class SearchCitation(
    val title: String? = null,
    val url: String? = null,
)

@Serializable
data class UsageStats(
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val thoughtTokens: Int? = null,
    val totalTokens: Int? = null,
)

@Serializable
data class BatchItemResult(
    val interactionId: String? = null,
    val outputs: List<GeneratedMediaOutput> = emptyList(),
    val textOutput: String = "",
    val thoughtSummary: String = "",
    val searchQueries: List<String> = emptyList(),
    val citations: List<SearchCitation> = emptyList(),
    val usage: UsageStats? = null,
    val durationMs: Long = 0L,
    val completedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class BatchQueueItem(
    val id: String,
    val index: Int,
    val title: String,
    val prompt: String,
    val referenceIds: List<String> = emptyList(),
    val useGlobalReferences: Boolean = true,
    val mask: MaskData? = null,
    val overrides: BatchItemOverride = BatchItemOverride(),
    val status: BatchItemStatus = BatchItemStatus.QUEUED,
    val statusNote: String? = null,
    val attempts: Int = 0,
    val error: String? = null,
    val result: BatchItemResult? = null,
)

@Serializable
data class GalleryRecord(
    val id: String,
    val createdAt: Long = System.currentTimeMillis(),
    val title: String,
    val prompt: String,
    val model: String,
    val taskMode: TaskMode,
    val imageSize: ImageSizeOption,
    val aspectRatio: AspectRatioOption,
    val background: BackgroundMode,
    val interactionId: String? = null,
    val outputs: List<GeneratedMediaOutput>,
    val baseReferenceFilePath: String? = null,
    val textOutput: String = "",
    val thoughtSummary: String = "",
    val searchQueries: List<String> = emptyList(),
    val citations: List<SearchCitation> = emptyList(),
    val usage: UsageStats? = null,
    val durationMs: Long = 0L,
    val sourceEngine: String = "live-batch",
)

@Serializable
data class AsyncBatchJobRecord(
    val name: String,
    val displayName: String,
    val model: String,
    val state: String,
    val createTime: String? = null,
    val updateTime: String? = null,
    val endTime: String? = null,
    val requestCount: Int? = null,
    val destFileName: String? = null,
    val hasInlinedResponses: Boolean = false,
    val errorMessage: String? = null,
    val importedToGallery: Boolean = false,
    val manualRetry: Boolean = false,
    val missingOutputChecks: Int = 0,
    val importedCount: Int? = null,
    val failedCount: Int? = null,
    val taskMode: TaskMode = TaskMode.GENERATE,
    val imageSize: ImageSizeOption = ImageSizeOption.S8K,
    val aspectRatio: AspectRatioOption = AspectRatioOption.AUTO,
    val background: BackgroundMode = BackgroundMode.AUTO,
    val baseReferenceFilePath: String? = null,
    val chainedTargetSize: ImageSizeOption? = null,
    val stageLabel: String? = null,
)

data class ValidationIssue(
    val isError: Boolean,
    val message: String,
)

@Serializable
data class StudioPersistedState(
    val version: Int = 2,
    val config: StudioConfig = StudioConfig(),
    val promptDraft: String = "",
    val references: List<ReferenceAsset> = emptyList(),
    val activeMask: MaskData? = null,
    val queue: List<BatchQueueItem> = emptyList(),
    val gallery: List<GalleryRecord> = emptyList(),
    val asyncJobs: List<AsyncBatchJobRecord> = emptyList(),
    val darkTheme: Boolean = true,
)
