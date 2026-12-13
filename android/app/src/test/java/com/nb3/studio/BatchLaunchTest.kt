package com.nb3.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import com.nb3.studio.engine.parseBatch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w400dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchLaunchTest {
    @Before
    fun controlAnimationFrames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    private val app get() = NB3Application.from(RuntimeEnvironment.getApplication())
    private val pending = parseBatch(Json.parseToJsonElement(
        """{"name":"batches/ab123","metadata":{"displayName":"test","state":"BATCH_STATE_PENDING"}}""",
    ).jsonObject).job

    @Test
    fun renderAfterSubmission() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            activity.get().drawFrame()
            runBlocking { app.repository.updateStateAndPersist { it.copy(asyncJobs = listOf(pending)) } }
            activity.get().drawFrame()
            assertEquals(pending, app.repository.state.value.asyncJobs.single())
        }
    }

    @Test
    fun launchWithRunningBatch() {
        val running = pending.copy(state = "BATCH_STATE_RUNNING")
        runBlocking { app.repository.updateStateAndPersist { it.copy(asyncJobs = listOf(running)) } }
        // Recreate the repository from disk before the activity obtains its ViewModel.
        app.onCreate()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            activity.get().drawFrame()
            assertEquals(running.copy(state = "JOB_STATE_RUNNING"), app.repository.state.value.asyncJobs.single())
        }
    }

    // Creating the composable alone doesn't exercise Android's shader validation.
    private fun MainActivity.drawFrame() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
        val root = window.decorView
        val frame = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        try {
            root.draw(Canvas(frame))
        } finally {
            frame.recycle()
        }
    }
}
