package com.laisadevstudio.beatdrop.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.ui.screens.*
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.DlState
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Press feedback used everywhere: a small spring squeeze that can be interrupted at any point. */
fun Modifier.tap(scaleTo: Float = 0.96f, enabled: Boolean = true, label: String? = null, role: Role = Role.Button, onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }; val down by src.collectIsPressedAsState(); val buzz = rememberHaptics()
    val s by animateFloatAsState(if (down) scaleTo else 1f, Motion.bouncy(Bd.still), label = "press")
    graphicsLayer { scaleX = s; scaleY = s }.combinedClickable(src, null, enabled, label, role, onLongClickLabel = if (onLong != null) "More options" else null, onLongClick = onLong?.let { { buzz(Buzz.SUCCESS); it() } }) { onClick() }
}

/** Text inside a fixed frame such as a tab or an equalizer band: it keeps its size when the phone's text size grows. */
@Composable fun fixed(style: TextStyle, size: Dp): TextStyle = style.copy(fontSize = with(LocalDensity.current) { size.toSp() }, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified)

@Composable fun T(text: String, style: TextStyle = Type.body, color: Color = Bd.colors.text, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, align: TextAlign? = null) = Text(text, modifier, color, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align)

@Composable fun Ic(@DrawableRes id: Int, size: Dp = 22.dp, tint: Color = Bd.colors.text, label: String? = null, modifier: Modifier = Modifier) = Icon(painterResource(id), label, modifier.size(size), tint)

@Composable
fun IconBtn(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Bd.colors.text, box: Dp = 44.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.size(box).tap(0.86f, enabled, label, onClick = onClick), Alignment.Center) { Ic(id, size, if (enabled) tint else tint.copy(alpha = 0.35f), label) }
}

@Composable
fun GlassIcon(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, size: Dp = 44.dp, tint: Color = Bd.colors.text, onClick: () -> Unit) {
    Box(modifier.size(size).tap(0.88f, label = label, onClick = onClick).glass(CircleShape), Alignment.Center) { Ic(id, 21.dp, tint, label) }
}

@Composable
fun Btn(text: String, @DrawableRes icon: Int? = null, modifier: Modifier = Modifier, primary: Boolean = true, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Bd.colors
    val bg = when { danger -> c.danger.copy(alpha = 0.16f); primary -> c.accent; else -> c.fill }
    val fg = when { danger -> c.danger; primary -> c.onAccent; else -> c.text }
    Row(modifier.heightIn(min = 48.dp).tap(enabled = enabled, onClick = onClick).clip(RoundedCornerShape(50)).background(bg.copy(alpha = if (enabled) bg.alpha else bg.alpha * 0.4f)).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.Center, Alignment.CenterVertically) {
        if (icon != null) { Ic(icon, 18.dp, fg); Spacer(Modifier.width(8.dp)) }
        T(text, Type.head, fg, lines = 1)
    }
}

@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, onClick: () -> Unit) {
    val c = Bd.colors; val bg by animateColorAsState(if (on) c.text else c.fill, label = "chip"); val fg by animateColorAsState(if (on) c.bg.copy(alpha = 1f) else c.text, label = "chipText")
    Row(modifier.height(36.dp).tap(0.94f, onClick = onClick).semantics { selected = on }.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Ic(icon, 16.dp, fg); Spacer(Modifier.width(6.dp)) }
        T(text, Type.sub.copy(fontWeight = FontWeight(600)), fg, lines = 1)
    }
}

@Composable
fun Chips(items: List<String>, selected: Int, modifier: Modifier = Modifier, pad: Dp = 20.dp, onPick: (Int) -> Unit) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(selected) { state.animateScrollToItem(maxOf(0, selected - 1)) }
    LazyRow(modifier.fillMaxWidth(), state, contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(items.size) { i -> Chip(items[i], i == selected) { onPick(i) } } }
}

@Composable
fun Section(title: String, sub: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 30.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T(title, Type.title, modifier = Modifier.semantics { heading() }); if (sub != null) T(sub, Type.sub, Bd.colors.text2, Modifier.padding(top = 2.dp)) }
        if (action != null) Row(Modifier.heightIn(min = 44.dp).tap(onClick = onAction).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { T(action, Type.sub.copy(fontWeight = FontWeight(600)), Bd.colors.accent); Ic(R.drawable.ic_caret_right, 14.dp, Bd.colors.accent) }
    }
}

