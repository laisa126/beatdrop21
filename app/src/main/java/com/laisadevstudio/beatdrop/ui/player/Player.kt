package com.laisadevstudio.beatdrop.ui.player

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.DlState
import com.laisadevstudio.beatdrop.playback.Repeat
import com.laisadevstudio.beatdrop.ui.*
import com.laisadevstudio.beatdrop.ui.screens.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun ramp(x: Float, from: Float, to: Float) = ((x - from) / (to - from)).coerceIn(0f, 1f)

fun bigArt(t: Track?): Any? = when (val a = art(t)) { is String -> a.replace("480x480", "1000x1000"); else -> a }

val MiniHeight = 62.dp

/** Playback position, refreshed every frame-ish only while something on screen needs it. */
@Composable
fun rememberPosition(active: Boolean = true, everyMs: Long = 200): State<Long> {
    val app = LocalApp.current; val s by app.engine.state.collectAsStateWithLifecycle(); val pos = remember { mutableLongStateOf(app.engine.position()) }
    LaunchedEffect(active, s.playing, s.track?.key, everyMs) { pos.longValue = app.engine.position(); while (active && s.playing) { if (everyMs <= 16) withFrameMillis {} else kotlinx.coroutines.delay(everyMs); pos.longValue = app.engine.position() } }
    LaunchedEffect(active, s.playing) { while (active && !s.playing) { kotlinx.coroutines.delay(300); pos.longValue = app.engine.position() } }
    return pos
}

/**
 * Mini-player and full player are one surface. `expand` runs from 0 to 1; the cover, corners, colours
 * and controls are all functions of it, so the transition can be grabbed, reversed or flung at any time.
 */
