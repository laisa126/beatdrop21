package com.laisadevstudio.beatdrop.ui.screens

import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.playback.Sleep
import com.laisadevstudio.beatdrop.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SheetTrack(t: Track) = Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Cover(art(t), t.title, Modifier.size(56.dp), px = 180); Column(Modifier.padding(start = 14.dp)) { T(t.title, Type.head, lines = 2); T(listOf(t.artist, t.source.label).distinct().joinToString("  "), Type.sub, Bd.colors.text2, lines = 1) }
}

fun trackMenu(app: AppState, t: Track, inPlayer: Boolean = false, extra: (@Composable () -> Unit)? = null) = app.sheet(tall = true) {
    val liked by app.library.likedKeys.collectAsStateWithLifecycle(); val dls by app.g.downloads.all.collectAsStateWithLifecycle(); val dl = dls[t.key]; val row by app.library.dao.trackFlow(t.key).collectAsStateWithLifecycle(null); val c = Bd.colors
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/*")) { uri -> if (uri != null) app.scope.launch { runCatching { withContext(Dispatchers.IO) { val f = app.g.downloads.file(t.key) ?: throw java.io.IOException("The file is missing"); app.g.app.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } } } }.onSuccess { app.say("Saved a copy") }.onFailure { app.say(friendly(it)) }; app.closeSheet() } }
    SheetTrack(t)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        extra?.invoke()
        if (t.videoUrl == null) {
            if (!inPlayer) { MenuRow(R.drawable.ic_arrow_bend_down_right, "Play next") { app.closeSheet(); app.engine.playNext(listOf(t)) }; MenuRow(R.drawable.ic_queue, "Add to queue") { app.closeSheet(); app.engine.addToQueue(listOf(t)) } }
            MenuRow(if (t.key in liked) R.drawable.ic_heart_fill else R.drawable.ic_heart, if (t.key in liked) "Remove from favorites" else "Add to favorites", tint = if (t.key in liked) c.accent else c.text) { app.closeSheet(); app.like(t) }
            MenuRow(R.drawable.ic_playlist, "Add to a playlist") { app.swapSheet(true) { AddToPlaylist(listOf(t)) } }
            if (!t.isLocal) when {
                dl?.state == DlState.DONE -> { MenuRow(R.drawable.ic_file_arrow_down, "Save a copy to a folder", "${dl.format?.uppercase()}, ${dl.bytes.asBytes()}") { save.launch("${t.artist} - ${t.title}.${dl.format}".replace(Regex("[\\\\/:*?\"<>|]"), "_")) }; MenuRow(R.drawable.ic_trash, "Delete download", tint = c.danger) { app.closeSheet(); app.g.downloads.remove(t.key); app.say("Download deleted") } }
                dl != null -> MenuRow(R.drawable.ic_arrow_circle_down, "View download") { app.go("downloads") }
                t.canDownload -> MenuRow(R.drawable.ic_arrow_circle_down, "Download", t.license?.let { "Licence: $it" }) { app.closeSheet(); app.download(listOf(t)) }
                else -> MenuRow(R.drawable.ic_arrow_circle_down, "Download", if (t.isPreview) "Not available: this is a 30 second preview" else if (t.isLive) "Not available for live radio" else "The artist hasn't allowed downloads", enabled = false) {}
            }
            if (row?.inLibrary == true && !t.isLocal) MenuRow(R.drawable.ic_minus_circle, "Remove from library") { app.closeSheet(); app.scope.launch { app.library.removeFromLibrary(t.key); app.say("Removed from library") } } else if (row?.inLibrary != true && !t.isLocal) MenuRow(R.drawable.ic_plus_circle, "Add to library") { app.closeSheet(); app.scope.launch { app.library.addToLibrary(listOf(t)); app.say("Added to library") } }
        } else MenuRow(R.drawable.ic_film_strip, "Watch preview") { app.video(t) }
        MenuRow(R.drawable.ic_user, if (t.source == Source.RADIO) "All stations" else if (t.source == Source.PODCAST) "Go to show" else "Go to artist", t.artist) { app.openArtist(t) }
        if (t.albumId != null && t.source != Source.PODCAST) MenuRow(R.drawable.ic_vinyl_record, "Go to album", t.album) { app.openAlbum(t) }
        MenuRow(R.drawable.ic_share_network, "Share") { app.closeSheet(); app.shareTrack(t) }
        t.webUrl?.let { u -> MenuRow(R.drawable.ic_arrow_square_out, if (t.isPreview) "Play the full song in ${if (t.source == Source.DEEZER) "Deezer" else "Apple Music"}" else "Open source page") { app.closeSheet(); app.browse(u) } }
        MenuRow(R.drawable.ic_info, "Details") { app.swapSheet(true) { TrackDetails(t) } }
        if (row != null) MenuRow(R.drawable.ic_pencil_simple, "Edit details", "Changes stay in BeatDrop; the file isn't modified") { app.swapSheet(true) { EditTrack(row!!.track) } }
        if (t.isLocal) MenuRow(R.drawable.ic_folder_minus, "Hide this folder", t.folder?.substringAfterLast('/')) { app.closeSheet(); t.folder?.let { f -> app.g.settings.update { it.copy(excludedFolders = it.excludedFolders + f) }; app.g.scanner.scan(); app.say("Folder hidden. Undo it in Settings, Library.") } }
        Spacer(Modifier.height(8.dp))
    }
}

fun albumMenu(app: AppState, a: Album) = app.sheet {
    var busy by remember { mutableStateOf(false) }; val saved by app.library.dao.isSaved(a.id).collectAsStateWithLifecycle(false)
    fun with(f: (List<Track>) -> Unit) { busy = true; app.scope.launch { runCatching { a.tracks.ifEmpty { app.g.catalog.album(a.id).tracks } }.onSuccess { app.closeSheet(); f(it) }.onFailure { app.say(friendly(it)) }; busy = false } }
    Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) { Cover(art(a.artwork), a.title, Modifier.size(56.dp), px = 180, icon = R.drawable.ic_vinyl_record); Column(Modifier.padding(start = 14.dp)) { T(a.title, Type.head, lines = 2); T("${a.kind.label}  ${a.artist}", Type.sub, Bd.colors.text2, lines = 1) } }
    MenuRow(R.drawable.ic_play, "Play", enabled = !busy) { with { app.playAll(it, a.title, false) } }
    MenuRow(R.drawable.ic_shuffle, "Shuffle", enabled = !busy) { with { app.playAll(it, a.title, true) } }
    MenuRow(R.drawable.ic_arrow_bend_down_right, "Play next", enabled = !busy) { with { app.engine.playNext(it) } }
    MenuRow(R.drawable.ic_queue, "Add to queue", enabled = !busy) { with { app.engine.addToQueue(it) } }
    MenuRow(R.drawable.ic_playlist, "Add to a playlist", enabled = !busy) { with { l -> app.sheet(true) { AddToPlaylist(l) } } }
    if (!a.isPreview && a.source != Source.LOCAL) MenuRow(R.drawable.ic_arrow_circle_down, "Download", enabled = !busy) { with { app.download(it, a.id, a.title) } }
    if (a.kind != CollectionKind.MIX && a.source != Source.LOCAL) MenuRow(if (saved) R.drawable.ic_check_circle_fill else R.drawable.ic_plus_circle, if (saved) "Remove from library" else "Save to library") { app.closeSheet(); app.scope.launch { app.library.toggleSave(a, saved); app.say(if (saved) "Removed from library" else "Saved to library") } }
    a.webUrl?.let { u -> MenuRow(R.drawable.ic_share_network, "Share") { app.closeSheet(); app.share(a.title, "${a.title} by ${a.artist}\n$u") } }
}

@Composable
fun ColumnScope.AddToPlaylist(tracks: List<Track>) {
    val app = LocalApp.current; val lists by app.library.playlists.collectAsStateWithLifecycle()
    SheetTitle("Add to a playlist", if (tracks.size > 1) plural(tracks.size, "song") else tracks.firstOrNull()?.title)
    MenuRow(R.drawable.ic_plus, "New playlist", tint = Bd.colors.accent) { app.swapSheet { NewPlaylist(tracks) } }
    LazyColumn(Modifier.weight(1f, false)) { items(lists.filter { it.row.smart == null }, { it.row.id }) { p -> PlaylistRowItem(p) { app.closeSheet(); app.scope.launch { val n = app.library.addTo(p.row.id, tracks); app.say(if (n == 0) "Already in ${p.row.name}" else "Added ${plural(n, "song")} to ${p.row.name}", "Open") { app.go("playlist/${p.row.id}") } } } } }
}

@Composable
fun NewPlaylist(tracks: List<Track> = emptyList(), editing: PlaylistRow? = null) {
    val app = LocalApp.current; var name by remember { mutableStateOf(editing?.name.orEmpty()) }; var about by remember { mutableStateOf(editing?.description.orEmpty()) }; var cover by remember { mutableStateOf(editing?.artwork) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) app.scope.launch { copyImage(app, uri, "cover")?.let { cover = it } ?: app.say("Couldn't read that picture") } }
    SheetTitle(if (editing != null) "Edit playlist" else "New playlist", if (tracks.isNotEmpty()) "Starts with ${plural(tracks.size, "song")}" else null)
    Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(84.dp).tap(label = "Choose a cover") { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Cover(cover, name.ifEmpty { "New" }, Modifier.fillMaxSize(), RoundedCornerShape(14.dp), 260, R.drawable.ic_image) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { Field(name, "Name") { name = it }; Field(about, "Description") { about = it } }
    }
    if (cover != null) MenuRow(R.drawable.ic_x, "Use the automatic cover") { cover = null }
    Btn(if (editing != null) "Save" else "Create", modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), enabled = name.isNotBlank()) {
        app.closeSheet(); app.scope.launch { if (editing != null) app.library.updatePlaylist(editing.id) { it.copy(name = name.trim(), description = about.trim(), artwork = cover) } else { val id = app.library.createPlaylist(name, tracks, about.trim(), cover); app.say("Created $name", "Open") { app.go("playlist/$id") } } }
    }
}

/** Copies a picked picture into app storage, because picker access ends with the session. */
suspend fun copyImage(app: AppState, uri: Uri, prefix: String): String? = withContext(Dispatchers.IO) {
    runCatching { val dir = File(app.g.app.filesDir, "images").apply { mkdirs() }; val f = File(dir, "$prefix-${System.currentTimeMillis()}.jpg"); app.g.app.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }; f.path }.getOrNull()
}

