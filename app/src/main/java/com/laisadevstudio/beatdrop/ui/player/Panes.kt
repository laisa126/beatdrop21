package com.laisadevstudio.beatdrop.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.playback.QueueItem
import com.laisadevstudio.beatdrop.ui.*
import com.laisadevstudio.beatdrop.ui.screens.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface LyricState { data object Busy : LyricState; data object None : LyricState; data class Error(val text: String) : LyricState; data class Ok(val lyrics: Lyrics) : LyricState }

/** One lookup shared by the preview card and the full lyrics view. A preview clip starts mid-song at an unknown point, so its timings are never used. */
@Composable
fun rememberLyrics(t: Track, version: Int = lyricVersion.intValue): LyricState {
    val app = LocalApp.current; val embedded by app.engine.embeddedLyrics.collectAsStateWithLifecycle(); val own = embedded?.takeIf { it.first == t.key }?.second
    val net by app.g.net.state.collectAsStateWithLifecycle()
    return produceState<LyricState>(LyricState.Busy, t.key, own, version, net.online) {
        value = LyricState.Busy
        value = try { app.g.lyrics.find(t, own)?.let { LyricState.Ok(if (t.isPreview && it.synced) it.copy(synced = false) else it) } ?: LyricState.None } catch (e: CancellationException) { throw e } catch (e: Exception) { LyricState.Error(if (!net.online) "You're offline and no lyrics are saved for this song." else friendly(e)) }
    }.value
}
private val lyricVersion = mutableIntStateOf(0)
fun refreshLyrics() { lyricVersion.intValue++ }

private fun List<LyricLine>.at(ms: Long): Int { var lo = 0; var hi = size - 1; var r = -1; while (lo <= hi) { val m = (lo + hi) / 2; if (this[m].startMs <= ms) { r = m; lo = m + 1 } else hi = m - 1 }; return r }

@Composable
fun LyricPeek(t: Track, enabled: Boolean) {
    val app = LocalApp.current; val c = Bd.colors; val st = rememberLyrics(t); val pos by rememberPosition(every(st)); val l = (st as? LyricState.Ok)?.lyrics
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp).fillMaxWidth().height(58.dp).tap(0.98f, enabled, "Open lyrics") { app.pane = Pane.LYRICS }.frost(RoundedCornerShape(18.dp)).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(R.drawable.ic_quotes_fill, 18.dp, c.text2); Spacer(Modifier.width(12.dp))
        val line = when { st is LyricState.Busy -> "Looking for lyrics"; l == null -> if (t.isLive || t.source == Source.PODCAST) "Lyrics aren't available for this" else "No lyrics found"; l.instrumental -> "Instrumental"; l.synced -> l.lines.getOrNull(l.lines.at(pos + l.offsetMs))?.text?.ifEmpty { "♪" } ?: l.lines.firstOrNull { it.text.isNotEmpty() }?.text.orEmpty(); else -> l.lines.firstOrNull { it.text.isNotEmpty() }?.text.orEmpty() }
        androidx.compose.animation.AnimatedContent(line, Modifier.weight(1f), label = "peek") { T(it, Type.head, if (l == null) c.text2 else c.text, lines = 2) }
        if (l != null && !l.synced && !l.instrumental) Badge("Not synced")
    }
}
private fun every(s: LyricState) = s is LyricState.Ok && s.lyrics.synced