@Composable
fun PlayerSurface(barBottom: Dp) {
    val app = LocalApp.current; val s by app.engine.state.collectAsStateWithLifecycle(); val t = s.track
    val c = Bd.colors; val still = Bd.still; val scope = rememberCoroutineScope(); val buzz = rememberHaptics(); val d = LocalDensity.current
    AnimatedVisibility(t != null, enter = slideInVertically(Motion.soft(still)) { it / 6 } + fadeIn(), exit = fadeOut()) {
        val track = t ?: return@AnimatedVisibility
        val p = app.expand.value.coerceIn(0f, 1.03f); val full = p > 0.02f
        val pane by animateFloatAsState(if (app.pane == Pane.ART) 0f else 1f, Motion.soft(still), label = "pane")
        if (app.expand.value > 0.5f) {
            PredictiveBackHandler(app.sheets.isEmpty()) { events ->
                try { events.collect { if (app.pane == Pane.ART) app.expand.snapTo(1f - it.progress * 0.12f) }; if (app.pane != Pane.ART) app.pane = Pane.ART else app.closePlayer() }
                catch (e: CancellationException) { app.expand.animateTo(1f, Motion.soft(still)) }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val W = maxWidth; val H = maxHeight; val wide = W > H; val travel = with(d) { (H - barBottom - MiniHeight).toPx() }
            val left = lerp(12.dp, 0.dp, p.coerceAtMost(1f)); val height = lerp(MiniHeight, H, p.coerceAtMost(1f)); val top = lerp(H - barBottom - MiniHeight, 0.dp, p.coerceAtMost(1f))
            val maxMini = 640.dp; val miniW = if (W - 24.dp > maxMini) maxMini else W - 24.dp
            val width = lerp(miniW, W, p.coerceAtMost(1f)); val x = if (W - 24.dp > maxMini) lerp((W - maxMini) / 2, 0.dp, p.coerceAtMost(1f)) else left
            val corner = lerp(24.dp, if (p > 0.98f) 0.dp else 34.dp, p.coerceAtMost(1f)); val shape = RoundedCornerShape(corner)
            // Pulling up on the open player shows lyrics.
            var pull by remember { mutableFloatStateOf(0f) }
            val drag = rememberDraggableState { dy -> if (app.expand.value >= 0.999f && dy < 0) pull += dy else scope.launch { app.expand.snapTo((app.expand.value - dy / travel).coerceIn(0f, 1f)) } }
            val settle: suspend (Float) -> Unit = { v -> val open = if (abs(v) > 900) v < 0 else app.expand.value > (if (app.expand.targetValue > 0.5f) 0.72f else 0.25f); app.expand.animateTo(if (open) 1f else 0f, if (still) snap() else spring(0.88f, 340f), initialVelocity = (-v / travel).coerceIn(-8f, 8f)) }

            Box(
                Modifier.offset(x, top).size(width, height)
                    .then(if (p < 0.98f) Modifier.shadow(if (c.dark) 18.dp else 12.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.35f)) else Modifier)
                    .then(if (p < 0.6f) Modifier.glass(shape) else Modifier.clip(shape))
                    .draggable(drag, Orientation.Vertical, enabled = app.pane == Pane.ART || !full, onDragStarted = { pull = 0f }, onDragStopped = { if (pull < -travel * 0.08f) { buzz(Buzz.TAP); app.pane = Pane.LYRICS } else settle(it) })
            ) {
                if (full) NowPlayingBackdrop(track, Modifier.fillMaxSize().graphicsLayer { alpha = ramp(p, 0.05f, 0.5f) })
                // Mini controls
                if (p < 0.4f) Mini(track, s.playing, s.buffering, Modifier.fillMaxWidth().height(MiniHeight).graphicsLayer { alpha = 1f - ramp(p, 0f, 0.28f) }, enabled = p < 0.1f)
                val inset = WindowInsets.safeDrawing.asPaddingValues(); val fit = Fit(H - inset.calculateTopPadding() - inset.calculateBottomPadding(), wide, d.fontScale)
                if (full) CompositionLocalProvider(LocalColors provides remember(c.accent) { palette(true, false, c.accent) }) {
                    Full(track, p, pane, fit, wide, Modifier.fillMaxSize().graphicsLayer { alpha = ramp(p, 0.4f, 0.85f) })
                }
                // The one cover that travels between both states
                val rect = artRect(W, H, wide, pane, inset.calculateTopPadding(), inset.calculateBottomPadding(), fit)
                val q = p.coerceAtMost(1f)
                val aw = lerp(46.dp, rect.width, q); val ax = lerp(8.dp, rect.left, q); val ay = lerp(8.dp, rect.top, q)
                val beat by animateFloatAsState(if (s.playing || pane > 0.5f || p < 0.9f) 1f else 0.86f, Motion.soft(still), label = "artScale")
                MovingCover(track, Modifier.offset(ax, ay).size(aw).graphicsLayer { val k = mix(1f, beat, q * (1 - pane)); scaleX = k; scaleY = k }, lerp(12.dp, lerp(20.dp, 12.dp, pane), q), p, pane, travel)
            }
        }
    }
}

private data class ArtRect(val left: Dp, val top: Dp, val width: Dp)

/** Which optional rows fit: on short screens the volume slider goes first (the phone has keys for it), then the lyrics preview. */
private class Fit(room: Dp, wide: Boolean, scale: Float) {
    private val text = 66.dp * (scale - 1f).coerceAtLeast(0f)
    val volume = if (wide) room > 400.dp else room - text > 690.dp
    val peek = !wide && room - text > 610.dp
    val controls = 262.dp + text + (if (volume) 38.dp else 0.dp) + (if (peek) 72.dp else 0.dp)
}

private fun artRect(W: Dp, H: Dp, wide: Boolean, pane: Float, top: Dp, bottom: Dp, fit: Fit): ArtRect {
    val small = ArtRect(24.dp, top + 60.dp, 60.dp)
    val big = if (wide) { val s = min(H - top - bottom - 88.dp, W * 0.42f); ArtRect((W * 0.5f - s) / 2 + 8.dp, top + 60.dp + (H - top - bottom - 76.dp - s) / 2, s) }
    else { val free = H - top - bottom - 60.dp - fit.controls; val s = min(min(W - 56.dp, 440.dp), max(free - 8.dp, 96.dp)); ArtRect((W - s) / 2, top + 60.dp + max(0.dp, (free - s) / 2), s) }
    return ArtRect(lerp(big.left, small.left, pane), lerp(big.top, small.top, pane), lerp(big.width, small.width, pane))
}