@Composable
fun ColumnScope.SmartPlaylist() {
    val app = LocalApp.current; var kind by remember { mutableStateOf(SmartRule.Kind.MOST_PLAYED) }; var value by remember { mutableStateOf("") }; var name by remember { mutableStateOf("") }; var limit by remember { mutableIntStateOf(50) }
    SheetTitle("Smart playlist", "Updates itself from your library and listening")
    Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState())) {
        FlowRow(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { SmartRule.Kind.entries.forEach { k -> Chip(k.label, k == kind) { kind = k } } }
        if (kind.needsValue) Field(value, if (kind == SmartRule.Kind.BPM_ABOVE) "BPM, for example 120" else "Text to match", Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp), number = kind == SmartRule.Kind.BPM_ABOVE) { value = it }
        Row(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { T("Up to", color = Bd.colors.text2); listOf(25, 50, 100, 200).forEach { n -> Chip("$n", n == limit) { limit = n } } }
        Field(name, "Name (optional)", Modifier.padding(horizontal = 24.dp)) { name = it }
    }
    val title = name.ifBlank { if (kind.needsValue) "${kind.label} $value" else kind.label }
    Btn("Create", modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), enabled = !kind.needsValue || value.isNotBlank()) { app.closeSheet(); app.scope.launch { val id = app.library.createPlaylist(title, smart = SmartRule(kind, value.trim(), limit)); app.go("playlist/$id") } }
}

