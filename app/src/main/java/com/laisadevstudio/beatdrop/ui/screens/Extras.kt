package com.laisadevstudio.beatdrop.ui.screens

import android.Manifest
import android.os.Build
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.ui.*
import com.laisadevstudio.beatdrop.ui.player.Spinner
import kotlinx.coroutines.delay

/** Plays a video preview with its own controls. The music pauses first and stays paused afterwards. */
@Composable
fun VideoScreen() {
    val app = LocalApp.current; val t = app.videoTrack; val context = LocalContext.current; val view = LocalView.current
    if (t?.videoUrl == null) { Page("Video") { item { Empty(R.drawable.ic_film_strip, "No video selected", "Open a video from Search.") } }; return }
    var playing by remember { mutableStateOf(true) }; var busy by remember { mutableStateOf(true) }; var ratio by remember { mutableFloatStateOf(16 / 9f) }; var pos by remember { mutableLongStateOf(0) }; var dur by remember { mutableLongStateOf(1) }; var shown by remember { mutableStateOf(true) }; var error by remember { mutableStateOf<String?>(null) }; var touch by remember { mutableIntStateOf(0) }
    val player = remember(t.key) { ExoPlayer.Builder(context).build().apply { setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true); setMediaItem(MediaItem.fromUri(t.videoUrl)); prepare(); playWhenReady = true } }
    DisposableEffect(player) {
        app.engine.pause(); view.keepScreenOn = true
        val l = object : Player.Listener { override fun onEvents(p: Player, e: Player.Events) { playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED; busy = p.playbackState == Player.STATE_BUFFERING; dur = p.duration.coerceAtLeast(1) }; override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) ratio = v.width * v.pixelWidthHeightRatio / v.height }; override fun onPlayerError(e: PlaybackException) { error = "This video couldn't be played." } }
        player.addListener(l); onDispose { view.keepScreenOn = false; player.release() }
    }
    LaunchedEffect(player) { while (true) { pos = player.currentPosition; delay(200) } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { player.pause() }
    LaunchedEffect(shown, playing, touch) { if (shown && playing) { delay(3200); shown = false } }
    fun toggle() { touch++; if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); if (player.playWhenReady && playing) player.pause() else player.play() }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Show or hide controls") { shown = !shown }, Alignment.Center) {
        AndroidView({ SurfaceView(it) }, Modifier.aspectRatio(ratio), update = { player.setVideoSurfaceView(it) })
        if (error != null) Column(horizontalAlignment = Alignment.CenterHorizontally) { T(error!!, Type.head, Color.White); Btn("Try again", modifier = Modifier.padding(top = 14.dp)) { error = null; player.prepare(); player.play() } } else if (busy) Spinner(44.dp, Color.White)
        AnimatedVisibility(shown || error != null, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn(R.drawable.ic_caret_left, "Back", tint = Color.White) { app.nav.popBackStack() }; Column(Modifier.weight(1f).padding(horizontal = 8.dp)) { T(t.title, Type.head, Color.White, lines = 1); T("${t.artist}, official preview", Type.sub, Color.White.copy(alpha = 0.75f), lines = 1) }; t.webUrl?.let { u -> IconBtn(R.drawable.ic_arrow_square_out, "Watch in full on Apple Music", tint = Color.White) { player.pause(); app.browse(u) } } }
                if (!busy && error == null) Box(Modifier.align(Alignment.Center).size(78.dp).tap(0.88f, label = if (playing) "Pause" else "Play") { toggle() }.clip(CircleShape).background(Color.White.copy(alpha = 0.2f)), Alignment.Center) { PlayPause(playing, 38.dp, Color.White) }
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) { T(pos.asTime(), Type.cap, Color.White); Slider((pos.toFloat() / dur).coerceIn(0f, 1f), Modifier.weight(1f).padding(horizontal = 12.dp), "Position", color = Color.White, onDrag = { touch++ }) { player.seekTo((it * dur).toLong()) }; T(dur.asTime(), Type.cap, Color.White) }
            }
        }
    }
}