@Composable
private fun MovingCover(t: Track, modifier: Modifier, corner: Dp, p: Float, pane: Float, travel: Float) {
    val app = LocalApp.current; val scope = rememberCoroutineScope(); val x = remember { Animatable(0f) }; val still = Bd.still; val buzz = rememberHaptics(); var w by remember { mutableIntStateOf(1) }
    val heart = remember { Animatable(0f) }; var hud by remember { mutableStateOf(true) }
    LaunchedEffect(app.pane) { hud = true }
    val big = p > 0.95f && pane < 0.1f; val live by rememberUpdatedState(big)
    val state by app.engine.state.collectAsStateWithLifecycle()
    LaunchedEffect(hud) { controlsShown.value = hud }
    Box(modifier.then(if (p > 0.9f && pane < 0.5f) Modifier.shadow(26.dp, RoundedCornerShape(corner), ambientColor = Color.Black, spotColor = Color.Black) else Modifier)
        .then(if (!big && p < 0.1f) Modifier else Modifier.semantics { contentDescription = "Cover of ${t.title}"; onClick(if (pane > 0.5f) "Show cover" else "Show or hide controls") { if (app.pane != Pane.ART) app.pane = Pane.ART else hud = !hud; true } }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (live) { buzz(Buzz.SUCCESS); if (app.engine.state.value.track?.key !in app.library.likedKeys.value) app.engine.state.value.track?.let { app.library.toggleLike(it) }; scope.launch { heart.snapTo(0f); heart.animateTo(1f, Motion.bouncy(still)); heart.animateTo(0f, tween(260, 260)) } } }, onTap = { if (app.pane != Pane.ART) app.pane = Pane.ART else if (live) hud = !hud }) }
            .pointerInput(Unit) {
                // Left and right change the song; upwards opens the queue. Downwards is left to the player surface.
                var dx = 0f; var dy = 0f; var side = 0; var velocity = 0f; var lastNanos = 0L
                detectDragGestures(onDragStart = { dx = 0f; dy = 0f; side = 0; velocity = 0f; lastNanos = System.nanoTime() }, onDragCancel = { velocity = 0f; scope.launch { x.animateTo(0f, Motion.soft(still)) } }, onDragEnd = {
                    if (side == 1) { val go = abs(x.value) > w * 0.22f; if (go) { buzz(Buzz.TAP); if (x.value < 0) app.engine.next() else app.engine.previous() }; scope.launch { if (go && !still) { x.snapTo(-x.value * 0.6f) }; x.animateTo(0f, if (still) snap() else spring(dampingRatio = 0.82f, stiffness = 320f), initialVelocity = velocity) } }
                    else if (side == 2 && dy < -60) { buzz(Buzz.TAP); app.pane = Pane.QUEUE } else if (side == 3) scope.launch { val open = dy < size.height * 0.45f; app.expand.animateTo(if (open) 1f else 0f, Motion.soft(still)) }
                }) { ch, d ->
                    if (!live) return@detectDragGestures
                    ch.consume()
                    val now = System.nanoTime()
                    if (lastNanos > 0L && now > lastNanos) velocity = (d.x * 1_000_000_000f / (now - lastNanos)).coerceIn(-12_000f, 12_000f)
                    lastNanos = now
                    dx += d.x; dy += d.y
                    if (side == 0) side = if (abs(dx) > abs(dy)) 1 else if (dy < 0) 2 else 3
                    if (side == 1) scope.launch { x.snapTo(x.value + d.x) } else if (side == 3) scope.launch { app.expand.snapTo((1f - dy.coerceAtLeast(0f) / travel).coerceIn(0f, 1f)) }
                }
            })
        .onSizeChanged { w = it.width }.graphicsLayer { translationX = x.value; alpha = 1f - (abs(x.value) / (w * 1.6f)).coerceIn(0f, 0.7f) }) {
        AnimatedContent(t, transitionSpec = { fadeIn(tween(if (still) 0 else 320)) togetherWith fadeOut(tween(if (still) 0 else 320)) }, contentKey = { it.key }, label = "cover") { tr -> Cover(if (p > 0.05f) bigArt(tr) else art(tr), tr.title, Modifier.fillMaxSize(), RoundedCornerShape(corner), if (p > 0.05f) 1000 else 160, if (tr.isLive) R.drawable.ic_radio else R.drawable.ic_music_note) }
        if (heart.value > 0.01f) Box(Modifier.fillMaxSize(), Alignment.Center) { Ic(R.drawable.ic_heart_fill, 96.dp, Color.White, modifier = Modifier.graphicsLayer { scaleX = heart.value; scaleY = heart.value; alpha = heart.value.coerceIn(0f, 1f) }) }
        if (state.buffering && p > 0.9f && pane < 0.1f) Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner(44.dp, Color.White) }
    }
}
private val controlsShown = mutableStateOf(true)