@Composable
private fun TrackDetails(t: Track) {
    val app = LocalApp.current; val row by app.library.dao.trackFlow(t.key).collectAsStateWithLifecycle(null); val dl = app.g.downloads.all.value[t.key]
    SheetTitle("Details", t.title)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        @Composable fun line(k: String, v: String?) { if (!v.isNullOrBlank()) Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) { T(k, Type.sub, Bd.colors.text2, Modifier.width(118.dp)); T(v, Type.sub, modifier = Modifier.weight(1f)) } }
        line("Artist", t.artist); line("Album", t.album); line("Genre", t.genre); line("Mood", t.mood); line("Year", t.year.takeIf { it > 0 }?.toString()); line("Length", t.durationMs.takeIf { it > 0 }?.asTime()); line("Tempo", t.bpm.takeIf { it > 0 }?.let { "$it BPM" }); line("Key", t.musicalKey); line("ISRC", t.isrc)
        line("Source", t.source.label); line("Playback", when (t.access) { Access.FULL -> "Full song"; Access.PREVIEW -> "30 second preview"; Access.LIVE -> "Live stream" }); line("Licence", t.license); line("Folder", t.folder)
        line("Formats", t.streams.map { listOfNotNull(it.format.uppercase(), if (it.lossless) "lossless" else it.kbps.takeIf { k -> k > 0 }?.let { k -> "$k kbps" }).joinToString(" ") }.distinct().joinToString(", ")); line("Downloaded", dl?.takeIf { it.state == DlState.DONE }?.let { "${it.format?.uppercase()}, ${it.bytes.asBytes()}" }); line("File size", t.sizeBytes.takeIf { it > 0 && t.isLocal }?.asBytes())
        line("Played", row?.playCount?.let { plural(it, "time") }); line("Listened", row?.listenedMs?.takeIf { it > 0 }?.asLongDuration()); t.description?.let { T(it, Type.sub, Bd.colors.text2, Modifier.padding(vertical = 10.dp)) }
    }
}

