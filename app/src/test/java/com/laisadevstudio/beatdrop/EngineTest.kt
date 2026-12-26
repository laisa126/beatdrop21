package com.laisadevstudio.beatdrop

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.playback.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** The real engine and ExoPlayer, playing generated WAV files. Only the audio hardware is simulated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [SteadyAudioTrack::class])
class EngineTest {
    @get:Rule val codecs = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private val app get() = ApplicationProvider.getApplicationContext<BeatDropApp>()
    private val g get() = app.graph
    private val e get() = g.engine

    private fun wav(name: String, seconds: Double, hz: Double): File {
        val rate = 44100; val n = (seconds * rate).toInt(); val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(n * 4)
        for (i in 0 until n) { val v = (sin(2 * PI * hz * i / rate) * 9000).toInt().toShort(); b.putShort(v); b.putShort(v) }
        return File(app.cacheDir, "$name.wav").apply { writeBytes(b.array()) }
    }
    private fun song(i: Int, seconds: Double = 6.0, artist: String = "Artist $i", genre: String? = null, bpm: Int = 0) = Track("local:$i", "Song $i", artist, Source.LOCAL, localUri = "file://" + wav("s$i", seconds, 220.0 + 40 * i).path, durationMs = (seconds * 1000).toLong(), genre = genre, bpm = bpm)
    private fun songs(n: Int, seconds: Double = 6.0) = (1..n).map { song(it, seconds) }
    /** Lets [ms] of simulated time pass. */
    private fun pump(ms: Long, until: () -> Boolean = { false }): Boolean { repeat((ms / 8).toInt()) { if (until()) return true; Thread.sleep(2); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(8)) }; return until() }
    private fun order() = e.queue.value.map { it.track.key.removePrefix("local:").toInt() }
    private fun titles() = e.state.value.track?.title
    /** Reads the actual spare deck rather than trusting the DJ label or a queue mirror. */
    private fun preloadedKey(): String? {
        val field = PlayerEngine::class.java.getDeclaredField("spare").apply { isAccessible = true }
        val deck = field.get(e) ?: return null
        val player = deck.javaClass.getDeclaredMethod("getPlayer").apply { isAccessible = true }.invoke(deck) as androidx.media3.exoplayer.ExoPlayer
        if (player.mediaItemCount == 0) return null
        return (player.getMediaItemAt(0).localConfiguration?.tag as? QueueItem)?.track?.key
    }

    @Before fun ready() { g.settings.update { it.copy(autoplay = false, fadeOnPause = false) }; pump(600) }
    @After fun done() { e.clear(); pump(100) }

    @Test fun `plays, advances through the queue and stops at the end`() {
        e.play(songs(2, 3.0), 0, "Test"); assertTrue(pump(5000) { e.state.value.playing && !e.state.value.buffering })
        assertEquals("Song 1", titles()); assertTrue("position moves", pump(5000) { e.position() > 500 }); assertEquals(3000, e.state.value.durationMs)
        assertTrue("second song follows", pump(9000) { titles() == "Song 2" }); assertTrue("stops at the end", pump(9000) { !e.state.value.playing })
    }

    @Test fun `seek, next, previous`() {
        e.play(songs(3), 0); pump(3000) { e.state.value.durationMs > 0 }; e.seek(4000); pump(300); assertTrue(e.position() in 3900..5900)
        e.previous(); pump(200); assertEquals("Song 1", titles()); assertTrue(e.position() < 1500)
        e.next(); pump(200); assertEquals("Song 2", titles()); e.previous(); pump(200); assertEquals("Song 1", titles())
    }

    @Test fun `play next and add to queue land where they should`() {
        e.play(songs(3), 0); pump(300); e.playNext(listOf(song(8))); e.addToQueue(listOf(song(9))); pump(200); assertEquals(listOf(1, 8, 2, 3, 9), order())
        e.next(); pump(300); assertEquals("Song 8", titles())
    }

    @Test fun `moving and removing keeps the playing song`() {
        e.play(songs(5), 2); pump(300); assertEquals("Song 3", titles()); e.move(4, 0); pump(100); assertEquals(listOf(5, 1, 2, 3, 4), order()); assertEquals("Song 3", titles()); assertEquals(3, e.state.value.index)
        e.removeAt(0); pump(100); assertEquals(listOf(1, 2, 3, 4), order()); assertEquals("Song 3", titles()); e.clearUpcoming(); pump(100); assertEquals(listOf(1, 2, 3), order())
    }

    @Test fun `shuffle reorders what comes next and off restores the order`() {
        e.play(songs(12, 1.5), 4); pump(300); e.setShuffle(true); pump(150); assertEquals("Song 5", titles()); assertEquals(5, order().first()); assertNotEquals((1..12).toList(), order().sorted().let { order() }); assertEquals((1..12).toList(), order().sorted())
        e.setShuffle(false); pump(150); assertEquals((1..12).toList(), order()); assertEquals("Song 5", titles()); assertEquals(4, e.state.value.index)
    }

    @Test fun `repeat one and repeat all`() {
        e.play(songs(2, 1.5), 1); pump(200); e.setRepeat(Repeat.ALL); assertTrue(pump(9000) { titles() == "Song 1" }); e.setRepeat(Repeat.ONE); var wraps = 0; var last = 0L
        pump(4000) { val p = e.position(); if (p < last - 500) wraps++; last = p; wraps >= 1 }; assertTrue(wraps >= 1); assertEquals("Song 1", titles())
    }

    @Test fun `queue, position and repeat survive a restart`() {
        e.play(songs(4), 1, "My list"); pump(3000) { e.state.value.durationMs > 0 }; e.seek(3000); e.setRepeat(Repeat.ALL); pump(300); e.pause(); pump(900)
        g.sources.cache.release(); val again = Graph(app); val f = again.engine; assertTrue(pump(4000) { f.queue.value.size == 4 }); assertEquals("Song 2", f.state.value.track?.title); assertFalse("never starts by itself", f.state.value.playing); assertEquals(Repeat.ALL, f.state.value.repeat); assertTrue("at ${f.position()}", f.position() in 2900..5000); assertEquals("My list", f.state.value.context)
        again.engine.clear()
    }

    @Test fun `crossfade overlaps both songs and hands over once`() {
        g.settings.update { it.copy(crossfadeSec = 2) }; var handovers = 0; e.onPlayerChanged = { handovers++ }; e.play(songs(3, 8.0), 0); pump(3000) { e.position() > 100 }; e.seek(5000)
        assertTrue(pump(9000) { titles() == "Song 2" }); assertEquals(1, handovers); assertTrue("new song fades in, volume ${e.player.volume}", e.player.volume < 0.9f); pump(3500); assertEquals(1f, e.player.volume, 0.01f); assertEquals(listOf(1, 2, 3), order()); assertEquals("Song 2", titles()); assertTrue(e.state.value.playing)
    }

    @Test fun `sleep timer pauses at the end of the song`() {
        e.play(songs(3, 2.0), 0); pump(1000) { e.position() > 100 }; e.sleepAtEnd(); assertTrue(pump(9000) { !e.state.value.playing }); assertNull(e.sleep.value); pump(200); e.play(); assertTrue(pump(5000) { titles() == "Song 2" })
    }

    @Test fun `a missing file is skipped`() {
        val bad = song(2).copy(localUri = "file:///nowhere/gone.wav"); e.play(listOf(song(1, 1.5), bad, song(3)), 0); assertTrue("now ${titles()}", pump(12000) { titles() == "Song 3" && e.state.value.playing })
    }

    @Test fun `listening is counted after enough was heard`() {
        val s = songs(1, 40.0); e.play(s, 0); assertTrue(pump(40000) { e.position() > 32000 }); e.pause(); assertTrue(pump(3000) { kotlinx.coroutines.runBlocking { g.library.dao.track("local:1")!!.playCount == 1 } }); assertEquals(1, kotlinx.coroutines.runBlocking { g.library.dao.allPlays().size })
    }

    @Test fun `smart order separates the same artist`() {
        e.play(listOf(song(1, artist = "A", bpm = 120), song(2, artist = "A", bpm = 121), song(3, artist = "B", bpm = 122), song(4, artist = "A", bpm = 123), song(5, artist = "C", bpm = 124)), 0); pump(300); assertTrue(e.smartOrder()); pump(200); val a = e.queue.value.map { it.track.artist }; assertEquals("A", a[0]); assertNotEquals(a[0], a[1]); assertEquals(5, a.size)
    }

    @Test fun `DJ next and preload follow reorder and removal`() {
        g.settings.update { it.copy(autoplay = false, fadeOnPause = false, djAutoMix = false, djSmartQueue = false) }
        e.play(songs(4, 8.0).mapIndexed { i, t -> t.copy(bpm = 120 + i) }, 0)
        assertTrue(pump(1000) { e.state.value.playing && !e.state.value.buffering })
        e.enterDjMode(); pump(500)
        assertEquals("local:2", e.dj.value.next?.key)
        assertEquals("local:2", preloadedKey())
        e.move(2, 1); pump(500)
        assertEquals(listOf(1, 3, 2, 4), order())
        assertEquals("local:3", e.dj.value.next?.key)
        assertEquals("local:3", preloadedKey())
        e.removeAt(1); pump(500)
        assertEquals(listOf(1, 2, 4), order())
        assertEquals("local:2", e.dj.value.next?.key)
        assertEquals("local:2", preloadedKey())
        e.clearUpcoming(); pump(500)
        assertNull(e.dj.value.next)
        assertNull(preloadedKey())
    }

    @Test fun `DJ AutoMix uses the edited next queue item`() {
        g.settings.update { it.copy(autoplay = false, fadeOnPause = false, djAutoMix = true, djBeatSync = true, djSmartQueue = false, djMinimumPlayMs = 0) }
        e.setDjCrossfadeSec(2)
        e.play(songs(3, 8.0).mapIndexed { i, t -> t.copy(bpm = 128 + i * 2) }, 0)
        assertTrue(pump(1000) { e.state.value.playing && !e.state.value.buffering })
        e.enterDjMode(); e.removeAt(1); pump(300)
        assertEquals(listOf(1, 3), order())
        assertEquals("local:3", e.dj.value.next?.key)
        var handovers = 0; e.onPlayerChanged = { handovers++ }
        e.seek(5000)
        assertTrue("edited next song should take over", pump(12000) { titles() == "Song 3" })
        assertEquals(1, handovers)
        assertEquals(listOf(1, 3), order())
        assertEquals("Song 3", titles())
    }

    @Test fun `ordinary smart order preserves non-DJ contents after edits`() {
        g.settings.update { it.copy(autoplay = false, fadeOnPause = false, stripPreviews = false, djSmartQueue = false) }
        val tracks = listOf(
            song(1, 8.0, bpm = 120),
            song(2, 8.0, bpm = 121).copy(source = Source.PODCAST),
            song(3, 8.0, bpm = 122).copy(source = Source.DEEZER, access = Access.PREVIEW),
            song(4, 8.0, bpm = 123),
        )
        e.play(tracks, 0); pump(500)
        val originalKeys = e.queue.value.map { it.track.key }.toSet()
        assertEquals(tracks.map { it.key }.toSet(), originalKeys)
        assertTrue(e.smartOrder()); pump(300)
        assertEquals(originalKeys, e.queue.value.map { it.track.key }.toSet())
        assertEquals("Song 1", titles())
        e.move(3, 1); pump(300)
        val movedKeys = e.queue.value.map { it.track.key }.toSet()
        assertTrue(e.smartOrder()); pump(300)
        assertEquals(movedKeys, e.queue.value.map { it.track.key }.toSet())
        e.removeAt(1); pump(300)
        val remainingKeys = e.queue.value.map { it.track.key }.toSet()
        assertTrue(e.smartOrder()); pump(300)
        assertEquals(remainingKeys, e.queue.value.map { it.track.key }.toSet())
    }

    /** What the notification, lock screen, Bluetooth and headset buttons do: talk to the media session, not to the app. */
    @Test fun `media session shows the song and its buttons drive the engine`() {
        val service = org.robolectric.Robolectric.buildService(PlaybackService::class.java).create().get()
        val session = PlaybackService::class.java.getDeclaredField("session").apply { isAccessible = true }.get(service) as androidx.media3.session.MediaSession
        val f = androidx.media3.session.MediaController.Builder(app, session.token).buildAsync(); assertTrue(pump(4000) { f.isDone }); val c = f.get()
        e.play(songs(3, 20.0), 0, "Test"); assertTrue(pump(5000) { c.isPlaying }); assertEquals("Song 1", c.mediaMetadata.title.toString()); assertEquals("Artist 1", c.mediaMetadata.artist.toString()); assertEquals(3, c.mediaItemCount)
        c.pause(); assertTrue(pump(2000) { !e.state.value.playing }); c.play(); assertTrue(pump(2000) { e.state.value.playing })
        c.seekToNext(); assertTrue(pump(3000) { titles() == "Song 2" && c.mediaMetadata.title.toString() == "Song 2" }); c.seekTo(9000); assertTrue(pump(2000) { e.position() > 8900 }); c.seekToPrevious(); pump(300); c.seekToPrevious(); assertTrue(pump(2000) { titles() == "Song 1" })
        val like = androidx.media3.session.SessionCommand("beatdrop.LIKE", android.os.Bundle.EMPTY); c.sendCustomCommand(like, android.os.Bundle.EMPTY); assertTrue(pump(4000) { "local:1" in g.library.likedKeys.value }); c.release(); service.onDestroy()
    }
}