@Composable
fun Spinner(size: Dp, color: Color = Bd.colors.accent) {
    val a by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)), label = "a")
    Canvas(Modifier.size(size).semantics { contentDescription = "Loading" }) { val w = this.size.width * 0.09f; drawArc(color, a, 260f, false, Offset(w, w), androidx.compose.ui.geometry.Size(this.size.width - 2 * w, this.size.height - 2 * w), style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = StrokeCap.Round)) }
}

@Composable
private fun Mini(t: Track, playing: Boolean, buffering: Boolean, modifier: Modifier, enabled: Boolean) {
    val app = LocalApp.current; val c = Bd.colors; val scope = rememberCoroutineScope(); val x = remember { Animatable(0f) }; val still = Bd.still; val buzz = rememberHaptics(); val pos by rememberPosition(enabled, 500)
    val s by app.engine.state.collectAsStateWithLifecycle()
    Box(modifier) {
        Row(Modifier.fillMaxSize().tap(0.985f, enabled, "Open player") { app.openPlayer() }.draggable(rememberDraggableState { d -> scope.launch { x.snapTo(x.value + d * 0.6f) } }, Orientation.Horizontal, enabled, onDragStopped = { v -> if (abs(x.value) > 110 || abs(v) > 1400) { buzz(Buzz.TAP); if (x.value < 0) app.engine.next() else app.engine.previous() }; x.animateTo(0f, Motion.soft(still)) }).padding(start = 64.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).offset { IntOffset(x.value.roundToInt(), 0) }) {
                T(t.title, Type.head.copy(fontSize = 15.sp), lines = 1, modifier = if (still) Modifier else Modifier.basicMarquee(initialDelayMillis = 2500))
                T(if (t.isLive) s.onAir ?: "Live" else if (s.fromDevice && !t.isLocal) "${t.artist}, downloaded" else if (t.isPreview) "${t.artist}, preview" else t.artist, Type.sub, c.text2, lines = 1)
            }
            Box(Modifier.size(46.dp).tap(0.85f, enabled, if (playing) "Pause" else "Play") { app.engine.toggle() }.semantics { contentDescription = if (playing) "Pause" else "Play" }, Alignment.Center) { if (buffering && playing) Spinner(22.dp, c.text) else PlayPause(playing, 25.dp, c.text) }
            IconBtn(R.drawable.ic_skip_forward_fill, "Next song", enabled = enabled, size = 22.dp) { app.engine.next() }
        }
        if (s.durationMs > 0) Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 24.dp).fillMaxWidth().height(2.dp).clip(CircleShape).background(c.line)) { Box(Modifier.fillMaxHeight().fillMaxWidth((pos.toFloat() / s.durationMs).coerceIn(0f, 1f)).background(c.accent)) }
    }
}