/** Three bars driven by the real output level of the song that is playing. */
@Composable
fun LevelBars(playing: Boolean, modifier: Modifier = Modifier, color: Color = Bd.colors.accent) {
    val app = LocalApp.current; val still = Bd.still; val h = remember { mutableStateListOf(0.35f, 0.6f, 0.45f) }
    LaunchedEffect(playing, still) {
        if (!playing || still) { h[0] = 0.35f; h[1] = 0.6f; h[2] = 0.45f; return@LaunchedEffect }
        var n = 0
        while (true) { withFrameNanos {}; if (++n % 3 == 0) { val l = app.engine.level; for (i in 0..2) { val goal = (l * (0.75f + 0.5f * abs(kotlin.math.sin(n * 0.11f + i * 2.1f)))).coerceIn(0.15f, 1f); h[i] += (goal - h[i]) * 0.35f } } }
    }
    Canvas(modifier.size(18.dp)) { val w = size.width / 5; for (i in 0..2) { val bh = size.height * h[i]; drawRoundRect(color, Offset(i * w * 2, size.height - bh), Size(w, bh), CornerRadius(w / 2)) } }
}

/** What the listener can expect from a row: full song, preview, live, on device or unavailable. */
@Composable
fun Badge(text: String, color: Color = Bd.colors.text2) = T(text, Type.cap, color, Modifier.clip(RoundedCornerShape(5.dp)).background(color.copy(alpha = 0.13f)).padding(horizontal = 6.dp, vertical = 2.dp), 1)

@Composable
fun TrackRow(t: Track, modifier: Modifier = Modifier, index: Int? = null, detail: String? = null, trailing: (@Composable () -> Unit)? = null, onMenu: (() -> Unit)? = null, onClick: () -> Unit) {
    val app = LocalApp.current; val c = Bd.colors
    val state by app.engine.state.collectAsStateWithLifecycle(); val net by app.g.net.state.collectAsStateWithLifecycle()
    val dls by app.g.downloads.all.collectAsStateWithLifecycle(); val lyr by app.library.lyricKeys.collectAsStateWithLifecycle()
    val now = state.track?.key == t.key; val dl = dls[t.key]; val here = t.isLocal || dl?.state == DlState.DONE; val usable = here || net.online
    val menu = onMenu ?: { trackMenu(app, t) }
    Row(modifier.fillMaxWidth().tap(0.98f, onLong = menu, onClick = onClick).padding(start = 20.dp, end = 8.dp, top = 7.dp, bottom = 7.dp).graphicsLayer { alpha = if (usable) 1f else 0.42f }, verticalAlignment = Alignment.CenterVertically) {
        if (index != null) Box(Modifier.width(30.dp), Alignment.CenterStart) { if (now) LevelBars(state.playing) else T("$index", Type.sub, c.text3) }
        else Box { Cover(art(t), t.title, Modifier.size(50.dp), px = 160, icon = if (t.isLive) R.drawable.ic_radio else R.drawable.ic_music_note); if (now) Box(Modifier.size(50.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.5f)), Alignment.Center) { LevelBars(state.playing, color = Color.White) } }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            T(t.title, Type.head, if (now) c.accent else c.text, lines = 1)
            Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                when { !usable -> Badge("Offline"); t.isPreview -> Badge("Preview"); t.isLive -> Badge("Live", c.danger) }
                if (t.explicit) Badge("E")
                if (dl?.state == DlState.DONE) Ic(R.drawable.ic_arrow_circle_down_fill, 14.dp, c.good, "Downloaded")
                if (t.key in lyr) Ic(R.drawable.ic_quotes_fill, 13.dp, c.text3, "Has lyrics")
                T(detail ?: listOfNotNull(t.artist, t.album?.takeIf { index == null && t.source != Source.PODCAST }).joinToString(", "), Type.sub, c.text2, lines = 1)
            }
        }
        if (dl != null && dl.state != DlState.DONE) DownloadRing(dl.state, dl.trackKey, 18.dp)
        else if (t.durationMs > 0 && trailing == null && !t.isPreview) T(t.durationMs.asTime(), Type.cap, c.text3)
        if (trailing != null) trailing() else IconBtn(R.drawable.ic_dots_three, "Options for ${t.title}", tint = c.text2, onClick = menu)
    }
}