@Composable
fun LyricsPane(t: Track) {
    val app = LocalApp.current; val c = Bd.colors; val prefs = LocalPrefs.current; val st = rememberLyrics(t); val view = LocalView.current; val context = LocalContext.current; val scope = rememberCoroutineScope()
    DisposableEffect(prefs.keepScreenOn) { view.keepScreenOn = prefs.keepScreenOn; onDispose { view.keepScreenOn = false } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) scope.launch { runCatching { app.g.lyrics.import(t.key, app.g.backup.read(uri)) }.onSuccess { refreshLyrics(); app.say(if (it.synced) "Synced lyrics added" else "Lyrics added without timing") }.onFailure { app.say(friendly(it)) } } }
    Column(Modifier.fillMaxSize()) {
        when (st) {
            LyricState.Busy -> Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Spinner(34.dp, c.text) }
            LyricState.None -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Empty(R.drawable.ic_quotes, "No lyrics found", if (t.isLive) "Live radio has no lyrics." else if (t.source == Source.PODCAST) "Podcast episodes have no lyrics." else if (!prefs.lyricOnline) "Online lyrics are switched off in Settings." else "LRCLIB and lyrics.ovh don't have this song. You can add your own .lrc or text file.", if (t.isLive || t.source == Source.PODCAST) null else "Add a file") { pick.launch(arrayOf("*/*")) } }
            is LyricState.Error -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Failed(st.text) { refreshLyrics() } }
            is LyricState.Ok -> {
                val l = st.lyrics
                if (l.instrumental) Box(Modifier.weight(1f)) { Empty(R.drawable.ic_music_note, "Instrumental", "This song has no words.") } else Lines(l, Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(if (l.instrumental) l.source else if (l.synced) "Lyrics from ${l.source}" else if (t.isPreview) "From ${l.source}. A preview can't be synced." else "Not synced, from ${l.source}", Type.cap, c.text3, Modifier.weight(1f).padding(start = 12.dp), 1)
                    IconBtn(R.drawable.ic_translate, "Translate", tint = if (l.translation.isNotEmpty()) c.accent else c.text2) { translateSheet(app, t, l) }
                    IconBtn(R.drawable.ic_text_aa, "Text size", tint = c.text2) { app.g.settings.update { it.copy(lyricScale = when { it.lyricScale < 0.9f -> 1f; it.lyricScale < 1.1f -> 1.25f; it.lyricScale < 1.4f -> 1.5f; else -> 0.8f }) } }
                    IconBtn(R.drawable.ic_dots_three, "Lyrics options", tint = c.text2) {
                        app.sheet {
                            SheetTitle("Lyrics", "From ${l.source}")
                            MenuRow(R.drawable.ic_copy, "Copy lyrics") { app.closeSheet(); context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lyrics", l.plain)); app.say("Lyrics copied") }
                            if (l.synced) {
                                var off by remember { mutableLongStateOf(l.offsetMs) }
                                fun shift(d: Long) { off += d; scope.launch { app.g.lyrics.save(t.key, l.copy(offsetMs = off)); refreshLyrics() } }
                                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Ic(R.drawable.ic_timer); Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { T("Timing"); T(if (off == 0L) "Matches the file" else "%+.1f seconds".format(java.util.Locale.ROOT, off / 1000f), Type.sub, c.text2) }; IconBtn(R.drawable.ic_minus, "Lyrics later") { shift(-500) }; IconBtn(R.drawable.ic_plus, "Lyrics earlier") { shift(500) } }
                            }
                            MenuRow(R.drawable.ic_file_plus, "Use my own file", ".lrc keeps timing, .txt shows plain text") { app.closeSheet(); pick.launch(arrayOf("*/*")) }
                            MenuRow(R.drawable.ic_arrows_clockwise, "Search again") { app.closeSheet(); scope.launch { app.library.dao.deleteLyrics(t.key); refreshLyrics() } }
                            MenuRow(R.drawable.ic_trash, "Remove saved lyrics", tint = c.danger) { app.closeSheet(); scope.launch { app.library.dao.deleteLyrics(t.key); app.say("Lyrics removed"); app.pane = Pane.ART } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Lines(l: Lyrics, modifier: Modifier) {
    val app = LocalApp.current; val c = Bd.colors; val prefs = LocalPrefs.current; val still = Bd.still; val buzz = rememberHaptics()
    val style = Type.lyric.copy(fontSize = Type.lyric.fontSize * prefs.lyricScale * if (l.synced) 1f else 0.74f, lineHeight = Type.lyric.lineHeight * prefs.lyricScale * if (l.synced) 1f else 0.74f)
    val sub = Type.body.copy(fontSize = Type.body.fontSize * prefs.lyricScale, lineHeight = Type.body.lineHeight * prefs.lyricScale)
    val words = l.synced && prefs.lyricWords && l.wordTimed
    val pos by rememberPosition(l.synced, if (words) 16 else 60); val at = pos + l.offsetMs
    val current by remember(l) { derivedStateOf { if (l.synced) l.lines.at(pos + l.offsetMs) else -1 } }
    val list = rememberLazyListState(); var free by remember { mutableStateOf(false) }
    // Reading ahead by hand pauses the follow for a few seconds.
    LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) free = true else if (it is DragInteraction.Stop || it is DragInteraction.Cancel) { delay(3500); free = false } } }
    BoxWithConstraints(modifier.fillMaxWidth().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.06f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
        val third = constraints.maxHeight * 0.30f
        LaunchedEffect(current, free) {
            if (!l.synced || free || current < 0) return@LaunchedEffect
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }
            if (still || item == null) { if (item == null && !still) list.animateScrollToItem(current, -third.toInt()) else list.scrollToItem(current, -third.toInt()) }
            else { var last = 0f; val total = item.offset - third; animate(0f, total, animationSpec = spring(0.95f, 90f)) { v, _ -> list.dispatchRawDelta(v - last); last = v } }
        }
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 26.dp, bottom = maxHeight * 0.5f)) {
            itemsIndexed(l.lines) { i, line ->
                val on = i == current; val near = l.synced
                val a by animateFloatAsState(when { !near -> 0.92f; on -> 1f; free -> 0.6f; else -> 0.34f }, tween(if (still) 0 else 380), label = "a"); val k by animateFloatAsState(if (near && !on) 0.955f else 1f, Motion.soft(still), label = "k")
                Column(Modifier.fillMaxWidth().graphicsLayer { transformOrigin = TransformOrigin(0f, 0.5f); scaleX = k; scaleY = k; alpha = a }.then(if (near) Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Play from this line") { buzz(Buzz.TICK); free = false; app.engine.seek((line.startMs - l.offsetMs).coerceAtLeast(0)); app.engine.play() } else Modifier).padding(vertical = if (near) 9.dp else 4.dp)) {
                    if (line.text.isEmpty()) { if (near) T(if (on) "♪" else "", style, c.text) else Spacer(Modifier.height(10.dp)) }
                    else if (on && words && line.words.isNotEmpty()) androidx.compose.material3.Text(buildAnnotatedString {
                        line.words.forEachIndexed { w, word -> val end = line.words.getOrNull(w + 1)?.startMs ?: line.endMs; val f = ((at - word.startMs).toFloat() / (end - word.startMs).coerceAtLeast(1)).coerceIn(0f, 1f); withStyle(SpanStyle(c.text.copy(alpha = 0.38f + 0.62f * f))) { append(word.text) } }
                    }, style = style)
                    else T(line.text, style, c.text)
                    l.translation.getOrNull(i)?.takeIf { it.isNotBlank() && it != line.text }?.let { T(it, sub, c.text2, Modifier.padding(top = 3.dp)) }
                }
            }
        }
    }
}