/** Slow drift of the cover's own colours over a dark base, so white text always has contrast. */
@Composable
fun NowPlayingBackdrop(t: Track, modifier: Modifier) {
    val still = Bd.still; val art = LocalArtColors.current; val base = Bd.colors.accent
    val a by animateColorAsState(art?.a ?: base, tween(900), label = "a"); val b by animateColorAsState(art?.b ?: base, tween(900), label = "b"); val e by animateColorAsState(art?.c ?: Color(0xFF26262B), tween(900), label = "c")
    val k = if (still) 0.3f else rememberInfiniteTransition(label = "drift").animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "k").value
    Canvas(modifier) {
        val w = size.width; val h = size.height; val r = maxOf(w, h)
        fun deep(x: Color, m: Float) = lerp(x, Color.Black, m)
        drawRect(deep(e, 0.45f))
        drawRect(Brush.radialGradient(listOf(deep(b, 0.28f), Color.Transparent), Offset(w * mix(0.05f, 0.4f, k), h * mix(0.05f, 0.2f, k)), r * 0.72f))
        drawRect(Brush.radialGradient(listOf(deep(a, 0.35f), Color.Transparent), Offset(w * mix(1.0f, 0.65f, k), h * mix(0.45f, 0.3f, k)), r * 0.65f))
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.55f))))
    }
}

@Composable
private fun Full(t: Track, p: Float, pane: Float, fit: Fit, wide: Boolean, modifier: Modifier) {
    val app = LocalApp.current; val c = Bd.colors; val s by app.engine.state.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope(); val still = Bd.still
    val shown by controlsShown; val hud by animateFloatAsState(if (shown || pane > 0.1f) 1f else 0f, tween(if (still) 0 else 260), label = "hud")
    Column(modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_caret_down, "Minimize player") { app.closePlayer() }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { T(if (s.context != null) "Playing from" else "Now playing", Type.cap, c.text2, lines = 1); T(s.context ?: t.source.label, Type.sub.copy(fontWeight = Type.head.fontWeight), lines = 1) }
            IconBtn(R.drawable.ic_dots_three, "More options") { trackMenu(app, t, inPlayer = true) }
        }
        if (app.pane == Pane.ART && pane < 0.5f) {
            if (wide) Row(Modifier.fillMaxSize()) { Spacer(Modifier.weight(1f)); Column(Modifier.weight(1f).fillMaxHeight().padding(end = 24.dp).graphicsLayer { alpha = (1 - pane * 2) * hud }, verticalArrangement = Arrangement.Center) { Controls(t, hud > 0.5f, fit) } }
            else Column(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - pane * 2 }) { Spacer(Modifier.weight(1f)); Box(Modifier.graphicsLayer { alpha = hud }) { Column { Controls(t, hud > 0.5f, fit) } } }
        } else {
            Row(Modifier.fillMaxWidth().height(68.dp).padding(start = 98.dp, end = 12.dp).graphicsLayer { alpha = ramp(pane, 0.5f, 1f) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { T(t.title, Type.head, lines = 1); T(t.artist, Type.sub, c.text2, lines = 1) }
                LikeButton(t); Box(Modifier.size(46.dp).tap(0.85f) { app.engine.toggle() }.semantics { contentDescription = if (s.playing) "Pause" else "Play" }, Alignment.Center) { PlayPause(s.playing, 24.dp, c.text) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = ramp(pane, 0.5f, 1f) }) { Crossfade(app.pane, label = "panes") { when (it) { Pane.LYRICS -> LyricsPane(t); Pane.QUEUE -> QueuePane(); Pane.ART -> Box(Modifier) } } }
            Column(Modifier.graphicsLayer { alpha = ramp(pane, 0.5f, 1f) }) { Progress(Modifier.padding(horizontal = 28.dp)); Dock() }
        }
    }
}