@Composable
fun DownloadRing(state: DlState, key: String, size: Dp) {
    val app = LocalApp.current; val c = Bd.colors; val live by app.g.downloads.live.collectAsStateWithLifecycle(); val row = app.g.downloads.all.value[key]
    val p = live[key]?.let { (b, t) -> if (t > 0) b.toFloat() / t else 0f } ?: row?.progress ?: 0f; val shown by animateFloatAsState(p, label = "dl")
    if (state == DlState.FAILED) { Ic(R.drawable.ic_warning_circle, size, c.danger, "Download failed"); return }
    Canvas(Modifier.size(size).semantics { contentDescription = if (state == DlState.PAUSED) "Paused" else "Downloading, ${(p * 100).roundToInt()} percent" }) {
        val s = 2.dp.toPx(); drawCircle(c.line, style = Stroke(s))
        drawArc(if (state == DlState.PAUSED) c.text3 else c.accent, -90f, 360f * shown.coerceAtLeast(0.03f), false, style = Stroke(s, cap = StrokeCap.Round))
    }
}

@Composable
fun AlbumCard(a: Album, modifier: Modifier = Modifier, width: Dp = 152.dp, onClick: (() -> Unit)? = null) {
    val app = LocalApp.current
    Column(modifier.width(width).tap(onLong = { albumMenu(app, a) }) { onClick?.invoke() ?: app.open(a) }) {
        Cover(art(a.artwork), a.title, Modifier.size(width), RoundedCornerShape(14.dp), 400, if (a.kind == CollectionKind.PODCAST) R.drawable.ic_microphone else R.drawable.ic_vinyl_record)
        T(a.title, Type.head.copy(fontSize = Type.body.fontSize), modifier = Modifier.padding(top = 9.dp), lines = 1)
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { if (a.isPreview) Badge("Preview"); T(a.artist, Type.sub, Bd.colors.text2, lines = 1) }
    }
}

