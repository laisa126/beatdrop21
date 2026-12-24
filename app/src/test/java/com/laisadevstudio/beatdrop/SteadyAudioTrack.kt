package com.laisadevstudio.beatdrop

import android.media.AudioTrack
import android.os.SystemClock
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack
import java.nio.ByteBuffer

/** A pretend loudspeaker that consumes audio in real time from a 250 ms buffer. Robolectric's own swallows a whole song at once. */
@Implements(AudioTrack::class)
class SteadyAudioTrack : ShadowAudioTrack() {
    @RealObject private lateinit var real: AudioTrack
    private var written = 0L; private var done = 0L; private var since = -1L
    private val frame get() = real.channelCount * 2
    private fun played(): Long = minOf(written, done + if (since >= 0) (SystemClock.elapsedRealtime() - since) * real.sampleRate / 1000 else 0L)

    @Implementation protected fun native_start() { if (since < 0) since = SystemClock.elapsedRealtime() }
    @Implementation protected fun native_pause() { done = played(); since = -1 }
    @Implementation protected fun native_stop() { done = played(); since = -1 }
    @Implementation protected fun native_flush() { written = 0; done = 0 }
    @Implementation protected fun native_get_position(): Int = played().toInt()
    @Implementation override fun flush() { native_flush() }
    @Implementation override fun getPlaybackHeadPosition(): Int = played().toInt()
    @Implementation override fun native_write_native_bytes(b: ByteBuffer, pos: Int, size: Int, format: Int, blocking: Boolean): Int {
        if (written == played() && since >= 0) { done = written; since = SystemClock.elapsedRealtime() } // refill after running dry
        val room = ((real.sampleRate / 4 - (written - played())) * frame).coerceAtLeast(0).toInt(); val n = minOf(size, room) / frame * frame; written += n / frame; heard += n; return n
    }
    /** Android 8 to 10 declare the buffer as a plain object. */
    @Implementation override fun native_write_native_bytes(b: Any, pos: Int, size: Int, format: Int, blocking: Boolean): Int = native_write_native_bytes(b as ByteBuffer, pos, size, format, blocking)
    companion object { @JvmStatic var heard = 0L }
}
