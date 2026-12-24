package com.laisadevstudio.beatdrop.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.laisadevstudio.beatdrop.data.EqPrefs
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

object Eq {
    val freqs = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val labels = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val presets: Map<String, List<Float>> = linkedMapOf(
        "Flat" to List(10) { 0f },
        "Bass boost" to listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Treble boost" to listOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 6f),
        "Vocal" to listOf(-2f, -2f, -1f, 1f, 3f, 4f, 3.5f, 2f, 0f, -1f),
        "Pop" to listOf(-1f, 0f, 1.5f, 3f, 3.5f, 2.5f, 1f, 0f, 0.5f, 1f),
        "Rock" to listOf(4.5f, 3.5f, 2f, 0f, -1f, -0.5f, 1.5f, 3f, 4f, 4f),
        "Hip-hop" to listOf(5f, 4.5f, 2.5f, 2f, -0.5f, -1f, 1f, 0f, 1.5f, 2.5f),
        "Electronic" to listOf(4.5f, 4f, 1.5f, 0f, -1.5f, 1.5f, 1f, 1.5f, 3.5f, 4.5f),
        "Jazz" to listOf(3f, 2f, 1f, 1.5f, -1f, -1f, 0f, 1f, 2.5f, 3.5f),
        "Classical" to listOf(3.5f, 3f, 2f, 1.5f, -0.5f, -0.5f, 0f, 1.5f, 2.5f, 3f),
        "Acoustic" to listOf(3.5f, 3f, 2.5f, 1f, 1.5f, 1.5f, 2.5f, 3f, 2.5f, 1.5f),
    )
}

/** RBJ biquad, one filter state per channel. */
private class Biquad(channels: Int) {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private val z1 = DoubleArray(channels); private val z2 = DoubleArray(channels)
    var active = false; private set

    fun peak(rate: Int, f: Float, gain: Float, q: Double) = design(rate, f, gain) { w, a -> val al = sin(w) / (2 * q); doubleArrayOf(1 + al * a, -2 * cos(w), 1 - al * a, 1 + al / a, -2 * cos(w), 1 - al / a) }
    fun lowShelf(rate: Int, f: Float, gain: Float) = design(rate, f, gain) { w, a ->
        val c = cos(w); val s = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0)
        doubleArrayOf(a * ((a + 1) - (a - 1) * c + s), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - s), (a + 1) + (a - 1) * c + s, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - s)
    }

    private inline fun design(rate: Int, f: Float, gain: Float, coef: (Double, Double) -> DoubleArray) {
        active = abs(gain) > 0.05f && f < rate * 0.48f
        if (!active) { z1.fill(0.0); z2.fill(0.0); return }
        val k = coef(2 * PI * f / rate, 10.0.pow(gain / 40.0))
        b0 = k[0] / k[3]; b1 = k[1] / k[3]; b2 = k[2] / k[3]; a1 = k[4] / k[3]; a2 = k[5] / k[3]
    }

    fun run(x: Double, ch: Int): Double {
        val y = b0 * x + z1[ch]
        z1[ch] = b1 * x - a1 * y + z2[ch]
        z2[ch] = b2 * x - a2 * y
        return y
    }
    fun reset() { z1.fill(0.0); z2.fill(0.0) }
}

/**
 * The equaliser, bass boost, stereo width, balance and loudness all run here, on the decoded samples.
 * That makes the ten bands identical on every phone, unlike Android's vendor-supplied Equalizer effect.
 */
@OptIn(UnstableApi::class)
class DspProcessor : BaseAudioProcessor() {
    @Volatile private var target = EqPrefs()
    @Volatile private var dirty = true
    /** Peak level of the most recent block, 0..1. Drives the "now playing" bars with real signal. */
    @Volatile var level = 0f; private set

    private var bands = emptyArray<Biquad>()
    private var shelf = Biquad(2)
    private var eq = EqPrefs()

    fun set(p: EqPrefs) { target = p; dirty = true }

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(f)
        return f
    }

    override fun onFlush() {
        val ch = inputAudioFormat.channelCount.coerceAtLeast(1)
        bands = Array(10) { Biquad(ch) }; shelf = Biquad(ch); dirty = true
    }

    override fun onReset() { bands = emptyArray(); level = 0f }

    private fun apply() {
        dirty = false; eq = target
        val rate = inputAudioFormat.sampleRate
        bands.forEachIndexed { i, b -> b.peak(rate, Eq.freqs[i], eq.bands.getOrElse(i) { 0f }, 1.41) }
        shelf.lowShelf(rate, 90f, eq.bass * 12f)
    }

    override fun queueInput(input: ByteBuffer) {
        if (dirty) apply()
        val size = input.remaining(); if (size == 0) return
        val out = replaceOutputBuffer(size)
        val ch = inputAudioFormat.channelCount
        var peak = 0
        if (!eq.enabled) {
            var p = input.position(); val end = input.limit()
            while (p < end) { val a = abs(input.getShort(p).toInt()); if (a > peak) peak = a; p += 2 * 7 }
            out.put(input)
        } else {
            // Headroom equal to the largest boost, then make-up gain, then a soft knee instead of hard clipping.
            val boost = maxOf(0f, (eq.bands.maxOrNull() ?: 0f), eq.bass * 9f)
            val gain = 10.0.pow((-boost * 0.6 + eq.loudness * 10.0) / 20.0)
            val l = if (eq.balance > 0) 1.0 - eq.balance else 1.0; val r = if (eq.balance < 0) 1.0 + eq.balance else 1.0
            val w = 1.0 + eq.width; val frame = DoubleArray(ch)
            while (input.remaining() >= 2 * ch) {
                for (c in 0 until ch) {
                    var x = input.getShort() / 32768.0
                    for (b in bands) if (b.active) x = b.run(x, c)
                    if (shelf.active) x = shelf.run(x, c)
                    frame[c] = x * gain
                }
                if (ch == 2) {
                    if (eq.width > 0f) { val m = (frame[0] + frame[1]) / 2; val s = (frame[0] - frame[1]) / 2 * w; frame[0] = m + s; frame[1] = m - s }
                    frame[0] *= l; frame[1] *= r
                }
                for (c in 0 until ch) {
                    val v = (soft(frame[c]) * 32767).toInt().coerceIn(-32768, 32767)
                    if (abs(v) > peak) peak = abs(v)
                    out.putShort(v.toShort())
                }
            }
        }
        out.flip()
        level = peak / 32768f
    }

    private fun soft(x: Double): Double { val a = abs(x); if (a <= 0.8) return x; val y = 0.8 + 0.2 * tanh((a - 0.8) / 0.2); return if (x < 0) -y else y }
}