@Composable
private fun ColumnScope.EditTrack(t: Track) {
    val app = LocalApp.current; var title by remember { mutableStateOf(t.title) }; var artist by remember { mutableStateOf(t.artist) }; var album by remember { mutableStateOf(t.album.orEmpty()) }; var genre by remember { mutableStateOf(t.genre.orEmpty()) }; var year by remember { mutableStateOf(t.year.takeIf { it > 0 }?.toString().orEmpty()) }
    SheetTitle("Edit details", "Saved in BeatDrop only")
    Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), Arrangement.spacedBy(9.dp)) { listOf<Triple<String, String, (String) -> Unit>>(Triple("Title", title) { title = it }, Triple("Artist", artist) { artist = it }, Triple("Album", album) { album = it }, Triple("Genre", genre) { genre = it }, Triple("Year", year) { year = it.filter(Char::isDigit).take(4) }).forEach { (l, v, f) -> T(l, Type.cap, Bd.colors.text2); Field(v, l, number = l == "Year", onChange = f) } }
    Btn("Save", modifier = Modifier.fillMaxWidth().padding(24.dp), enabled = title.isNotBlank() && artist.isNotBlank()) { app.closeSheet(); app.scope.launch { app.library.edit(t.key) { it.copy(title = title.trim(), artist = artist.trim(), album = album.trim().ifEmpty { null }, albumId = if (it.isLocal) album.trim().ifEmpty { null }?.let { a -> "local:$a" } else it.albumId, artistId = if (it.isLocal) "local:${artist.trim()}" else it.artistId, genre = genre.trim().ifEmpty { null }, year = year.toIntOrNull() ?: 0) }; app.say("Details saved") } }
}

fun sleepSheet(app: AppState) = app.sheet {
    val s by app.engine.sleep.collectAsStateWithLifecycle(); var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }; LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }; var own by remember { mutableStateOf("") }
    SheetTitle("Sleep timer", when (val x = s) { null -> "Music fades out over the last few seconds"; is Sleep.At -> "Stops in ${(x.endsAt - now).coerceAtLeast(0).asTime()}"; Sleep.EndOfTrack -> "Stops when this song ends" })
    FlowRow(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { listOf(5, 10, 15, 30, 45, 60, 90).forEach { m -> Chip("$m min", (s as? Sleep.At)?.total == m * 60_000L) { app.engine.cancelSleep(); app.engine.sleepIn(m); app.say("Music stops in $m minutes"); app.closeSheet() } }; Chip("End of song", s == Sleep.EndOfTrack) { app.engine.cancelSleep(); app.engine.sleepAtEnd(); app.closeSheet() } }
    Row(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Field(own, "Minutes", Modifier.weight(1f), number = true) { own = it.filter(Char::isDigit).take(3) }; Btn("Set", enabled = (own.toIntOrNull() ?: 0) > 0) { app.engine.cancelSleep(); app.engine.sleepIn(own.toInt()); app.say("Music stops in $own minutes"); app.closeSheet() } }
    if (s != null) MenuRow(R.drawable.ic_x, "Turn off timer", tint = Bd.colors.danger) { app.engine.cancelSleep(); app.closeSheet() }
}

