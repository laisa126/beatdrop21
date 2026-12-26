package com.laisadevstudio.beatdrop.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.laisadevstudio.beatdrop.Graph
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.DlState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class Sheet(val id: Long, val tall: Boolean, val content: @Composable ColumnScope.() -> Unit) { var closing by mutableStateOf(false) }
data class Toast(val id: Long, val text: String, val action: String? = null, val run: (() -> Unit)? = null)
enum class Pane { ART, LYRICS, QUEUE }

/** What screens need in order to act: navigation, sheets, messages and playback. */
@Stable
class AppState(val g: Graph, val nav: NavHostController, val scope: CoroutineScope, private val context: Context) {
    val engine get() = g.engine
    val library get() = g.library

    // Sheets
    val sheets = mutableStateListOf<Sheet>()
    private var ids = 0L
    fun sheet(tall: Boolean = false, content: @Composable ColumnScope.() -> Unit) { sheets += Sheet(++ids, tall, content) }
    fun closeSheet() { sheets.lastOrNull { !it.closing }?.closing = true }
    fun swapSheet(tall: Boolean = false, content: @Composable ColumnScope.() -> Unit) { closeSheet(); sheet(tall, content) }

    // Messages
    var toast by mutableStateOf<Toast?>(null); private set
    private var toastJob: Job? = null
    fun say(text: String, action: String? = null, run: (() -> Unit)? = null) { toast = Toast(++ids, text, action, run); toastJob?.cancel(); toastJob = scope.launch { delay(if (action != null) 5000 else 2600); toast = null } }
    fun hideToast() { toast = null }

    // Player sheet: 0 = mini, 1 = full screen
    val expand = Animatable(0f)
    var pane by mutableStateOf(Pane.ART)
    var still = false
    fun openPlayer(p: Pane = Pane.ART) { pane = p; scope.launch { expand.animateTo(1f, Motion.soft(still)) } }
    fun closePlayer() { scope.launch { expand.animateTo(0f, Motion.soft(still)) } }

    fun go(route: String) { closePlayer(); sheets.forEach { it.closing = true }; nav.navigate(route) { launchSingleTop = true } }
    fun open(a: Album) { g.catalog.albumHints.getOrPut(a.id) { a.copy(tracks = emptyList()) }; go("album/" + Uri.encode(a.id)) }
    fun open(a: Artist) { g.catalog.artistHints.getOrPut(a.id) { a }; go("artist/" + Uri.encode(a.id)) }
    fun openArtist(t: Track) { val id = t.artistId ?: "local:${t.artist}"; if (t.source == Source.PODCAST) t.albumId?.let { go("album/" + Uri.encode(it)) } else if (t.source == Source.RADIO) go("radio") else open(Artist(id, t.artist, t.source, t.artwork)) }
    fun openAlbum(t: Track) { t.albumId?.let { open(Album(it, t.album.orEmpty(), t.artist, t.source, artwork = t.artwork)) } }

    // Playback
    fun playable(t: Track) = g.offline(t) || g.net.now.online
    fun play(list: List<Track>, index: Int, from: String? = null) {
        val t = list.getOrNull(index) ?: return
        if (t.isPreview && g.settings.now.stripPreviews) { say("Preview songs are hidden. Choose a full track."); return }
        if (t.videoUrl != null) { video(t); return }
        if (!playable(t)) { say("You're offline. This song isn't downloaded."); return }
        if (engine.current?.track?.key == t.key) { engine.toggle(); return }
        // Offline, only queue what can really play.
        engine.play(if (g.net.now.online) list else list.filter(g::offline), if (g.net.now.online) index else list.filter(g::offline).indexOfFirst { it.key == t.key }, from)
    }
    fun playAll(list: List<Track>, from: String?, shuffle: Boolean) {
        val l = if (g.net.now.online) list else list.filter(g::offline)
        if (l.isEmpty()) say(if (list.isEmpty()) "There's nothing to play here yet" else "You're offline and none of these songs are downloaded") else { if (!shuffle) engine.setShuffle(false); engine.play(l, 0, from, shuffle) }
    }
    var videoTrack by mutableStateOf<Track?>(null)
    fun video(t: Track) { if (!g.net.now.online) say("You're offline. Videos need a connection.") else { videoTrack = t; go("video") } }

    fun like(t: Track) { val on = t.key !in library.likedKeys.value; library.toggleLike(t); say(if (on) "Added to favorites" else "Removed from favorites") }

    fun download(list: List<Track>, id: String? = null, title: String? = null) {
        val can = list.filter { it.canDownload }
        if (can.isEmpty()) { say(if (list.any { it.isPreview }) "Previews can't be downloaded" else if (list.all { it.isLocal }) "Already on this device" else "The artist hasn't allowed downloads for this"); return }
        val n = g.downloads.enqueue(can, id, title)
        val skipped = list.size - can.size
        say(when { n == 0 -> "Already downloaded or in the queue"; skipped > 0 -> "Downloading $n. ${plural(skipped, "song")} can't be downloaded."; else -> "Downloading ${plural(n, "song")}" }, "View") { go("downloads") }
    }
    fun downloadState(key: String): DlState? = g.downloads.all.value[key]?.state

    fun share(title: String, text: String) { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text), "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun shareTrack(t: Track) = if (t.isLocal) runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(t.localUri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share song").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { say("Couldn't share that file") }.let { } else share(t.title, listOfNotNull("${t.title} by ${t.artist}", t.webUrl).joinToString("\n"))
    fun browse(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { say("No app can open that link") } }
}

val LocalApp = staticCompositionLocalOf<AppState> { error("No app state") }

sealed interface Load<out T> { data object Busy : Load<Nothing>; data class Ok<T>(val value: T) : Load<T>; data class Failed(val message: String) : Load<Nothing> }

/** Loads a page once per back-stack entry and survives rotation. */
class PageModel<T>(private val load: suspend () -> T) : ViewModel() {
    private val _s = MutableStateFlow<Load<T>>(Load.Busy)
    val state: StateFlow<Load<T>> = _s
    init { retry() }
    fun retry() { _s.value = Load.Busy; viewModelScope.launch { _s.value = try { Load.Ok(load()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Load.Failed(friendly(e)) } } }
}

fun friendly(e: Throwable): String = when (e) {
    is java.net.UnknownHostException, is java.net.ConnectException -> "No connection. Check your internet and try again."
    is java.net.SocketTimeoutException -> "The source took too long to answer."
    is com.laisadevstudio.beatdrop.data.HttpError -> if (e.code == 404) "This page is no longer available." else "The source answered with an error (${e.code})."
    else -> e.message ?: "Something went wrong."
}