@Composable
fun ArtistCard(a: Artist, size: Dp = 108.dp) {
    val app = LocalApp.current
    Column(Modifier.width(size).tap { app.open(a) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(art(a.artwork), a.name, Modifier.size(size), CircleShape, 300, R.drawable.ic_user)
        T(a.name, Type.sub.copy(fontWeight = FontWeight(600)), modifier = Modifier.padding(top = 8.dp), lines = 1, align = TextAlign.Center)
    }
}

@Composable
fun ArtistRow(a: Artist, sub: String? = null, onClick: () -> Unit) = MediaRow(art(a.artwork), a.name, sub ?: listOfNotNull("Artist", a.fans.takeIf { it > 0 }?.let { "${it.compact()} followers" }, a.source.label.takeIf { a.source != Source.LOCAL }).joinToString("  "), CircleShape, R.drawable.ic_user, onClick = onClick)

@Composable
fun MediaRow(model: Any?, title: String, sub: String, shape: Shape = RoundedCornerShape(10.dp), icon: Int = R.drawable.ic_music_note, modifier: Modifier = Modifier, preview: Boolean = false, trailing: (@Composable () -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(modifier.fillMaxWidth().tap(0.98f, onLong = onLong, onClick = onClick).padding(start = 20.dp, end = 12.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(model, title, Modifier.size(54.dp), shape, 180, icon)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { T(title, Type.head, lines = 1); Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { if (preview) Badge("Preview"); T(sub, Type.sub, Bd.colors.text2, lines = 1) } }
        if (trailing != null) trailing() else Ic(R.drawable.ic_caret_right, 16.dp, Bd.colors.text3)
    }
}

// Controls ---------------------------------------------------------------------------------------------------

@Composable
fun Switch(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val c = Bd.colors; val buzz = rememberHaptics(); val x by animateDpAsState(if (on) 21.dp else 3.dp, Motion.bouncy(Bd.still), label = "knob"); val bg by animateColorAsState(if (on) c.accent else c.text3.copy(alpha = 0.35f), label = "track")
    Box(Modifier.size(51.dp, 33.dp).clip(RoundedCornerShape(50)).background(bg).semantics { contentDescription = label }.toggleable(on, remember { MutableInteractionSource() }, null, role = Role.Switch) { buzz(Buzz.TICK); onChange(it) }, Alignment.CenterStart) { Box(Modifier.offset(x = x).size(27.dp).clip(CircleShape).background(Color.White)) }
}
/** Thick iOS-style slider: grows while held, reports changes live and the final value once. */
@Composable
fun Slider(value: Float, modifier: Modifier = Modifier, label: String, buffered: Float = 0f, color: Color = Bd.colors.text, rest: Dp = 7.dp, enabled: Boolean = true, thumb: Boolean = false, valueText: String? = null, onDrag: (Float) -> Unit = {}, onDone: (Float) -> Unit) {
    var held by remember { mutableStateOf(false) }; var local by remember { mutableFloatStateOf(0f) }; val buzz = rememberHaptics()
    val h by animateDpAsState(if (held) rest * 1.9f else rest, Motion.bouncy(Bd.still), label = "slider"); val shown = (if (held) local else value).coerceIn(0f, 1f)
    val drag by rememberUpdatedState(onDrag); val done by rememberUpdatedState(onDone); val cur by rememberUpdatedState(value)
    Box(
        modifier.height(36.dp).semantics { contentDescription = label; stateDescription = valueText ?: "${(shown * 100).roundToInt()} percent"; progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f); if (enabled) setProgress { done(it.coerceIn(0f, 1f)); true } }
            .then(if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(); local = cur.coerceIn(0f, 1f); var last = d.position.x; var moved = false
                    // A tap jumps; a drag moves relative to where the thumb already is.
                    val start = awaitHorizontalTouchSlopOrCancellation(d.id) { ch, _ -> ch.consume(); moved = true }
                    if (start != null) { held = true; buzz(Buzz.TICK); last = start.position.x; horizontalDrag(start.id) { ch -> val was = local; local = (local + (ch.position.x - last) / size.width).coerceIn(0f, 1f); last = ch.position.x; ch.consume(); if ((local == 0f || local == 1f) && was != local) buzz(Buzz.TICK); drag(local) }; done(local); held = false }
                    else if (!moved) { val up = currentEvent.changes.firstOrNull { it.id == d.id }; if (up != null && !up.pressed && !up.isConsumed) { local = (d.position.x / size.width).coerceIn(0f, 1f); drag(local); done(local) } }
                }
            }), Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(h)) {
            val r = CornerRadius(size.height / 2); val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, r)) }
            clipPath(clip) { drawRect(color.copy(alpha = 0.2f)); if (buffered > 0) drawRect(color.copy(alpha = 0.16f), size = Size(size.width * buffered.coerceIn(0f, 1f), size.height)); drawRect(color.copy(alpha = if (enabled) 0.95f else 0.4f), size = Size(if (thumb) 11.dp.toPx() + (size.width - 22.dp.toPx()) * shown else size.width * shown, size.height)) }
        }
        if (thumb) { val grow by animateFloatAsState(if (held) 1.2f else 1f, Motion.bouncy(Bd.still), label = "thumb"); Canvas(Modifier.matchParentSize()) { val r = 11.dp.toPx(); val at = Offset(r + (size.width - 2 * r) * shown, size.height / 2); drawCircle(Color.Black.copy(alpha = 0.16f), r * grow + 1.5.dp.toPx(), at.copy(y = at.y + 1.dp.toPx())); drawCircle(Color.White, r * grow, at) } }
    }
}

@Composable
fun Field(value: String, hint: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, action: ImeAction = ImeAction.Done, number: Boolean = false, single: Boolean = true, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    val c = Bd.colors
    BasicTextField(value, onChange, modifier.fillMaxWidth(), textStyle = Type.body.copy(color = c.text), singleLine = single, cursorBrush = SolidColor(c.accent), keyboardOptions = KeyboardOptions(imeAction = action, keyboardType = if (number) KeyboardType.Number else KeyboardType.Text), keyboardActions = KeyboardActions { onDone() }) { inner ->
        Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(c.fill).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Ic(icon, 19.dp, c.text2); Spacer(Modifier.width(10.dp)) }
            Box(Modifier.weight(1f)) { if (value.isEmpty()) T(hint, Type.body, c.text3, lines = 1); inner() }
            if (value.isNotEmpty() && single) Ic(R.drawable.ic_x_circle_fill, 19.dp, c.text3, "Clear", Modifier.clickable { onChange("") })
        }
    }
}

// States ------------------------------------------------------------------------------------------------------

