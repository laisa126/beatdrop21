package com.laisadevstudio.beatdrop

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Talks to the real services. Needs a network, so it only runs when LIVE is set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [SteadyAudioTrack::class])
class LiveServices {
    @get:Rule val codecs = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private val g get() = ApplicationProvider.getApplicationContext<BeatDropApp>().graph
    @Before fun before() { Assume.assumeNotNull(System.getenv("LIVE")); Harness.online(true); realMp3Timing() }
    /** The stand-in decoder returns compressed bytes; give each MP3 frame the length of sound it really holds. */
    private fun realMp3Timing() { android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder && it.supportedTypes.any { t -> t == "audio/mpeg" } }.forEach { org.robolectric.shadows.ShadowMediaCodec.addDecoder(it.name, org.robolectric.shadows.ShadowMediaCodec.CodecConfig(50_000, 50_000) { i, o -> i.position(i.limit()); o.put(ByteArray(1152 * 4)) }) } }
    private fun find(q: String, k: Kind = Kind.TOP) = runBlocking { g.catalog.search(q, k, 0).last() }.also { println("LIVE '$q' $k fix=${it.correction} also=${it.also} failed=${it.failed} artists=${it.hits.artists.take(3).map { a -> a.name + "/" + a.fans }} songs=${it.hits.tracks.take(4).map { t -> t.title + " - " + t.artist + " " + t.access }} albums=${it.hits.albums.size} lists=${it.hits.playlists.size} video=${it.hits.videos.size} pods=${it.hits.podcasts.size}") }
    private fun wait(ms: Long, f: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (f()) return true; Thread.sleep(10); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)) }; return f() }

    @Test fun typos() { listOf("burna boi", "bruna boy", "sauti sole", "beyonse").zip(listOf("Burna Boy", "Burna Boy", "Sauti Sol", "Beyoncé")).forEach { (q, a) -> assertEquals(q, a, find(q).hits.artists.first().name) } }
    @Test fun kinds() { listOf(Kind.SONGS, Kind.ARTISTS, Kind.ALBUMS, Kind.PLAYLISTS, Kind.VIDEOS, Kind.PODCASTS).forEach { find("jazz", it) }; println("LIVE suggest " + runBlocking { g.catalog.suggest("saut") }) }
    @Test fun lyrics() { val t = find("yellow coldplay").hits.tracks.first { it.title.startsWith("Yellow") }; val l = runBlocking { g.lyrics.find(t) }!!; println("LIVE lyrics synced=${l.synced} lines=${l.lines.size} words=${l.lines.count { it.words.isNotEmpty() }} from ${l.source}"); assertTrue(l.synced); assertEquals(l.lines.size, runBlocking { g.lyrics.cached(t.key) }!!.lines.size); assertNull(runBlocking { g.lyrics.find(Track("audius:none", "Zxqv Wplk", "Qqzzxx Vv", Source.AUDIUS, durationMs = 100000)) }) }
    @Test fun pages() { val h = find("burna boy").hits; val a = runBlocking { g.catalog.artist(h.artists.first().id) }; println("LIVE artist ${a.artist.name} top=${a.top.size} albums=${a.albums.size} singles=${a.singles.size} related=${a.related.size} bio=${runBlocking { g.catalog.bio(a.artist.name) }?.first?.take(80)}"); assertTrue(a.top.isNotEmpty() && a.albums.isNotEmpty()); val b = runBlocking { g.catalog.album(a.albums.first().id) }; println("LIVE album ${b.title} ${b.tracks.size} tracks"); assertTrue(b.tracks.isNotEmpty()) }
    @Test fun download() {
        runBlocking { g.catalog.refresh(true) }; val f = g.catalog.feed.value; println("LIVE feed ${f.trending.size} songs, downloadable ${f.trending.count { it.canDownload }}; albums ${f.albums.size}")
        val ia = runBlocking { g.catalog.album("archive:DWK123") }; val t = ia.tracks.filter { it.canDownload }.minBy { it.durationMs }; println("LIVE archive ${ia.title}: ${ia.tracks.size} tracks, taking ${t.title} ${t.durationMs}ms ${t.downloadUrl}")
        g.downloads.enqueue(listOf(t)); assertTrue(wait(90_000) { g.downloads.all.value[t.key]?.state in setOf(DlState.DONE, DlState.FAILED) }); val r = g.downloads.all.value[t.key]!!; println("LIVE download ${r.state} ${r.bytes}/${r.total} ${r.error} ${g.downloads.file(t.key)}"); assertEquals(DlState.DONE, r.state)
        // The saved file plays with the network gone.
        Harness.online(false); g.engine.play(listOf(t), 0); assertTrue(wait(10_000) { g.engine.position() > 800 }); println("LIVE offline playback at ${g.engine.position()} of ${g.engine.state.value.durationMs}")
    }
    @Test fun stream() { val t = find("lofi", Kind.SONGS).hits.tracks.first { it.source == Source.AUDIUS && it.access == Access.FULL }; g.engine.play(listOf(t), 0); assertTrue("${g.engine.state.value}", wait(40_000) { g.engine.position() > 1500 }); println("LIVE stream ${t.title} at ${g.engine.position()} of ${g.engine.state.value.durationMs}"); g.engine.seek(t.durationMs / 2); assertTrue(wait(30_000) { g.engine.position() > t.durationMs / 2 + 800 }); println("LIVE seek ok ${g.engine.position()}") }
}
