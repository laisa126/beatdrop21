package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import kotlin.math.roundToInt

/** Vertical fader: moves relative to the finger in half-decibel steps, and leaves sideways swipes alone. */
fun Modifier.bandDrag(value: () -> Float, set: (Float) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val d = awaitFirstDown(); val s = awaitVerticalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
        var v = value(); var y = s.position.y
        verticalDrag(s.id) { c -> v = (v - (c.position.y - y) / size.height * 24f).coerceIn(-12f, 12f); y = c.position.y; c.consume(); set((v * 2).roundToInt() / 2f) }
    }
}

fun SemanticsPropertyReceiver.contentDescriptionOf(s: String) { contentDescription = s }
fun SemanticsPropertyReceiver.progress(v: Float, set: (Float) -> Unit) { progressBarRangeInfo = ProgressBarRangeInfo(v, -12f..12f); setProgress { set(it.coerceIn(-12f, 12f)); true } }