@Composable
fun Modifier.shimmer(): Modifier {
    val c = Bd.colors; if (Bd.still) return background(c.fill)
    val x by rememberInfiniteTransition(label = "shimmer").animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "x")
    return drawWithCache { onDrawBehind { drawRect(c.fill); drawRect(Brush.horizontalGradient(listOf(Color.Transparent, c.fill, Color.Transparent), size.width * x, size.width * (x + 0.6f))) } }
}

@Composable fun RowSkeleton(n: Int = 6) = Column(Modifier.semantics { contentDescription = "Loading" }) { repeat(n) { Row(Modifier.padding(horizontal = 20.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(50.dp).clip(RoundedCornerShape(10.dp)).shimmer()); Column(Modifier.padding(start = 12.dp)) { Box(Modifier.fillMaxWidth(if (n % 2 == it % 2) 0.62f else 0.5f).height(14.dp).clip(RoundedCornerShape(5.dp)).shimmer()); Box(Modifier.padding(top = 8.dp).fillMaxWidth(0.34f).height(11.dp).clip(RoundedCornerShape(5.dp)).shimmer()) } } } }
@Composable fun CardSkeleton(round: Boolean = false) = Row(Modifier.horizontalScroll(rememberScrollState(), false).padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp)) { repeat(4) { Column { val s = if (round) 108.dp else 152.dp; Box(Modifier.size(s).clip(if (round) CircleShape else RoundedCornerShape(14.dp)).shimmer()); Box(Modifier.padding(top = 10.dp).width(s * 0.7f).height(12.dp).clip(RoundedCornerShape(5.dp)).shimmer()) } } }

@Composable
fun Empty(@DrawableRes icon: Int, title: String, text: String, action: String? = null, modifier: Modifier = Modifier, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).frost(CircleShape), Alignment.Center) { Ic(icon, 30.dp, Bd.colors.accent) }
        T(title, Type.title, modifier = Modifier.padding(top = 18.dp), align = TextAlign.Center)
        T(text, Type.body, Bd.colors.text2, Modifier.padding(top = 6.dp), align = TextAlign.Center)
        if (action != null) Btn(action, modifier = Modifier.padding(top = 20.dp), onClick = onAction)
    }
}
@Composable fun Failed(message: String, onRetry: () -> Unit) = Empty(R.drawable.ic_wifi_slash, "Couldn't load this", message, "Try again", onAction = onRetry)

@Composable
fun MenuRow(@DrawableRes icon: Int, text: String, sub: String? = null, tint: Color = Bd.colors.text, checked: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap(0.98f, enabled, onClick = onClick).graphicsLayer { alpha = if (enabled) 1f else 0.4f }.padding(horizontal = 24.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(icon, 22.dp, tint); Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { T(text, Type.body, tint, lines = 1); if (sub != null) T(sub, Type.sub, Bd.colors.text2, lines = 2) }
        if (checked) Ic(R.drawable.ic_check, 20.dp, Bd.colors.accent, "Selected")
    }
}

@Composable fun SheetTitle(text: String, sub: String? = null) = Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) { T(text, Type.title, modifier = Modifier.semantics { heading() }); if (sub != null) T(sub, Type.sub, Bd.colors.text2, Modifier.padding(top = 4.dp)) }

fun ask(app: AppState, title: String, text: String, yes: String, danger: Boolean = true, onYes: () -> Unit) = app.sheet { SheetTitle(title, text); Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) { Btn("Cancel", modifier = Modifier.weight(1f), primary = false) { app.closeSheet() }; Btn(yes, modifier = Modifier.weight(1f), danger = danger) { app.closeSheet(); onYes() } } }

/** Draws two pause bars that turn into a play triangle, following the spring at any point. */
@Composable
fun PlayPause(playing: Boolean, size: Dp, tint: Color) {
    val k by animateFloatAsState(if (playing) 1f else 0f, Motion.soft(Bd.still), label = "playpause")
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        fun l(a: Float, b: Float) = a + (b - a) * k
        // Left half: triangle's left part becomes the left bar. Right half likewise.
        val left = Path().apply { moveTo(w * l(0.20f, 0.20f), h * l(0.10f, 0.12f)); lineTo(w * l(0.555f, 0.42f), h * l(0.305f, 0.12f)); lineTo(w * l(0.555f, 0.42f), h * l(0.695f, 0.88f)); lineTo(w * 0.20f, h * l(0.90f, 0.88f)); close() }
        val right = Path().apply { moveTo(w * l(0.545f, 0.58f), h * l(0.30f, 0.12f)); lineTo(w * l(0.90f, 0.80f), h * l(0.50f, 0.12f)); lineTo(w * l(0.90f, 0.80f), h * l(0.50f, 0.88f)); lineTo(w * l(0.545f, 0.58f), h * l(0.70f, 0.88f)); close() }
        val paint = Paint().apply { color = tint; pathEffect = PathEffect.cornerPathEffect(w * 0.05f) }
        drawContext.canvas.drawPath(left, paint); drawContext.canvas.drawPath(right, paint)
    }
}

