package com.nb3.studio

import com.nb3.studio.engine.BatchMonitor
import com.nb3.studio.engine.GeminiApiClient
import com.nb3.studio.engine.mergeBatchList
import com.nb3.studio.engine.needsCheck
import com.nb3.studio.engine.parseBatch
import com.nb3.studio.model.AsyncBatchJobRecord
import com.nb3.studio.model.BatchQueueItem
import com.nb3.studio.model.ImageSizeOption
import com.nb3.studio.model.StudioConfig
import com.nb3.studio.model.StudioPersistedState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO

class BatchMonitorTest {
    @get:Rule val folder = TemporaryFolder()
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private val item = """{"response":{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}}"""
    private val name = "batches/test"
    private val success = """{"name":"$name","done":true,"metadata":{"state":"BATCH_STATE_SUCCEEDED",
        "output":{"inlinedResponses":{"inlinedResponses":[$item]}}}}"""
    private val pending = AsyncBatchJobRecord(name, "test", "gemini-nano-banana-3", "BATCH_STATE_PENDING")
    private var state = StudioPersistedState(asyncJobs = listOf(pending))
    private val requests = mutableListOf<Request>()
    private val replies = ArrayDeque<Pair<Int, String>>()
    private var saves = 0
    private val postedBodies = mutableListOf<String>()
    private val client by lazy {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            req.body?.let { postedBodies += Buffer().apply { it.writeTo(this) }.readUtf8() }
            val (code, response) = replies.removeFirst()
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code)
                .message("fixture").body(response.toResponseBody()).build()
        }.build()
        GeminiApiClient(folder.root, http) { file ->
            val image = ImageIO.read(file)
            image.width to image.height
        }
    }
    private val monitor by lazy {
        BatchMonitor(client, { state }, { update ->
            // Simulate a process restart by using the persisted form after each change.
            state = Json.decodeFromString<StudioPersistedState>(Json.encodeToString(update(state)))
            state
        }) { output, _ ->
            saves++
            assertArrayEquals(Base64.getDecoder().decode(png), File(output.filePath).readBytes())
            "content://images/$saves"
        }
    }

    @Test fun submitsBatchAndImportsAlreadyFinishedAfterRefreshOnce() = runBlocking {
        replies.add(200 to """{"name":"$name","metadata":{"state":"BATCH_STATE_PENDING"}}""")
        val submitted = client.submitAsyncBatchJob(
            "key", "test", StudioConfig(),
            listOf(BatchQueueItem("abc", 0, "test", "a tree")), emptyList(),
        )
        assertTrue(submitted.needsCheck)
        val post = requests.single()
        assertEquals("POST", post.method)
        assertEquals("/v1beta/models/gemini-nano-banana-3:batchGenerateContent", post.url.encodedPath)
        val body = postedBodies.single()
        assertTrue(body.contains("\"input_config\""))
        assertTrue(body.contains("a tree"))
        state = state.copy(asyncJobs = listOf(submitted))
        replies.add(200 to """{"operations":[{"name":"$name","metadata":{"state":"BATCH_STATE_SUCCEEDED"}}]}""")
        monitor.refresh("key")
        assertTrue(state.asyncJobs.single().needsCheck)
        replies.add(200 to success)
        val counts = awaitAll(async { monitor.check("key", name) }, async { monitor.check("key", name, manual = true) })
        assertEquals(1, counts.sum())
        assertEquals(1, saves)
        assertEquals(3, requests.size)
        assertEquals(1, state.gallery.single().outputs.single().width)
        assertEquals("content://images/1", state.gallery.single().outputs.single().savedMediaStoreUri)
        assertFalse(state.asyncJobs.single().needsCheck)
    }

    @Test fun handlesReadFailureAndThenJsonlWithPartialError() = runBlocking {
        replies.add(503 to """{"error":{"message":"offline"}}""")
        assertEquals(0, monitor.check("key", name))
        assertTrue(state.asyncJobs.single().errorMessage!!.contains("offline"))
        assertTrue(state.asyncJobs.single().needsCheck)
        replies.add(200 to """{"name":"$name","metadata":{"state":"BATCH_STATE_RUNNING"}}""")
        monitor.check("key", name)
        assertEquals("JOB_STATE_RUNNING", state.asyncJobs.single().state)
        replies.add(200 to """{"name":"$name","state":"JOB_STATE_SUCCEEDED","dest":{"fileName":"files/out"}}""")
        replies.add(200 to "$item\n{\"key\":\"b\",\"error\":{\"message\":\"blocked\"}}\n")
        assertEquals(1, monitor.check("key", name))
        assertEquals("/download/v1beta/files/out:download", requests.last().url.encodedPath)
        assertTrue(state.asyncJobs.single().errorMessage!!.contains("blocked"))
        assertEquals(1, state.gallery.size)
    }

    @Test fun excludesErrorsExpiredAndEmptyImagesFromOutput() = runBlocking {
        val failed = parseBatch(Json.parseToJsonElement("""{"name":"$name","done":true,"error":{"message":"rejected"}}""").jsonObject).job
        assertEquals("JOB_STATE_FAILED", failed.state)
        assertFalse(failed.needsCheck)
        val expired = parseBatch(Json.parseToJsonElement("""{"name":"$name","done":true,"metadata":{"state":"BATCH_STATE_EXPIRED"},"error":{"message":"expired"}}""").jsonObject).job
        assertEquals("JOB_STATE_EXPIRED", expired.state)
        assertFalse(expired.needsCheck)
        replies.add(200 to """{"name":"$name","done":true,"response":{"inlinedResponses":[{"response":{"candidates":[{"finishReason":"SAFETY"}]}}]}}""")
        assertEquals(0, monitor.check("key", name))
        assertFalse(state.asyncJobs.single().importedToGallery)
        assertTrue(state.asyncJobs.single().errorMessage!!.contains("SAFETY"))
        assertFalse(state.asyncJobs.single().needsCheck)
        assertTrue(state.gallery.isEmpty())
    }

    @Test fun missingOutputStopsAutomaticallyAndCanBeRecoveredWithoutResubmission() = runBlocking {
        repeat(3) {
            replies.add(200 to """{"name":"$name","done":true,"metadata":{"state":"BATCH_STATE_SUCCEEDED"}}""")
            assertEquals(0, monitor.check("key", name))
        }
        val incomplete = state.asyncJobs.single()
        assertFalse(incomplete.importedToGallery)
        assertFalse(incomplete.needsCheck)
        assertTrue(incomplete.errorMessage!!.contains("結果"))
        replies.add(200 to success)
        assertEquals(1, monitor.check("key", name, manual = true))
        assertTrue(requests.all { it.method == "GET" })
    }

    @Test fun refreshFindsAnOlderJobWithoutAutomaticallyImportingUntrackedHistory() = runBlocking {
        replies.add(200 to """{"operations":[],"nextPageToken":"a+b"}""")
        replies.add(200 to """{"operations":[{"name":"batches/old","state":"BATCH_STATE_SUCCEEDED"}]}""")
        val refreshed = monitor.refresh("key")
        assertEquals("a+b", requests.last().url.queryParameter("pageToken"))
        assertEquals(2, refreshed.asyncJobs.size)
        assertFalse(refreshed.asyncJobs.first().needsCheck)
        assertTrue(refreshed.asyncJobs.last().needsCheck)
    }

    @Test fun freshInstallCanRetrieveAnExistingBatchWithoutPostingAgain() = runBlocking {
        state = StudioPersistedState()
        replies.add(200 to """{"operations":[{"name":"$name","metadata":{"state":"BATCH_STATE_SUCCEEDED"}}]}""")
        val job = monitor.refresh("key").asyncJobs.single()
        assertEquals(name, job.name)
        assertFalse(job.needsCheck)
        replies.add(200 to success)
        assertEquals(1, monitor.check("key", job.name, manual = true))
        assertEquals(0, monitor.check("key", job.name, manual = true))
        assertEquals(1, state.gallery.single().outputs.size)
        assertEquals(listOf("GET", "GET"), requests.map { it.method })
    }

    @Test fun stalePageCannotUndoImportOrDropPendingJobs() {
        val imported = pending.copy(name = "batches/b", state = "JOB_STATE_SUCCEEDED", importedToGallery = true)
        val result = mergeBatchList(listOf(imported, pending), listOf(imported.copy(importedToGallery = false)))
        assertEquals(listOf(imported, pending), result)
    }

    @Test fun secondStageFailureKeepsUsableIntermediateAndDoesNotResubmit() = runBlocking {
        state = state.copy(asyncJobs = listOf(pending.copy(imageSize = ImageSizeOption.S2K, chainedTargetSize = ImageSizeOption.S8K)))
        replies.add(200 to success)
        replies.add(400 to """{"error":{"message":"too small"}}""")
        assertEquals(1, monitor.check("key", name))
        assertTrue(File(state.gallery.single().outputs.single().filePath).exists())
        assertTrue(state.asyncJobs.single().errorMessage!!.contains("too small"))
        assertEquals(0, monitor.check("key", name))
        assertEquals(2, requests.size)
    }
}
