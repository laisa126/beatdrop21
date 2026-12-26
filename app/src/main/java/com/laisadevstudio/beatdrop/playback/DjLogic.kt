package com.laisadevstudio.beatdrop.playback

import com.laisadevstudio.beatdrop.core.Access
import com.laisadevstudio.beatdrop.core.EnergyArc
import com.laisadevstudio.beatdrop.core.Source
import com.laisadevstudio.beatdrop.core.Track
import kotlin.math.abs
import kotlin.math.min

/**
 * Pure DJ decisions, kept separate from Android so they can be tested without audio hardware.
 * Only metadata supplied by a source is used; an unknown BPM is never replaced with a guess.
 */
object DjLogic {
    /** Full music, excluding videos, podcasts, radio and the short previews offered by catalogues. */
    fun isFullMusic(t: Track): Boolean = t.videoUrl == null && t.source != Source.PODCAST && t.source != Source.RADIO && !t.isLive && t.access != Access.PREVIEW

    /** A finite, seekable music track that can participate in a two-deck DJ mix. */
    fun isDjEligible(t: Track): Boolean = isFullMusic(t) && t.durationMs > 0

    /** Fold tempo octaves into a useful DJ range without changing the displayed source BPM. */
    fun normalizeBpm(bpm: Int): Int {
        if (bpm <= 0) return 0
        var n = bpm
        while (n < 80) n *= 2
        while (n > 180) n /= 2
        return n
    }

    /** Half-time and double-time are the same musical pulse for mixing purposes. */
    fun bpmDistance(a: Int, b: Int): Int {
        if (a <= 0 || b <= 0) return Int.MAX_VALUE
        val x = normalizeBpm(a); val y = normalizeBpm(b)
        return min(abs(x - y), min(abs(x - y * 2), abs(x * 2 - y)))
    }

    /** Speed multiplier for the incoming deck: b * factor has approximately a's tempo. */
    fun syncFactor(a: Track, b: Track): Float {
        if (a.bpm <= 0 || b.bpm <= 0) return 1f
        val x = normalizeBpm(a.bpm); val y = normalizeBpm(b.bpm)
        if (x == 0 || y == 0) return 1f
        val raw = x.toFloat() / y.toFloat()
        // Prefer the octave interpretation that is closest to the listener's current tempo.
        return listOf(raw, raw * 2f, raw / 2f).minByOrNull { abs(it - 1f) }?.coerceIn(0.85f, 1.15f) ?: 1f
    }

    private fun keyRoot(key: String?): String? {
        val root = key?.trim()?.substringBefore(' ')?.uppercase()?.replace("♯", "#")?.replace("♭", "B") ?: return null
        return when (root) {
            "BB" -> "Bb"; "EB" -> "Eb"; "AB" -> "Ab"; "DB" -> "Db"; "GB" -> "Gb"
            in setOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B", "Bb", "Eb", "Ab", "Db", "Gb") -> root
            else -> null
        }
    }

    private fun keyScore(a: Track, b: Track): Double {
        val x = keyRoot(a.musicalKey); val y = keyRoot(b.musicalKey) ?: return 0.0
        if (x == null) return 0.0
        return if (x == y) 0.0 else 1.5
    }

    /** Tempo is required for an automatic overlap; key and genre only improve the choice. */
    fun compatible(a: Track, b: Track): Boolean =
        isDjEligible(a) && isDjEligible(b) && a.bpm > 0 && b.bpm > 0 && bpmDistance(a.bpm, b.bpm) <= 8

    fun matchLabel(a: Track, b: Track): String {
        if (a.bpm <= 0 || b.bpm <= 0) return "Tempo not tagged"
        val d = bpmDistance(a.bpm, b.bpm)
        return if (d <= 8) "Tempo match · ${normalizeBpm(a.bpm)} BPM" else "Tempo differs by $d BPM"
    }

    /**
     * Greedily line up the rest of a queue. It never drops a song: unknown tempo simply receives
     * a larger cost, so a queue remains complete even when metadata is incomplete. DJ mode can
     * request eligibility filtering explicitly; ordinary queue ordering must retain every item.
     */
    fun order(current: Track, candidates: List<Track>, arc: EnergyArc, eligibleOnly: Boolean = false): List<Track> {
        val rest = (if (eligibleOnly) candidates.filter(::isDjEligible) else candidates).toMutableList()
        val out = ArrayList<Track>(rest.size)
        var last = current
        while (rest.isNotEmpty()) {
            val next = rest.minByOrNull { candidate -> score(last, candidate, arc) } ?: break
            rest.remove(next); out += next; last = next
        }
        return out
    }

    private fun score(last: Track, candidate: Track, arc: EnergyArc): Double {
        val known = last.bpm > 0 && candidate.bpm > 0
        val distance = if (known) bpmDistance(last.bpm, candidate.bpm).toDouble() else 24.0
        val x = if (known) normalizeBpm(last.bpm) else 0
        val y = if (known) normalizeBpm(candidate.bpm) else 0
        val direction = when (arc) {
            EnergyArc.WARM_UP -> if (known && y < x) 7.0 else 0.0
            EnergyArc.CHILL -> if (known && y > x) 7.0 else 0.0
            EnergyArc.PEAK -> 0.0
        }
        return distance + direction +
            (if (last.genre != null && last.genre == candidate.genre) 0.0 else 1.5) +
            (if (last.mood != null && last.mood == candidate.mood) 0.0 else 0.75) +
            keyScore(last, candidate) +
            (if (last.artist == candidate.artist) 12.0 else 0.0) +
            (if (known) 0.0 else 8.0)
    }

    data class MixPlan(val startAtMs: Long, val fadeMs: Long, val leadMs: Long, val syncFactor: Float)

    /**
     * Decide when an automatic overlap may begin. The outgoing song must have played for at least
     * [minimumPlayMs], and there must be enough of it left for the complete fade. An incompatible
     * pair returns null, leaving the normal end-of-track transition in place.
     */
    fun mixPlan(
        a: Track, b: Track, positionMs: Long, durationMs: Long, fadeMs: Long,
        minimumPlayMs: Long = 120_000L, playedMs: Long = positionMs,
    ): MixPlan? {
        if (!compatible(a, b) || durationMs <= 0 || positionMs < 0 || positionMs >= durationMs) return null
        val fade = fadeMs.coerceAtLeast(1_000L)
        val minimum = minimumPlayMs.coerceAtLeast(0L)
        // Position alone is not proof of listening time: a seek must not bypass the minimum.
        if (playedMs < minimum) return null
        val latest = durationMs - fade
        if (latest < minimum || durationMs - positionMs < fade) return null
        val distance = bpmDistance(a.bpm, b.bpm)
        val lead = (distance * 40L).coerceIn(0L, fade / 3L)
        val desired = durationMs - fade - lead
        val start = desired.coerceIn(minimum, latest)
        return MixPlan(start, fade, lead, syncFactor(a, b))
    }
}