val languages = listOf("en" to "English", "sw" to "Swahili", "fr" to "French", "es" to "Spanish", "pt" to "Portuguese", "de" to "German", "it" to "Italian", "ar" to "Arabic", "hi" to "Hindi", "ja" to "Japanese", "ko" to "Korean", "zh-CN" to "Chinese", "ru" to "Russian", "tr" to "Turkish", "nl" to "Dutch")

private fun translateSheet(app: AppState, t: Track, l: Lyrics) = app.sheet(tall = true) {
    var busy by remember { mutableStateOf<String?>(null) }; val scope = app.scope
    SheetTitle("Translate lyrics", "Machine translation by MyMemory. It has a free daily limit and needs a connection.")
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (l.translation.isNotEmpty()) MenuRow(R.drawable.ic_eye_slash, "Hide translation") { app.closeSheet(); scope.launch { app.g.lyrics.save(t.key, l.copy(translation = emptyList(), translationLang = null)); refreshLyrics() } }
        languages.forEach { (code, name) -> MenuRow(R.drawable.ic_translate, name, if (busy == code) "Translating" else null, checked = l.translationLang == code, enabled = busy == null) { busy = code; scope.launch { runCatching { app.g.lyrics.translate(t.key, l, code) }.onSuccess { app.g.settings.update { it.copy(lyricLang = code) }; refreshLyrics(); app.closeSheet() }.onFailure { app.say(friendly(it)); busy = null } } } }
    }
}

