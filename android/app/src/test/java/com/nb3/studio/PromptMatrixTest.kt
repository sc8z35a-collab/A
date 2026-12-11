package com.nb3.studio

import com.nb3.studio.engine.PromptMatrix
import com.nb3.studio.model.AspectRatioOption
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.LabelEntry
import com.nb3.studio.model.TaskMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptMatrixTest {

    @Test
    fun expandsCartesianMatrixWithCommasAndJapaneseSeparators() {
        val result = PromptMatrix.expand("Minimalist {cedar、stone} pavilion at {dawn, dusk}")
        assertEquals(4, result.totalCombinations)
        assertFalse(result.truncated)
        assertEquals(
            listOf(
                "Minimalist cedar pavilion at dawn",
                "Minimalist cedar pavilion at dusk",
                "Minimalist stone pavilion at dawn",
                "Minimalist stone pavilion at dusk",
            ),
            result.prompts,
        )
    }

    @Test
    fun capsLargeMatrixAtMaxCombinations() {
        val result = PromptMatrix.expand("{a,b,c,d,e} {1,2,3,4,5}", maxCombinations = 10)
        assertEquals(25, result.totalCombinations)
        assertTrue(result.truncated)
        assertEquals(10, result.prompts.size)
    }

    @Test
    fun parsesJsonlAndTitleShorthandBulkPrompts() {
        val jsonl = """
            {"key":"shot-01","prompt":"8K Kyoto temple","image_size":"8K","aspect_ratio":"16:9","task_mode":"generate","seed":42}
            {"key":"shot-02","prompt":"Glass vase","task_mode":"transparent"}
        """.trimIndent()
        val parsed = PromptMatrix.parseBulkPrompts(jsonl)
        assertEquals(2, parsed.size)
        assertEquals("shot-01", parsed[0].title)
        assertEquals(ImageSizeOption.S8K, parsed[0].imageSize)
        assertEquals(AspectRatioOption.R16_9, parsed[0].aspectRatio)
        assertEquals(42L, parsed[0].seed)
        assertEquals(TaskMode.TRANSPARENT, parsed[1].taskMode)

        val plain = PromptMatrix.parseBulkPrompts("Hero :: Architectural concrete villa\nPlain prompt")
        assertEquals(2, plain.size)
        assertEquals("Hero", plain[0].title)
        assertEquals("Architectural concrete villa", plain[0].prompt)
        assertEquals("Shot 02", plain[1].title)
    }

    @Test
    fun sanitizesCustomLabelsPerApiRules() {
        val clean = PromptMatrix.sanitizeLabels(
            listOf(
                LabelEntry("Project Name!", "NB3 8K"),
                LabelEntry("123invalid", "ignored"),
            ),
        )
        assertEquals(mapOf("project_name_" to "nb3_8k"), clean)
    }
}