@Composable
fun LikeButton(t: Track, tint: Color = Bd.colors.text) {
    val app = LocalApp.current; val liked by app.library.likedKeys.collectAsStateWithLifecycle(); val on = t.key in liked; val buzz = rememberHaptics(); val k = remember { Animatable(1f) }; val still = Bd.still; val scope = rememberCoroutineScope()
    Box(Modifier.graphicsLayer { scaleX = k.value; scaleY = k.value }) { IconBtn(if (on) R.drawable.ic_heart_fill else R.drawable.ic_heart, if (on) "Remove from favorites" else "Add to favorites", tint = if (on) Bd.colors.accent else tint, size = 25.dp) { buzz(Buzz.TAP); app.library.toggleLike(t); if (!still) scope.launch { k.snapTo(0.7f); k.animateTo(1f, spring(0.4f, 500f)) } } }
}

@Composable
private fun Controls(t: Track, enabled: Boolean, fit: Fit) {
    val app = LocalApp.current; val c = Bd.colors; val s by app.engine.state.collectAsStateWithLifecycle(); val buzz = rememberHaptics(); val still = Bd.still; val dls by app.g.downloads.all.collectAsStateWithLifecycle(); val dl = dls[t.key]
    Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(t.title, Type.title.copy(fontSize = 22.sp), lines = 1, modifier = if (still) Modifier else Modifier.basicMarquee(initialDelayMillis = 2200))
            T(if (t.isLive) s.onAir ?: t.description ?: t.artist else t.artist, Type.body.copy(fontSize = 16.sp), c.text2, Modifier.padding(top = 2.dp).tap(0.98f, enabled, "Open artist") { app.openArtist(t) }, 1)
        }
        if (t.canDownload || dl != null) Box(Modifier.size(44.dp).tap(0.86f, enabled, "Download") { if (dl == null || dl.state == DlState.FAILED) app.download(listOf(t)) else app.go("downloads") }.semantics { contentDescription = if (dl?.state == DlState.DONE) "Downloaded" else "Download" }, Alignment.Center) { when { dl?.state == DlState.DONE -> Ic(R.drawable.ic_check_circle_fill, 24.dp, c.good); dl != null -> DownloadRing(dl.state, t.key, 22.dp); else -> Ic(R.drawable.ic_arrow_circle_down, 24.dp) } }
        LikeButton(t)
    }
    Progress(Modifier.padding(start = 28.dp, end = 28.dp, top = 10.dp), enabled)
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_shuffle, if (s.shuffle) "Shuffle is on" else "Shuffle is off", tint = if (s.shuffle) c.accent else c.text2, enabled = enabled) { buzz(Buzz.TICK); app.engine.setShuffle(!s.shuffle) }
        IconBtn(R.drawable.ic_skip_back_fill, "Previous song", size = 32.dp, box = 58.dp, enabled = enabled) { buzz(Buzz.TAP); app.engine.previous() }
        Box(Modifier.size(76.dp).tap(0.88f, enabled, if (s.playing) "Pause" else "Play") { buzz(Buzz.TAP); app.engine.toggle() }.semantics { contentDescription = if (s.playing) "Pause" else "Play" }.clip(CircleShape).background(Color.White.copy(alpha = 0.16f)), Alignment.Center) { PlayPause(s.playing, 40.dp, c.text) }
        IconBtn(R.drawable.ic_skip_forward_fill, "Next song", size = 32.dp, box = 58.dp, enabled = enabled) { buzz(Buzz.TAP); app.engine.next() }
        IconBtn(if (s.repeat == Repeat.ONE) R.drawable.ic_repeat_once else R.drawable.ic_repeat, when (s.repeat) { Repeat.OFF -> "Repeat is off"; Repeat.ALL -> "Repeating the queue"; Repeat.ONE -> "Repeating this song" }, tint = if (s.repeat == Repeat.OFF) c.text2 else c.accent, enabled = enabled) { buzz(Buzz.TICK); app.engine.cycleRepeat() }
    }
    if (fit.volume) Volume(Modifier.padding(horizontal = 28.dp, vertical = 2.dp), enabled)
    Dock(enabled)
    if (fit.peek) LyricPeek(t, enabled)
}