/** First run: what the app is, which sources to use, what you like, and why each permission helps. */
@Composable
fun Onboarding() {
    val app = LocalApp.current; val g = app.g; val p = LocalPrefs.current; val c = Bd.colors; var step by remember { mutableIntStateOf(0) }; val still = Bd.still
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r[g.scanner.permission] == true || g.scanner.allowed) g.scanner.scan(); g.settings.update { it.copy(onboarded = true) } }
    fun finish() = g.settings.update { it.copy(onboarded = true) }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp).height(44.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { if (step > 0) IconBtn(R.drawable.ic_caret_left, "Back") { step-- }; repeat(4) { Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(if (it <= step) c.accent else c.line)) } }
        AnimatedContent(step, Modifier.weight(1f), transitionSpec = { if (still) fadeIn() togetherWith fadeOut() else { val d = if (targetState > initialState) 1 else -1; (slideInHorizontally(Motion.soft()) { it / 4 * d } + fadeIn()) togetherWith (slideOutHorizontally(Motion.soft()) { -it / 4 * d } + fadeOut()) } }, label = "step") { s ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 26.dp)) {
                when (s) {
                    0 -> { Box(Modifier.size(92.dp).clip(RoundedCornerShape(26.dp)).background(Color(0xFFFF4F3A)), Alignment.Center) { Ic(R.drawable.ic_mark, 54.dp, Color.White) }; T("Welcome to BeatDrop", Type.hero, modifier = Modifier.padding(top = 26.dp)); T("Your own files, full songs from independent artists, free Creative Commons albums, live radio and podcasts, in one player. There is no account to create.", Type.body.copy(fontSize = Type.head.fontSize, lineHeight = Type.body.lineHeight * 1.1f), c.text2, Modifier.padding(top = 12.dp)); T("Chart hits appear as official 30 second previews, because full versions need a licensed subscription.", Type.body, c.text2, Modifier.padding(top = 14.dp)) }
                    1 -> { T("Choose your sources", Type.hero); T("You can change this in Settings at any time.", Type.body, c.text2, Modifier.padding(top = 8.dp, bottom = 18.dp)); Column(Modifier.frost()) { g.catalog.providers.forEach { x -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(end = 12.dp)) { T(x.source.label, Type.head); T(x.about, Type.sub, c.text2) }; Switch(x.source in p.sources, x.source.label) { v -> g.settings.update { it.copy(sources = if (v) it.sources + x.source else it.sources - x.source) } } } } } }
                    2 -> { T("What do you like?", Type.hero); T("Pick a few genres to start your mixes. They improve as you listen.", Type.body, c.text2, Modifier.padding(top = 8.dp, bottom = 20.dp)); FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) { Genres.all.forEach { x -> Chip(x, x in p.genres) { g.settings.update { it.copy(genres = if (x in it.genres) it.genres - x else it.genres + x) } } } } }
                    else -> { T("Two permissions", Type.hero); T("Both are optional. BeatDrop works without them.", Type.body, c.text2, Modifier.padding(top = 8.dp, bottom = 20.dp)); listOf(Triple(R.drawable.ic_folder_fill, "Music on this phone", "Lets BeatDrop find and play your audio files. Nothing is uploaded."), Triple(R.drawable.ic_bell_fill, "Notifications", "Shows playback controls and download progress outside the app.")).forEach { (i, a, b) -> Row(Modifier.padding(vertical = 6.dp).fillMaxWidth().frost().padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Ic(i, 28.dp, c.accent); Column(Modifier.padding(start = 16.dp)) { T(a, Type.head); T(b, Type.sub, c.text2) } } } }
                }
            }
        }
        if (step < 3) Btn(if (step == 0) "Get started" else "Continue", modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp), enabled = step != 1 || p.sources.isNotEmpty()) { step++ }
        else { Btn("Allow and finish", modifier = Modifier.fillMaxWidth()) { ask.launch(listOfNotNull(g.scanner.permission, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray()) }; Btn("Not now", modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), primary = false) { finish() } }
    }
}
