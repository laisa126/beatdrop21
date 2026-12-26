package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.playback.DjLogic
import com.laisadevstudio.beatdrop.ui.*
import kotlin.math.roundToInt

/**
 * A separate, Library-launched mixing page. It deliberately is not a bottom tab or a Home tile.
 * Playback remains in PlayerEngine, so the mini player and media session keep working in background.
 */
@Composable
fun DjModeScreen() {
    val app = LocalApp.current
    val e = app.engine
    val c = Bd.colors
    val prefs = LocalPrefs.current
    val state by e.state.collectAsStateWithLifecycle()
    val mix by e.dj.collectAsStateWithLifecycle()
    val current = state.track?.takeIf(DjLogic::isDjEligible)
    // PlayerEngine updates this from Media3 immediately after every reorder.
    val next = mix.next?.takeIf(DjLogic::isDjEligible)

    DisposableEffect(Unit) {
        e.enterDjMode()
        onDispose { e.exitDjMode() }
    }

    Page("DJ mode") {
        item("intro") {
            T("Mix full music tracks. Previews, podcasts and live radio are skipped.", Type.sub, c.text2, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp))
        }
        if (current == null) {
            item("empty") {
                Empty(R.drawable.ic_dj, "Load a track", "Choose a full song from Library. Nothing starts until you press play.", "Open Library") { app.go("library") }
            }
        } else {
            item("decks") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                    DeckCard("A", current, Modifier.weight(1f))
                    DeckCard("B", next, Modifier.weight(1f))
                }
            }
            item("match") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp).fillMaxWidth().frost(RoundedCornerShape(18.dp)).padding(16.dp)) {
                    T(mix.match ?: "Tempo information is not tagged", Type.head, if (next != null && DjLogic.compatible(current, next)) c.good else c.text2)
                    T(if (next == null) "Add another full song to the queue to mix." else "Beat Sync adjusts the incoming deck only when both BPM values are known.", Type.sub, c.text2, Modifier.padding(top = 4.dp))
                }
            }
            item("transport") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
                    IconBtn(R.drawable.ic_skip_back_fill, "Previous song", size = 28.dp, box = 54.dp) { e.previous() }
                    Box(Modifier.size(68.dp).tap(0.88f, label = if (state.playing) "Pause" else "Play", onClick = { e.toggle() }).clip(CircleShape).background(c.accent), Alignment.Center) {
                        PlayPause(state.playing, 34.dp, c.onAccent)
                    }
                    IconBtn(R.drawable.ic_skip_forward_fill, "Next song", size = 28.dp, box = 54.dp) { e.next() }
                }
            }
            item("controls") {
                Group("Mix controls") {
                    DjToggle("Auto Mix", "Start a compatible overlap before the song ends", mix.autoMix) { e.setDjAutoMix(it) }
                    DjToggle("Beat Sync", "Match tempo when both tracks have BPM metadata", mix.beatSync) { e.setDjBeatSync(it) }
                    DjToggle("Smart Queue", "Line up the remaining full tracks by tempo and energy", mix.smartQueue) { e.setDjSmartQueue(it) }
                }
            }
            item("fade") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    T("Fade length", Type.head)
                    T("${mix.crossfadeSec} seconds · automatic overlap", Type.sub, c.text2, Modifier.padding(top = 2.dp, bottom = 4.dp))
                    Slider(mix.crossfadeSec.coerceIn(2, 16) / 16f, Modifier.fillMaxWidth(), "DJ fade length", color = c.accent, thumb = true, valueText = "${mix.crossfadeSec} seconds") {
                        e.setDjCrossfadeSec((it * 16).roundToInt().coerceIn(2, 16))
                    }
                }
            }
            item("arc") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    T("Energy arc", Type.head)
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                        EnergyArc.entries.forEach { arc ->
                            Chip(arc.label, prefs.djEnergyArc == arc, Modifier.weight(1f), icon = if (arc == EnergyArc.PEAK) R.drawable.ic_lightning_fill else R.drawable.ic_sparkle) { e.setDjEnergyArc(arc) }
                        }
                    }
                }
            }
            item("smart") {
                Btn("Line up the queue", R.drawable.ic_sparkle, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), primary = false) {
                    app.say(if (e.smartOrder()) "Queue lined up by tempo" else "Add at least two upcoming full songs")
                }
            }
        }
    }
}

@Composable
private fun DeckCard(label: String, track: Track?, modifier: Modifier) {
    val c = Bd.colors
    Column(modifier.frost(RoundedCornerShape(22.dp)).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T("DECK $label", Type.cap, c.text2)
            Ic(if (label == "A") R.drawable.ic_dj else R.drawable.ic_vinyl_record, 20.dp, if (track != null) c.accent else c.text3)
        }
        Cover(art(track), track?.title ?: "No track", Modifier.size(92.dp).padding(top = 12.dp), CircleShape, 300, if (label == "A") R.drawable.ic_dj else R.drawable.ic_vinyl_record)
        T(track?.title ?: "Load a track", Type.head, modifier = Modifier.padding(top = 12.dp), lines = 1)
        T(track?.artist ?: "Choose from Library", Type.sub, c.text2, Modifier.padding(top = 3.dp), lines = 1)
        T(track?.bpm?.takeIf { it > 0 }?.let { "$it BPM" } ?: "BPM not tagged", Type.cap, if (track?.bpm == 0 || track?.bpm == null) c.text3 else c.accent, Modifier.padding(top = 9.dp))
    }
}

@Composable
private fun DjToggle(title: String, subtitle: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            T(title, Type.body)
            T(subtitle, Type.sub, Bd.colors.text2, Modifier.padding(top = 2.dp))
        }
        Switch(on, title, change)
    }
}