@Composable
private fun Progress(modifier: Modifier, enabled: Boolean = true) {
    val app = LocalApp.current; val c = Bd.colors; val s by app.engine.state.collectAsStateWithLifecycle(); val pos by rememberPosition(); var drag by remember { mutableStateOf<Float?>(null) }
    val live = s.track?.isLive == true; val dur = s.durationMs.coerceAtLeast(1); val at = drag?.let { (it * dur).toLong() } ?: pos.coerceAtMost(dur)
    Column(modifier) {
        if (live) Box(Modifier.fillMaxWidth().height(36.dp), Alignment.Center) { Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(c.text.copy(alpha = 0.25f))) }
        else Slider(at.toFloat() / dur, Modifier.fillMaxWidth(), "Position", app.engine.buffered().toFloat() / dur, enabled = enabled, valueText = "${at.asTime()} of ${dur.asTime()}", onDrag = { drag = it }) { app.engine.seek((it * dur).toLong()); drag = null }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T(if (live) "Live" else at.asTime(), Type.cap, c.text2, Modifier.widthIn(min = 52.dp), 1)
            T(listOfNotNull(when { s.track?.isLocal == true -> "On device"; s.fromDevice -> "Downloaded"; s.track?.isPreview == true -> "30 sec preview"; else -> "Streaming" }, s.format).joinToString("   "), Type.cap, c.text3, Modifier.weight(1f), 1, TextAlign.Center)
            T(if (live) "" else "-" + (dur - at).asTime(), Type.cap, c.text2, Modifier.widthIn(min = 52.dp), 1, TextAlign.End)
        }
    }
}

@Composable
private fun Volume(modifier: Modifier, enabled: Boolean) {
    val context = LocalContext.current; val am = remember { context.getSystemService(android.media.AudioManager::class.java) }; val max = remember { am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var v by remember { mutableFloatStateOf(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max) }; var held by remember { mutableStateOf(false) }; val c = Bd.colors
    // Follows the hardware keys as well.
    DisposableEffect(Unit) { val o = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) { override fun onChange(self: Boolean) { if (!held) v = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max } }; context.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, o); onDispose { context.contentResolver.unregisterContentObserver(o) } }
    fun set(x: Float) { v = x; runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (x * max).roundToInt(), 0) } }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Ic(R.drawable.ic_speaker_none_fill, 15.dp, c.text3); Slider(v, Modifier.weight(1f).padding(horizontal = 10.dp), "Volume", rest = 5.dp, enabled = enabled && !am.isVolumeFixed, onDrag = { held = true; set(it) }) { set(it); held = false }; Ic(R.drawable.ic_speaker_high_fill, 17.dp, c.text3) }
}

/** Lyrics, output, equaliser, sleep timer and queue. */
@Composable
private fun Dock(enabled: Boolean = true) {
    val app = LocalApp.current; val c = Bd.colors; val out by app.engine.output.collectAsStateWithLifecycle(); val sleep by app.engine.sleep.collectAsStateWithLifecycle(); val prefs = LocalPrefs.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        @Composable fun item(icon: Int, label: String, on: Boolean, f: () -> Unit) = Box(Modifier.size(48.dp).tap(0.86f, enabled, label, onClick = f).semantics { contentDescription = label }.clip(CircleShape).background(if (on) Color.White.copy(alpha = 0.2f) else Color.Transparent), Alignment.Center) { Ic(icon, 23.dp, if (on) c.accent else c.text2) }
        item(R.drawable.ic_quotes, "Lyrics", app.pane == Pane.LYRICS) { app.pane = if (app.pane == Pane.LYRICS) Pane.ART else Pane.LYRICS }
        item(outputIcon(out), "Audio output", out != null) { outputSheet(app) }
        item(R.drawable.ic_sliders_horizontal, "Equalizer", prefs.eq.enabled) { app.go("equalizer") }
        item(R.drawable.ic_moon_stars, "Sleep timer", sleep != null) { sleepSheet(app) }
        item(R.drawable.ic_queue, "Queue", app.pane == Pane.QUEUE) { app.pane = if (app.pane == Pane.QUEUE) Pane.ART else Pane.QUEUE }
    }
}
