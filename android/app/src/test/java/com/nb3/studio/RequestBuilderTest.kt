package com.nb3.studio

import com.nb3.studio.engine.RequestBuilder
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.BackgroundMode
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.MaskData
import com.nb3.studio.model.OutputMimeType
import com.nb3.studio.model.ReferenceAsset
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.TaskMode
import com.nb3.studio.model.ThinkingLevelOption
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestBuilderTest {

    private val sampleRef = ReferenceAsset(
        id = "ref_1",
        name = "scene.png",
        mimeType = "image/png",
        filePath = "/tmp/scene.png",
        width = 2048,
        height = 1152,
        sizeBytes = 1024L,
    )

    @Test
    fun enforcesNb38kV1BetaAndTransparentPngRules() {
        val config = StudioConfig(
            model = "gemini-nano-banana-3",
            apiVersion = "v1",
            taskMode = TaskMode.TRANSPARENT,
            imageSize = ImageSizeOption.S8K,
            aspectRatio = AspectRatioOption.R16_9,
            mimeType = OutputMimeType.JPEG, // must be forced to PNG for transparent
        )
        val item = BatchQueueItem(id = "q1", index = 0, title = "Alpha", prompt = "Floating brass watch")
        val built = RequestBuilder.buildInteractionPayload(config, item, emptyList(), 0) { "BASE64" }

        assertEquals("v1beta", built.apiVersion)
        val rf = built.payload["response_format"]!!.jsonObject
        assertEquals("8K", rf["image_size"]!!.jsonPrimitive.content)
        assertEquals("image/png", rf["mime_type"]!!.jsonPrimitive.content)
        assertEquals("transparent", rf["background"]!!.jsonPrimitive.content)
        assertEquals("16:9", rf["aspect_ratio"]!!.jsonPrimitive.content)
    }

    @Test
    fun upscaleModeOmitsPromptToolsAndAspectRatio() {
        val config = StudioConfig(
            taskMode = TaskMode.UPSCALE,
            imageSize = ImageSizeOption.S512, // NB3 minimum is 1K
            aspectRatio = AspectRatioOption.R16_9,
            enableWebSearch = true,
            enableImageSearch = true,
        )
        val item = BatchQueueItem(id = "q2", index = 0, title = "Upscale", prompt = "Should be ignored")
        val built = RequestBuilder.buildInteractionPayload(config, item, listOf(sampleRef), 0) { "REF_B64" }

        assertEquals(ImageSizeOption.S1K, built.effective.imageSize)
        val rf = built.payload["response_format"]!!.jsonObject
        assertNull(rf["aspect_ratio"])
        assertNull(built.payload["tools"])
        val genCfg = built.payload["generation_config"]!!.jsonObject
        assertEquals("upscale", genCfg["image_config"]!!.jsonObject["task"]!!.jsonPrimitive.content)
        val inputs = built.payload["input"]!!.jsonArray
        assertEquals(1, inputs.size)
        assertEquals("image", inputs[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun autoPlansTwoStageUpscaleForFullHdTo8k() {
        val fhdRef = sampleRef.copy(id = "fhd", width = 1920, height = 1080)
        val uhdReadyRef = sampleRef.copy(id = "2k", width = 2752, height = 1536)
        val tinyRef = sampleRef.copy(id = "tiny", width = 400, height = 300)

        val cfg8k = StudioConfig(taskMode = TaskMode.UPSCALE, imageSize = ImageSizeOption.S8K)
        val item = BatchQueueItem(id = "up", index = 0, title = "Up", prompt = "")

        val fhdEff = RequestBuilder.resolveEffectiveItemConfig(cfg8k, item, listOf(fhdRef), 0)
        assertEquals(listOf(ImageSizeOption.S2K, ImageSizeOption.S8K), RequestBuilder.resolveUpscaleStages(fhdEff))

        val uhdEff = RequestBuilder.resolveEffectiveItemConfig(cfg8k, item, listOf(uhdReadyRef), 0)
        assertEquals(listOf(ImageSizeOption.S8K), RequestBuilder.resolveUpscaleStages(uhdEff))

        val tinyEff = RequestBuilder.resolveEffectiveItemConfig(cfg8k, item, listOf(tinyRef), 0)
        assertEquals(
            listOf(ImageSizeOption.S1K, ImageSizeOption.S4K, ImageSizeOption.S8K),
            RequestBuilder.resolveUpscaleStages(tinyEff),
        )
    }

    @Test
    fun svgLayeringUpgradesMinimalThinkingAndOmitsTools() {
        val config = StudioConfig(
            taskMode = TaskMode.SVG_LAYERING,
            thinkingLevel = ThinkingLevelOption.MINIMAL,
            enableWebSearch = true,
        )
        val item = BatchQueueItem(id = "q3", index = 0, title = "SVG", prompt = "Swiss poster")
        val built = RequestBuilder.buildInteractionPayload(config, item, emptyList(), 0) { "" }

        assertNull(built.payload["tools"])
        val genCfg = built.payload["generation_config"]!!.jsonObject
        assertEquals("medium", genCfg["thinking_level"]!!.jsonPrimitive.content)
        assertEquals("svg_layering", genCfg["image_config"]!!.jsonObject["task"]!!.jsonPrimitive.content)
    }

    @Test
    fun hardMaskAttachesBaseImageAndMaskAnnotations() {
        val mask = MaskData(
            baseAssetId = sampleRef.id,
            maskFilePath = "/tmp/mask.png",
            width = 2048,
            height = 1152,
        )
        val config = StudioConfig(taskMode = TaskMode.HARD_MASK, imageSize = ImageSizeOption.S4K)
        val item = BatchQueueItem(
            id = "q4",
            index = 0,
            title = "MaskEdit",
            prompt = "Replace sky with aurora",
            mask = mask,
        )
        val built = RequestBuilder.buildInteractionPayload(config, item, listOf(sampleRef), 0) { path ->
            if (path.contains("mask")) "MASK_B64" else "BASE_B64"
        }

        val inputs = built.payload["input"]!!.jsonArray
        assertEquals(3, inputs.size)
        val baseAnn = inputs[0].jsonObject["annotations"]!!.jsonArray[0].jsonObject
        val maskAnn = inputs[1].jsonObject["annotations"]!!.jsonArray[0].jsonObject
        assertEquals("base_image", baseAnn["reference_type"]!!.jsonPrimitive.content)
        assertEquals("mask", maskAnn["reference_type"]!!.jsonPrimitive.content)
        assertEquals("text", inputs[2].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun asyncBatchEntryMatchesGenerateContentSchema() {
        val config = StudioConfig(
            taskMode = TaskMode.GENERATE,
            imageSize = ImageSizeOption.S8K,
            aspectRatio = AspectRatioOption.R21_9,
            background = BackgroundMode.OPAQUE,
            seed = 100L,
            autoIncrementSeed = true,
            enableImageSearch = true,
        )
        val item = BatchQueueItem(id = "abc", index = 2, title = "Wide", prompt = "Cinema horizon")
        val entry = RequestBuilder.buildAsyncBatchEntry(config, item, emptyList(), orderIndex = 2) { "" }

        assertEquals("003-abc", entry.key)
        val genCfg = entry.request["generationConfig"]!!.jsonObject
        assertEquals(102L, genCfg["seed"]!!.jsonPrimitive.content.toLong())
        val imgCfg = genCfg["imageConfig"]!!.jsonObject
        assertEquals("8K", imgCfg["imageSize"]!!.jsonPrimitive.content)
        assertEquals("21:9", imgCfg["aspectRatio"]!!.jsonPrimitive.content)
        assertEquals("OPAQUE", imgCfg["background"]!!.jsonPrimitive.content)
        val tools = entry.request["tools"] as JsonArray
        assertTrue(tools[0].jsonObject["googleSearch"] is JsonObject)
        assertFalse(RequestBuilder.validateBatchItem(config, item, emptyList(), 2).any { it.isError })
    }
}