/** Keeps a list item under the finger while neighbours make room; used for the queue and playlists. */
class Reorder(private val state: androidx.compose.foundation.lazy.LazyListState, private val canMove: (Any) -> Boolean, private val move: (Any, Any) -> Unit) {
    var key by mutableStateOf<Any?>(null); private set
    var offset by mutableFloatStateOf(0f); private set
    var edge by mutableFloatStateOf(0f); private set
    fun start(k: Any) { key = k; offset = 0f }
    fun drag(dy: Float) {
        offset += dy; val items = state.layoutInfo.visibleItemsInfo; val me = items.firstOrNull { it.key == key } ?: return
        val mid = me.offset + me.size / 2 + offset
        val over = items.firstOrNull { it.key != key && canMove(it.key) && mid.toInt() in it.offset until it.offset + it.size }
        if (over != null) { val shift = if (over.index > me.index) over.offset + over.size - me.size - me.offset else over.offset - me.offset; move(me.key, over.key); offset -= shift }
        val top = me.offset + offset; val bottom = top + me.size; val end = state.layoutInfo.viewportEndOffset - 200
        edge = when { top < state.layoutInfo.viewportStartOffset + 40 -> -14f; bottom > end -> 14f; else -> 0f }
    }
    fun stop() { key = null; offset = 0f; edge = 0f }
}

@Composable
fun rememberReorder(state: androidx.compose.foundation.lazy.LazyListState, canMove: (Any) -> Boolean, move: (Any, Any) -> Unit): Reorder {
    val m by rememberUpdatedState(move); val cm by rememberUpdatedState(canMove); val r = remember(state) { Reorder(state, { cm(it) }) { a, b -> m(a, b) } }
    LaunchedEffect(r.edge != 0f) { while (r.edge != 0f) { withFrameNanos {}; val moved = state.scrollBy(r.edge); r.drag(moved); if (moved == 0f) break } }
    return r
}

@Composable
fun DragHandle(r: Reorder, key: Any, onDrop: () -> Unit) {
    val buzz = rememberHaptics(); val drop by rememberUpdatedState(onDrop)
    Box(Modifier.size(44.dp).pointerInput(key) { detectDragGestures(onDragStart = { buzz(Buzz.TAP); r.start(key) }, onDragEnd = { r.stop(); drop() }, onDragCancel = { r.stop(); drop() }) { ch, d -> ch.consume(); r.drag(d.y) } }, Alignment.Center) { Ic(R.drawable.ic_equals, 20.dp, Bd.colors.text3, "Drag to reorder") }
}

/** Swipe a row away; springs back when released early. */
@Composable
fun SwipeAway(onGone: () -> Unit, content: @Composable () -> Unit) {
    val x = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); var w by remember { mutableIntStateOf(1) }; val c = Bd.colors; val still = Bd.still; val buzz = rememberHaptics()
    Box(Modifier.fillMaxWidth().onSizeChanged { w = it.width }) {
        if (x.value < -4f) Box(Modifier.matchParentSize().padding(end = 26.dp), Alignment.CenterEnd) { Ic(R.drawable.ic_trash, 22.dp, c.danger.copy(alpha = (-x.value / (w * 0.3f)).coerceIn(0f, 1f))) }
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.value.roundToInt(), 0) }.draggable(rememberDraggableState { d -> scope.launch { x.snapTo((x.value + d).coerceAtMost(0f)) } }, Orientation.Horizontal, onDragStopped = { v -> if (x.value < -w * 0.35f || v < -1800) { buzz(Buzz.TAP); x.animateTo(-w.toFloat(), Motion.soft(still)); onGone(); x.snapTo(0f) } else x.animateTo(0f, Motion.bouncy(still)) })) { content() }
    }
}
