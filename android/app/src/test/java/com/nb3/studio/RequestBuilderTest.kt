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
    fun batchEntryEnforces8kTransparentPngRules() {
        val config = StudioConfig(
            model = "gemini-nano-banana-3",
            taskMode = TaskMode.TRANSPARENT,
            imageSize = ImageSizeOption.S8K,
            aspectRatio = AspectRatioOption.R16_9,
            mimeType = OutputMimeType.JPEG,
        )
        val item = BatchQueueItem(id = "q1", index = 0, title = "Alpha", prompt = "Floating brass watch")
        val entry = RequestBuilder.buildAsyncBatchEntry(config, item, emptyList(), 0) { "BASE64" }

        val imgCfg = entry.request["generationConfig"]!!.jsonObject["imageConfig"]!!.jsonObject
        assertEquals("8K", imgCfg["imageSize"]!!.jsonPrimitive.content)
        assertEquals("TRANSPARENT", imgCfg["background"]!!.jsonPrimitive.content)
        assertEquals("16:9", imgCfg["aspectRatio"]!!.jsonPrimitive.content)
    }

    @Test
    fun batchUpscaleOmitsPromptToolsAndAspectRatio() {
        val config = StudioConfig(
            taskMode = TaskMode.UPSCALE,
            imageSize = ImageSizeOption.S8K,
            aspectRatio = AspectRatioOption.R16_9,
            enableWebSearch = true,
            enableImageSearch = true,
        )
        val item = BatchQueueItem(id = "q2", index = 0, title = "Upscale", prompt = "Should be ignored")
        val entry = RequestBuilder.buildAsyncBatchEntry(config, item, listOf(sampleRef), 0) { "REF_B64" }

        val genCfg = entry.request["generationConfig"]!!.jsonObject
        val imgCfg = genCfg["imageConfig"]!!.jsonObject
        assertEquals("UPSCALE", imgCfg["task"]!!.jsonPrimitive.content)
        assertNull(imgCfg["aspectRatio"])
        assertNull(entry.request["tools"])
        val parts = entry.request["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertEquals(1, parts.size)
        assertTrue(parts[0].jsonObject["inlineData"] is JsonObject)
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
        val entry = RequestBuilder.buildAsyncBatchEntry(config, item, emptyList(), 0) { "" }

        assertNull(entry.request["tools"])
        val genCfg = entry.request["generationConfig"]!!.jsonObject
        assertEquals("MEDIUM", genCfg["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
        assertEquals("SVG_LAYERING", genCfg["imageConfig"]!!.jsonObject["task"]!!.jsonPrimitive.content)
    }

    @Test
    fun hardMaskAttachesBaseImageAndMaskInBatchEntry() {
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
        val entry = RequestBuilder.buildAsyncBatchEntry(config, item, listOf(sampleRef), 0) { path ->
            if (path.contains("mask")) "MASK_B64" else "BASE_B64"
        }

        val parts = entry.request["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertEquals(3, parts.size)
        assertEquals("BASE_B64", parts[0].jsonObject["inlineData"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("MASK_B64", parts[1].jsonObject["inlineData"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("Replace sky with aurora", parts[2].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun expandsMultiLineAndMatrixBatchDraftPrompts() {
        val draft = """
            # comment ignored
            Minimalist {cedar, stone} pavilion
            Obsidian glass tower at dusk
        """.trimIndent()
        val prompts = RequestBuilder.expandBatchDraftPrompts(draft)
        assertEquals(
            listOf(
                "Minimalist cedar pavilion",
                "Minimalist stone pavilion",
                "Obsidian glass tower at dusk",
            ),
            prompts,
        )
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
