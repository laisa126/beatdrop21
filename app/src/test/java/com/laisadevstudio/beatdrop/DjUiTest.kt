package com.laisadevstudio.beatdrop

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.laisadevstudio.beatdrop.core.Source
import com.laisadevstudio.beatdrop.core.Track
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Offline smoke test for the Library-launched DJ page and its live queue state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], shadows = [SteadyAudioTrack::class], qualifiers = "en-rKE-w411dp-h891dp-night-420dpi")
class DjUiTest {
    @get:org.junit.Rule(order = 0) val setup = object : org.junit.rules.ExternalResource() {
        override fun before() {
            shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
                .declareActionUnbindable("androidx.media3.session.MediaSessionService")
        }
    }
    @get:org.junit.Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    @get:org.junit.Rule(order = 2) val codecs = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private val app get() = ApplicationProvider.getApplicationContext<BeatDropApp>()
    private val g get() = app.graph

    @Before fun setup() {
        rule.mainClock.autoAdvance = false
        g.settings.update { it.copy(onboarded = true, scanOnStart = false, autoplay = false, fadeOnPause = false, djAutoMix = true, djBeatSync = true, djSmartQueue = false) }
    }

    private fun pump(ms: Long, until: () -> Boolean = { false }): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (until()) return true
            Thread.sleep(12)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(32))
            rule.mainClock.advanceTimeBy(32)
        }
        return until()
    }

    private fun wav(): File {
        val rate = 44100; val frames = rate / 2
        val bytes = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36 + frames * 4).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(frames * 4)
        repeat(frames) { bytes.putShort(0).putShort(0) }
        return File(app.cacheDir, "dj-ui.wav").apply { writeBytes(bytes.array()) }
    }

    @Test fun `DJ page opens from Library and follows queue reorder`() {
        val file = wav()
        val tracks = (1..3).map { i ->
            Track("local:ui:$i", "DJ Song $i", "DJ Artist", Source.LOCAL,
                localUri = "file://${file.path}", durationMs = 4000, bpm = 120 + i)
        }
        rule.runOnUiThread { g.engine.play(tracks, 0); g.engine.pause() }
        pump(1500)
        rule.runOnUiThread { MainActivityAccess.app(rule.activity)!!.go("library") }
        pump(1200)
        rule.onNodeWithContentDescription("DJ mode").performClick()
        org.junit.Assert.assertTrue("DJ page did not receive queue state", pump(2500) { g.engine.dj.value.active && g.engine.dj.value.next?.key == "local:ui:2" })
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onNodeWithText("DJ mode").assertIsDisplayed()
        rule.onNodeWithText("DECK A").assertIsDisplayed()
        rule.onNodeWithText("DECK B").assertIsDisplayed()
        rule.onNodeWithText("DJ Song 2").assertExists()

        rule.runOnUiThread { g.engine.move(2, 1) }
        pump(600)
        org.junit.Assert.assertEquals("local:ui:3", g.engine.dj.value.next?.key)
        rule.onNodeWithText("DJ Song 3").assertExists()
        rule.runOnUiThread { g.engine.clear() }
    }
}
