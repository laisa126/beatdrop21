package com.laisadevstudio.beatdrop

import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.Backdrop
import com.laisadevstudio.beatdrop.data.Prefs
import com.laisadevstudio.beatdrop.playback.DjLogic
import org.junit.Assert.*
import org.junit.Test

class DjLogicTest {
    private fun track(
        id: String = "audius:1", artist: String = "Artist", access: Access = Access.FULL,
        source: Source = Source.AUDIUS, bpm: Int = 128, duration: Long = 180_000,
        genre: String? = "House", key: String? = "C min",
    ) = Track(id, "Song $id", artist, source, access = access, bpm = bpm, durationMs = duration, genre = genre, musicalKey = key)

    @Test fun `DJ candidates exclude previews podcasts and live radio`() {
        assertFalse(DjLogic.isDjEligible(track(access = Access.PREVIEW, source = Source.DEEZER)))
        assertFalse(DjLogic.isDjEligible(track(source = Source.PODCAST)))
        assertFalse(DjLogic.isDjEligible(track(access = Access.LIVE, source = Source.RADIO)))
        assertFalse(DjLogic.isDjEligible(track(source = Source.RADIO)))
        assertFalse(DjLogic.isDjEligible(track(access = Access.LIVE)))
        assertFalse(DjLogic.isDjEligible(track().copy(videoUrl = "https://example.invalid/video")))
        assertFalse(DjLogic.isDjEligible(track(id = "local:2", source = Source.LOCAL, duration = 0)))
        assertTrue(DjLogic.isDjEligible(track()))
        assertTrue(DjLogic.isDjEligible(track(id = "local:1", source = Source.LOCAL)))
    }

    @Test fun `safe playback and appearance defaults`() {
        val prefs = Prefs()
        assertEquals(Backdrop.PLAIN, prefs.backdrop)
        assertTrue(prefs.stripPreviews)
    }

    @Test fun `tempo octaves are recognized and sync stays bounded`() {
        assertEquals(0, DjLogic.bpmDistance(170, 85))
        assertEquals(0, DjLogic.bpmDistance(128, 64))
        assertEquals(2, DjLogic.bpmDistance(128, 130))
        assertEquals(1f, DjLogic.syncFactor(track(bpm = 170), track(bpm = 85)), 0.001f)
        val factor = DjLogic.syncFactor(track(bpm = 128), track(bpm = 130))
        assertTrue(factor in 0.85f..1.15f)
        assertTrue(factor < 1f)
    }

    @Test fun `smart order keeps every eligible song and separates artists`() {
        val current = track(id = "audius:1", artist = "A", bpm = 120)
        val rest = listOf(
            track(id = "audius:2", artist = "A", bpm = 121),
            track(id = "audius:3", artist = "B", bpm = 122),
            track(id = "audius:4", artist = "A", bpm = 123),
            track(id = "audius:5", artist = "C", bpm = 124),
        )
        val ordered = DjLogic.order(current, rest, EnergyArc.PEAK)
        assertEquals(rest.size, ordered.size)
        assertEquals(rest.map { it.key }.toSet(), ordered.map { it.key }.toSet())
        assertNotEquals(current.artist, ordered.first().artist)
    }

    @Test fun `ordinary smart order retains items and DJ filtering is explicit`() {
        val current = track()
        val full = track(id = "audius:2")
        val preview = track(id = "audius:3", access = Access.PREVIEW, source = Source.DEEZER)
        val podcast = track(id = "audius:4", source = Source.PODCAST)
        val candidates = listOf(preview, full, podcast)
        assertEquals(candidates.map { it.key }.toSet(), DjLogic.order(current, candidates, EnergyArc.PEAK).map { it.key }.toSet())
        assertEquals(listOf(full.key), DjLogic.order(current, candidates, EnergyArc.PEAK, eligibleOnly = true).map { it.key })
    }

    @Test fun `automatic mix starts early but never before two minutes`() {
        val a = track(bpm = 128); val b = track(id = "audius:2", bpm = 130)
        val plan = DjLogic.mixPlan(a, b, positionMs = 0, durationMs = 180_000, fadeMs = 8_000, playedMs = 180_000)!!
        assertTrue(plan.startAtMs >= 120_000)
        assertTrue(plan.startAtMs < 172_000)
        assertTrue(plan.startAtMs + plan.fadeMs <= 180_000)
        assertTrue(plan.leadMs >= 0)
    }

    @Test fun `incompatible unknown or short tracks do not auto mix`() {
        val a = track(bpm = 128)
        assertNull(DjLogic.mixPlan(a, track(id = "audius:2", bpm = 90), 0, 180_000, 8_000, playedMs = 180_000))
        assertNull(DjLogic.mixPlan(a, track(id = "audius:2", bpm = 0), 0, 180_000, 8_000, playedMs = 180_000))
        assertNull(DjLogic.mixPlan(a, track(id = "audius:2", bpm = 130), 0, 100_000, 8_000, playedMs = 100_000))
    }

    @Test fun `a seek cannot bypass the minimum outgoing listening time`() {
        val a = track(bpm = 128); val b = track(id = "audius:2", bpm = 130)
        assertNull(DjLogic.mixPlan(a, b, positionMs = 170_000, durationMs = 180_000, fadeMs = 8_000, playedMs = 1_000))
        assertNotNull(DjLogic.mixPlan(a, b, positionMs = 170_000, durationMs = 180_000, fadeMs = 8_000, playedMs = 120_000))
    }
}
