package com.laisadevstudio.beatdrop

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.MediaStore.Audio.Media as M
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.test.core.app.ApplicationProvider
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.playback.DspProcessor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [SteadyAudioTrack::class])
class DataTest {
    private val app get() = ApplicationProvider.getApplicationContext<BeatDropApp>()
    private val g get() = app.graph
    private fun wait(ms: Long = 8000, f: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (f()) return true; Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }; return f() }
    private fun t(i: Int, title: String = "Song $i", artist: String = "Artist", access: Access = Access.FULL, pop: Long = 0, source: Source = Source.AUDIUS, dur: Long = 200_000, genre: String? = null, bpm: Int = 0) = Track("${source.name.lowercase()}:$i", title, artist, source, access = access, popularity = pop, durationMs = dur, genre = genre, bpm = bpm)

    // Lyrics ---------------------------------------------------------------------------------------------

    @Test fun `lrc with repeated stamps, offset and word timing`() {
        val l = Lrc.parse("[ar:Someone]\n[offset:+500]\n[00:10.00][00:30.5]Again and again\n[00:20.250]Once\n[01:02.03]<01:02.03>One <01:02.50>by <01:03.00>one\nno stamp")
        assertEquals(listOf(9500L, 19750L, 30000L, 61530L), l.map { it.startMs }); assertEquals("Again and again", l[2].text); assertEquals("One by one", l[3].text); assertEquals(3, l[3].words.size); assertEquals(19750L, l[0].endMs)
    }
    @Test fun `plain text is never reported as synced`() { assertTrue(Lrc.parse("First line\nSecond line").isEmpty()); runBlocking { assertFalse(g.lyrics.import("x:1", "First line\nSecond line").synced); assertTrue(g.lyrics.import("x:2", "[00:01.00]First").synced) } }
    @Test fun `lyricsfile word timings`() {
        val l = Lrc.parseLyricsFile("version: '1.0'\nmetadata:\n  title: Test\nlines:\n- text: Rain on the roof\n  start_ms: 1000\n  end_ms: 2500\n  words:\n  - text: 'Rain '\n    start_ms: 1000\n  - text: 'on '\n    start_ms: 1400\n  - text: 'the '\n    start_ms: 1600\n  - text: roof\n    start_ms: 1900\n- text: 'it''s \"fine\"'\n  start_ms: 3000\nplain: |\n  - text: not a line\n")
        assertEquals(2, l.size); assertEquals("Rain on the roof", l[0].words.joinToString("") { it.text }); assertEquals("it's \"fine\"", l[1].text); assertEquals(9000L, l[1].endMs)
    }

    // Search ---------------------------------------------------------------------------------------------

    @Test fun `typos still find the artist`() {
        val names = listOf("Burna Boy", "Asake", "Wizkid", "Sauti Sol", "Beyoncé"); assertEquals("Burna Boy", Fuzzy.correct("bruna boy", names)); assertEquals("Sauti Sol", Fuzzy.correct("sauti sole", names)); assertNull("already right", Fuzzy.correct("asake", names)); assertNull("nothing close", Fuzzy.correct("metallica", names)); assertEquals("beyonce", "Beyoncé".norm()); assertTrue(Fuzzy.score("wizkd", "Wizkid") > 0.6)
    }
    @Test fun `a famous near match beats an unknown exact one`() { val h = Catalog.rank("burna boi", Hits(artists = listOf(Artist("deezer:1", "Burna Boi", Source.DEEZER, fans = 40), Artist("deezer:2", "Burna Boy", Source.DEEZER, fans = 6_000_000))), Kind.TOP); assertEquals("Burna Boy", h.artists.first().name) }
    @Test fun `the full song replaces a preview of the same recording`() { val h = Catalog.rank("last last", Hits(tracks = listOf(t(1, "Last Last", "Burna Boy", Access.PREVIEW, 900_000, Source.DEEZER), t(2, "Last Last", "Burna Boy", Access.FULL, 10))), Kind.TOP); assertEquals(1, h.tracks.size); assertEquals(Access.FULL, h.tracks[0].access) }

    // Library --------------------------------------------------------------------------------------------

    @Test fun `playlist editing`() = runBlocking {
        val l = g.library; val id = l.createPlaylist("  Road trip ", listOf(t(1), t(2), t(3))); assertEquals("duplicates are left out", 1, l.addTo(id, listOf(t(2), t(4)))); val e = l.dao.entries(id).first(); assertEquals("Road trip", l.dao.playlistNow(id)!!.name)
        l.reorder(id, e.map { it.itemId }.reversed()); assertEquals(listOf(4, 3, 2, 1), l.dao.items(id).map { it.trackKey.substringAfter(':').toInt() })
        val gone = l.dao.items(id)[1]; l.removeItem(id, gone.id); l.restoreItem(id, gone.trackKey, gone.position); assertEquals(listOf(4, 3, 2, 1), l.dao.items(id).map { it.trackKey.substringAfter(':').toInt() })
        val copy = l.duplicate(id); assertEquals(4, l.dao.items(copy).size); l.deletePlaylist(id); assertNull(l.dao.playlistNow(id)); assertEquals(4, l.dao.items(copy).size)
    }
    @Test fun `smart playlists follow their rule`() = runBlocking {
        val l = g.library; l.addToLibrary(listOf(t(1, genre = "House", bpm = 128, dur = 100_000), t(2, genre = "Jazz", bpm = 90), t(3, genre = "Deep House", bpm = 122))); l.setLiked(t(2), true); val all = l.dao.libraryNow()
        fun r(k: SmartRule.Kind, v: String = "") = l.applyRule(SmartRule(k, v), all, setOf("audius:3")).map { it.key.substringAfter(':').toInt() }.sorted()
        assertEquals(listOf(1, 3), r(SmartRule.Kind.GENRE, "house")); assertEquals(listOf(2), r(SmartRule.Kind.FAVORITES)); assertEquals(listOf(1, 3), r(SmartRule.Kind.BPM_ABOVE, "120")); assertEquals(listOf(1), r(SmartRule.Kind.SHORT)); assertEquals(listOf(3), r(SmartRule.Kind.DOWNLOADED)); assertEquals(listOf(1, 2, 3), r(SmartRule.Kind.NEVER_PLAYED))
    }
    @Test fun `edits survive a refresh from the source`() = runBlocking { val l = g.library; l.remember(listOf(t(1))); l.edit("audius:1") { it.copy(title = "My title") }; l.remember(listOf(t(1, "Server title"))); assertEquals("My title", l.dao.track("audius:1")!!.title) }

    @Test fun `backup and restore`() = runBlocking {
        val l = g.library; l.setLiked(t(1), true); l.recordPlay(t(2), 90_000); l.createPlaylist("Mix", listOf(t(1), t(3))); l.createPlaylist("Smart", smart = SmartRule(SmartRule.Kind.FAVORITES)); g.settings.update { it.copy(crossfadeSec = 5) }
        val f = File(app.cacheDir, "b.json"); val uri = Uri.fromFile(f); assertEquals(3, g.backup.export(uri)); l.clearHistory(); l.dao.playlistsNow().forEach { l.deletePlaylist(it.id) }; l.dao.deleteTracks(listOf("audius:1", "audius:2", "audius:3")); g.settings.update { it.copy(crossfadeSec = 0) }
        val text = f.readText(); g.backup.restore(text); g.backup.restore(text) // twice must not duplicate
        assertTrue(l.dao.track("audius:1")!!.liked); assertEquals(1, l.dao.track("audius:2")!!.playCount); assertEquals(1, l.dao.allPlays().size); assertEquals(2, l.dao.playlistsNow().size); assertEquals(5, g.settings.now.crossfadeSec); val mix = l.dao.playlistsNow().first { it.name == "Mix" }; assertEquals(2, l.dao.items(mix.id).size); assertNotNull(l.rule(l.dao.playlistsNow().first { it.name == "Smart" }))
        assertThrows(java.io.IOException::class.java) { runBlocking { g.backup.restore("{\"a\":1}") } }; Unit
    }
    @Test fun `m3u import matches songs on the device`() = runBlocking {
        g.library.addToLibrary(listOf(t(1, "Water", "Tyla"), t(2, "Suzanna", "Sauti Sol"))); assertTrue(wait { g.library.rows.value.size == 2 })
        val (id, msg) = g.backup.importPlaylist("#EXTM3U\n#PLAYLIST:Party\n#EXTINF:200,Sauti Sol - Suzanna\nC:\\Music\\suzanna.mp3\n/storage/Tyla - Water.mp3\n/x/Nobody - Nothing.mp3\n", "x"); assertEquals("Party", g.library.dao.playlistNow(id)!!.name); assertEquals(listOf("audius:2", "audius:1"), g.library.dao.items(id).map { it.trackKey }); assertTrue(msg, "1 not found" in msg)
    }

    // Downloads -----------------------------------------------------------------------------------------

    private val song = ByteArray(600_000) { (it * 31).toByte() }.also { "ID3".toByteArray().copyInto(it) }
    private fun server(f: (RecordedRequest) -> MockResponse) = MockWebServer().apply { dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = f(request) }; start() }
    private fun dl(url: String) = Track("audius:dl", "Song", "Artist", Source.AUDIUS, downloadUrl = url, durationMs = 1000)
    private fun state() = g.downloads.all.value["audius:dl"]

    @Test fun `a download resumes where the connection broke`() {
        Harness.online(true); val ranges = java.util.Collections.synchronizedList(ArrayList<String?>())
        val s = server { r -> val from = r.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt(); ranges += r.getHeader("Range"); if (from == null) MockResponse().setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(song)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) else MockResponse().setResponseCode(206).setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(song, from, song.size - from)) }
        assertEquals(1, g.downloads.enqueue(listOf(dl(s.url("/a").toString())))); assertTrue("state ${state()}", wait(15000) { state()?.state == DlState.DONE })
        val f = g.downloads.file("audius:dl")!!; assertArrayEquals(song, f.readBytes()); assertEquals("mp3", f.extension); assertTrue(ranges.toString(), ranges.size >= 2 && ranges.last() != null); assertTrue(g.offline(dl(""))); assertEquals(0, g.downloads.enqueue(listOf(dl("x")))); s.shutdown()
        g.downloads.remove("audius:dl"); assertTrue(wait { state() == null && !f.exists() })
    }
    @Test fun `an error page is never saved as a song`() { Harness.online(true); val s = server { MockResponse().setHeader("Content-Type", "audio/mpeg").setBody("<html><body>Sorry, this is not a song at all</body></html>") }; g.downloads.enqueue(listOf(dl(s.url("/a").toString()))); assertTrue(wait(12000) { state()?.state == DlState.FAILED }); assertTrue(state()!!.error!!, "not playable" in state()!!.error!!); assertNull(g.downloads.file("audius:dl")); s.shutdown() }
    @Test fun `a refused download says so`() { Harness.online(true); val s = server { MockResponse().setResponseCode(403) }; g.downloads.enqueue(listOf(dl(s.url("/a").toString()))); assertTrue(wait { state()?.state == DlState.FAILED }); assertTrue("artist" in state()!!.error!!); s.shutdown() }
    @Test fun `pause keeps the part and resume finishes it`() {
        Harness.online(true); val s = server { r -> val from = r.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0; MockResponse().setResponseCode(if (from > 0) 206 else 200).setBody(Buffer().write(song, from, song.size - from)).apply { if (from == 0) throttleBody(40_000, 200, java.util.concurrent.TimeUnit.MILLISECONDS) } }
        g.downloads.enqueue(listOf(dl(s.url("/a").toString()))); assertTrue(wait { (g.downloads.live.value["audius:dl"]?.first ?: 0) > 60_000 }); g.downloads.pause("audius:dl"); assertTrue(wait { state()?.state == DlState.PAUSED }); val had = state()!!.bytes; assertTrue("$had", had in 60_000..599_999); g.downloads.resume("audius:dl"); assertTrue(wait { state()?.state == DlState.DONE }); assertArrayEquals(song, g.downloads.file("audius:dl")!!.readBytes()); s.shutdown()
    }
    @Test fun `offline downloads wait and start by themselves`() { Harness.online(false); val s = server { MockResponse().setBody(Buffer().write(song)) }; g.downloads.enqueue(listOf(dl(s.url("/a").toString()))); assertTrue(wait { g.downloads.waiting.value != null }); assertEquals(DlState.QUEUED, state()!!.state); Harness.online(true); assertTrue(wait { state()?.state == DlState.DONE }); s.shutdown() }
    @Test fun `previews can never be downloaded`() { assertFalse(t(1, access = Access.PREVIEW, source = Source.DEEZER).copy(downloadUrl = "https://x").canDownload); assertEquals(0, g.downloads.enqueue(listOf(t(1, access = Access.PREVIEW, source = Source.DEEZER).copy(downloadUrl = "https://x")))) }

    // Device scan ----------------------------------------------------------------------------------------

    class Media : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor = MatrixCursor(p).apply { rows.forEach { r -> addRow(p!!.map { r[it] }) } }
        override fun getType(u: Uri): String? = null; override fun insert(u: Uri, v: ContentValues?): Uri? = null; override fun delete(u: Uri, s: String?, a: Array<String>?) = 0; override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
        companion object { var rows = listOf<Map<String, Any?>>() }
    }
    private fun file(id: Long, name: String, title: String?, artist: String?, dur: Long = 180_000, folder: String = "Music", size: Long = 5_000_000) = mapOf(M._ID to id, M.TITLE to (title ?: name.substringBeforeLast('.')), M.ARTIST to (artist ?: "<unknown>"), M.ALBUM to "Album", M.DURATION to dur, M.TRACK to 1003, M.YEAR to 2020, M.SIZE to size, M.DATE_ADDED to 1_700_000_000L, M.DATE_MODIFIED to 1L, M.DISPLAY_NAME to name, M.DATA to "/storage/emulated/0/$folder/$name", M.GENRE to "Pop")

    @Test fun `scan reads tags, hides duplicates and clips, and respects folders`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_AUDIO); Robolectric.setupContentProvider(Media::class.java, "media")
        Media.rows = listOf(file(1, "a.mp3", "Water", "Tyla"), file(2, "copy.flac", "Water", "Tyla", 180_500, "Backup", 30_000_000), file(3, "07 - Sauti Sol - Suzanna.mp3".removePrefix("07 - "), null, null), file(4, "ding.mp3", "Ding", "X", 3000), file(5, "voice.m4a", "Memo", "Me", folder = "Recordings"))
        fun rows() = runBlocking { g.library.dao.libraryNow() }
        g.scanner.scan(); assertTrue(wait { !g.scanner.status.value.running && g.scanner.status.value.at > 0 }); assertNull(g.scanner.status.value.error)
        assertEquals(setOf("Water", "Suzanna", "Memo"), rows().map { it.title }.toSet()); assertEquals("local:2", rows().first { it.title == "Water" }.key); val s = rows().first { it.title == "Suzanna" }; assertEquals("Sauti Sol", s.artist); assertEquals(3, s.track.trackNo); assertEquals(1, g.scanner.status.value.duplicates); assertEquals(3, g.scanner.status.value.folders.size)
        val first = g.scanner.status.value.at; g.settings.update { it.copy(excludedFolders = setOf("/storage/emulated/0/Recordings")) }; Thread.sleep(5); g.scanner.scan(); assertTrue(wait { g.scanner.status.value.at > first && !g.scanner.status.value.running }); assertEquals(2, rows().size)
    }

    // Sound ----------------------------------------------------------------------------------------------

    private fun run(p: EqPrefs, hz: Double, amp: Double = 0.2, left: Double = 1.0): Pair<Double, Double> {
        val d = DspProcessor(); d.set(p); d.configure(AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_16BIT)); d.flush(); val n = 44100; val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()); for (i in 0 until n) { val v = sin(2 * PI * hz * i / 44100) * amp * 32767; b.putShort((v * left).toInt().toShort()); b.putShort(v.toInt().toShort()) }; b.flip(); d.queueInput(b); val o = d.output.asShortBuffer(); var l = 0.0; var r = 0.0; for (i in 0 until n) { val x = o.get(i * 2) / 32768.0; val y = o.get(i * 2 + 1) / 32768.0; if (i > n / 2) { l = max(l, abs(x)); r = max(r, abs(y)) } }; return l to r
    }
    private fun db(a: Double, b: Double) = 20 * log10(a / b)
    @Test fun `equalizer changes the band it says`() {
        val flat = EqPrefs(enabled = true); val base = run(flat, 1000.0).first; assertEquals(0.2, base, 0.005); val cut = flat.copy(bands = List(10) { if (it == 5) -12f else 0f }); assertEquals(-12.0, db(run(cut, 1000.0).first, base), 0.6); assertEquals("far bands stay", 0.0, db(run(cut, 60.0).first, run(flat, 60.0).first), 0.5)
        val up = flat.copy(bands = List(10) { if (it == 5) 6f else 0f }); assertEquals("boost relative to its neighbours", 6.0, db(run(up, 1000.0).first, run(up, 60.0).first), 0.7)
        assertTrue("bass boost", db(run(flat.copy(bass = 1f), 45.0).first, run(flat.copy(bass = 1f), 3000.0).first) > 8); val (l, r) = run(flat.copy(balance = 1f), 440.0); assertEquals(0.0, l, 0.001); assertTrue(r > 0.19); assertTrue("never clips", run(flat.copy(loudness = 1f, bass = 1f), 60.0, 0.95).first <= 1.0); assertEquals("off means untouched", 0.2, run(cut.copy(enabled = false), 1000.0).first, 0.001)
    }
}