@Composable
fun QueuePane() {
    val app = LocalApp.current; val c = Bd.colors; val e = app.engine; val q by e.queue.collectAsStateWithLifecycle(); val s by e.state.collectAsStateWithLifecycle(); val prefs = LocalPrefs.current; val buzz = rememberHaptics()
    // A local copy moves under the finger; the player gets the final order when it is dropped.
    var rows by remember { mutableStateOf(q) }; val list = rememberLazyListState(); var from by remember { mutableIntStateOf(-1) }
    val re = rememberReorder(list, { k -> k is Long && rows.indexOfFirst { it.uid == k } > s.index }) { a, b -> val i = rows.indexOfFirst { it.uid == a }; val j = rows.indexOfFirst { it.uid == b }; if (i >= 0 && j >= 0) { if (from < 0) from = i; rows = rows.toMutableList().apply { add(j, removeAt(i)) }; buzz(Buzz.TICK) } }
    LaunchedEffect(q) { if (re.key == null) rows = q }
    LaunchedEffect(Unit) { if (s.index > 0) list.scrollToItem(s.index + 1) }
    fun drop(uid: Long) { val to = rows.indexOfFirst { it.uid == uid }; val was = e.queue.value.indexOfFirst { it.uid == uid }; from = -1; if (was >= 0 && to >= 0) e.move(was, to) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Chip("Autoplay", prefs.autoplay, icon = R.drawable.ic_infinity) { app.g.settings.update { it.copy(autoplay = !it.autoplay) } }
            Chip("Smart order", false, icon = R.drawable.ic_sparkle) { app.say(if (e.smartOrder()) "Sorted by tempo, genre and mood" else "Add at least 3 upcoming songs first") }
            Spacer(Modifier.weight(1f))
            IconBtn(R.drawable.ic_dots_three, "Queue options", tint = c.text2) {
                app.sheet { SheetTitle("Queue", plural(q.size, "song")); MenuRow(R.drawable.ic_playlist, "Save as playlist") { app.swapSheet { NewPlaylist(q.map { it.track }) } }; MenuRow(R.drawable.ic_shuffle, "Shuffle upcoming") { app.closeSheet(); if (s.shuffle) e.setShuffle(false); e.setShuffle(true) }; MenuRow(R.drawable.ic_arrow_circle_down, "Download queue") { app.closeSheet(); app.download(q.map { it.track }, null, "Queue") }; MenuRow(R.drawable.ic_trash, "Clear upcoming", tint = c.danger) { app.closeSheet(); e.clearUpcoming() }; MenuRow(R.drawable.ic_x, "Stop and clear everything", tint = c.danger) { app.closeSheet(); app.closePlayer(); e.clear() } }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (s.index > 0) item("before") { Head("Played", null) }
            itemsIndexed(rows, key = { _, r -> r.uid }) { i, r ->
                val moving = re.key == r.uid
                Column(Modifier.zIndex(if (moving) 1f else 0f).then(if (moving) Modifier else Modifier.animateItem(placementSpec = Motion.soft(Bd.still))).graphicsLayer { if (moving) { translationY = re.offset; scaleX = 1.02f; scaleY = 1.02f } else if (i < s.index) alpha = 0.55f }) {
                    if (!moving) { if (i == s.index + 1) Head(if (r.auto) "Autoplay" else "Next", if (r.auto) "Similar songs, chosen by genre, mood and tempo" else s.context?.let { "From $it" }) else if (r.auto && i > s.index + 1 && !rows[i - 1].auto) Head("Autoplay", "Similar songs, chosen by genre, mood and tempo") }
                    val row = @Composable { TrackRow(r.track, trailing = { if (i > s.index) DragHandle(re, r.uid) { drop(r.uid) } else IconBtn(R.drawable.ic_dots_three, "Options", tint = c.text2) { trackMenu(app, r.track) } }) { if (i == s.index) e.toggle() else e.jumpTo(e.queue.value.indexOfFirst { it.uid == r.uid }) } }
                    if (i == s.index) row() else SwipeAway({ remove(app, r) }) { row() }
                }
            }
            if (s.index == rows.lastIndex) item("end") { T(if (prefs.autoplay) "Similar songs will be added when this one is almost over." else "The queue ends here. Turn on Autoplay to keep going.", Type.sub, c.text2, Modifier.padding(24.dp)) }
        }
    }
}

private fun remove(app: AppState, r: QueueItem) { val i = app.engine.queue.value.indexOfFirst { it.uid == r.uid }; if (i >= 0) { app.engine.removeAt(i); app.say("Removed from queue", "Undo") { app.engine.insertAt(i, r) } } }
@Composable private fun Head(t: String, sub: String?) = Column(Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp)) { T(t, Type.head); if (sub != null) T(sub, Type.sub, Bd.colors.text2, lines = 1) }