fun outputIcon(d: AudioDeviceInfo?): Int = when (d?.type) { null -> R.drawable.ic_airplay; AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 27 -> R.drawable.ic_bluetooth; AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> R.drawable.ic_headphones; AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> R.drawable.ic_device_mobile_speaker; AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.drawable.ic_usb; else -> R.drawable.ic_speaker_hifi }

fun outputSheet(app: AppState) = app.sheet {
    val context = LocalContext.current; val am = remember { context.getSystemService(AudioManager::class.java) }; val picked by app.engine.output.collectAsStateWithLifecycle()
    fun read() = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE, 26, 27, 30) }.distinctBy { it.type to it.productName.toString() }
    var devices by remember { mutableStateOf(read()) }
    DisposableEffect(Unit) { val cb = object : AudioDeviceCallback() { override fun onAudioDevicesAdded(a: Array<out AudioDeviceInfo>?) { devices = read() }; override fun onAudioDevicesRemoved(a: Array<out AudioDeviceInfo>?) { devices = read(); if (devices.none { it.id == app.engine.output.value?.id }) app.engine.setOutput(null) } }; am.registerAudioDeviceCallback(cb, null); onDispose { am.unregisterAudioDeviceCallback(cb) } }
    SheetTitle("Play on")
    MenuRow(R.drawable.ic_airplay, "Automatic", "Android picks the device you connected last", checked = picked == null) { app.engine.setOutput(null); app.closeSheet() }
    devices.forEach { d -> MenuRow(outputIcon(d), if (d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) "This phone" else d.productName.toString(), when (d.type) { AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"; AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26, 27, 30 -> "Bluetooth"; AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"; AudioDeviceInfo.TYPE_HDMI -> "HDMI"; else -> "USB or line out" }, checked = picked?.id == d.id) { app.engine.setOutput(d); app.closeSheet() } }
    MenuRow(R.drawable.ic_bluetooth, "Bluetooth settings", "Pair or connect another device") { app.closeSheet(); runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { app.say("Bluetooth settings aren't available here") } }
}

fun sortSheet(app: AppState, key: String, options: List<SortKey> = SortKey.entries, fallback: SortSpec = SortSpec()) = app.sheet {
    val prefs = LocalPrefs.current; val cur = prefs.sorts[key] ?: fallback
    fun set(s: SortSpec) = app.g.settings.update { it.copy(sorts = it.sorts + (key to s)) }
    SheetTitle("Sort by")
    Row(Modifier.padding(start = 24.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) { Chip("Ascending", cur.asc, icon = R.drawable.ic_sort_ascending) { set(cur.copy(asc = true)) }; Chip("Descending", !cur.asc, icon = R.drawable.ic_sort_descending) { set(cur.copy(asc = false)) } }
    Column(Modifier.verticalScroll(rememberScrollState())) { options.forEach { o -> MenuRow(when (o) { SortKey.TITLE -> R.drawable.ic_text_aa; SortKey.ARTIST -> R.drawable.ic_user; SortKey.ALBUM -> R.drawable.ic_vinyl_record; SortKey.ADDED -> R.drawable.ic_plus_circle; SortKey.PLAYED -> R.drawable.ic_clock_counter_clockwise; SortKey.PLAYS -> R.drawable.ic_chart_bar; SortKey.DURATION -> R.drawable.ic_timer; SortKey.YEAR -> R.drawable.ic_calendar_blank; SortKey.SIZE -> R.drawable.ic_hard_drive }, o.label, checked = o == cur.key) { set(cur.copy(key = o, asc = if (o == cur.key) cur.asc else o in setOf(SortKey.TITLE, SortKey.ARTIST, SortKey.ALBUM))); app.closeSheet() } } }
}
