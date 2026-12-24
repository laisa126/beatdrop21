package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.ui.*
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen() {
    val app = LocalApp.current; val g = app.g; val c = Bd.colors; val entries by remember { g.library.dao.downloadEntries() }.collectAsStateWithLifecycle(emptyList()); val live by g.downloads.live.collectAsStateWithLifecycle(); val waiting by g.downloads.waiting.collectAsStateWithLifecycle(); val prefs = LocalPrefs.current
    val sort = prefs.sorts["downloads"] ?: SortSpec(); val active = entries.filter { it.dl.state != DlState.DONE }.sortedBy { it.dl.createdAt }; val finished = entries.filter { it.dl.state == DlState.DONE }
    val done = remember(finished, sort) { finished.map { it.row.copy(sizeBytes = it.dl.bytes, addedAt = it.dl.finishedAt) }.sortedWith(sort) }; val bytes = finished.sumOf { it.dl.bytes }; val room = remember(finished.size) { g.downloads.dir.let { it.usableSpace to it.totalSpace } }
    Page("Downloads", back = false, actions = { GlassIcon(R.drawable.ic_hard_drive, "Storage") { app.go("storage") } }) {
        item("space") {
            Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().frost().padding(16.dp)) {
                T("${bytes.asBytes()} downloaded", Type.head)
                val used = (room.second - room.first).coerceAtLeast(0); val f = if (room.second > 0) used.toFloat() / room.second else 0f; val mine = if (room.second > 0) (bytes.toFloat() / room.second).coerceAtLeast(if (bytes > 0) 0.008f else 0f) else 0f
                Row(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(c.line)) { if (mine > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(mine).background(c.accent)); Box(Modifier.fillMaxHeight().fillMaxWidth((f - mine).coerceIn(0f, 1f)).background(c.text3)) }
                T("${room.first.asBytes()} free on this phone", Type.sub, c.text2)
            }
        }
        if (active.isNotEmpty()) {
            val going = active.any { it.dl.state == DlState.RUNNING || it.dl.state == DlState.QUEUED }
            item("a-h") { Section("In progress", waiting ?: plural(active.size, "song"), if (going) "Pause all" else "Resume all") { if (going) g.downloads.pauseAll() else g.downloads.resumeAll() } }
            items(active, { "a" + it.row.key }) { e ->
                val d = e.dl; val at = live[d.trackKey] ?: (d.bytes to d.total)
                TrackRow(e.row.track, Modifier.animateItem(), detail = when (d.state) { DlState.RUNNING -> if (at.second > 0) "${at.first.asBytes()} of ${at.second.asBytes()}" else at.first.asBytes(); DlState.PAUSED -> "Paused at ${at.first.asBytes()}"; DlState.FAILED -> d.error ?: "Failed"; else -> waiting ?: "In the queue" }, trailing = {
                    IconBtn(when (d.state) { DlState.RUNNING, DlState.QUEUED -> R.drawable.ic_pause_fill; DlState.PAUSED -> R.drawable.ic_play_fill; else -> R.drawable.ic_arrow_clockwise }, when (d.state) { DlState.RUNNING, DlState.QUEUED -> "Pause"; DlState.PAUSED -> "Resume"; else -> "Try again" }, size = 19.dp) { if (d.state == DlState.RUNNING || d.state == DlState.QUEUED) g.downloads.pause(d.trackKey) else g.downloads.resume(d.trackKey) }
                    IconBtn(R.drawable.ic_x, "Cancel download", size = 18.dp, tint = c.text2) { g.downloads.remove(d.trackKey); app.say("Download cancelled") }
                }, onMenu = { trackMenu(app, e.row.track) { if (d.state == DlState.QUEUED) MenuRow(R.drawable.ic_arrow_up, "Download next") { app.closeSheet(); g.downloads.moveToTop(d.trackKey) } } }) { app.play(listOf(e.row.track), 0, "Downloads") }
            }
        }
        if (done.isEmpty() && active.isEmpty()) item("none") { Empty(R.drawable.ic_arrow_circle_down, "Nothing downloaded", "Look for the download button on songs whose artist allows it. Every Internet Archive album and podcast episode can be downloaded.", "Browse free albums") { app.go("shelf/fresh") } }
        if (done.isNotEmpty()) {
            val groups = finished.filter { it.dl.groupId != null && it.dl.groupId.startsWith("playlist:").not() }.groupBy { it.dl.groupId!! }.filter { it.value.size > 1 }
            if (groups.isNotEmpty()) { item("g-h") { Section("Albums") }; items(groups.toList(), { "g" + it.first }) { (id, l) -> MediaRow(art(l[0].row.track), l[0].dl.groupTitle.orEmpty(), "${plural(l.size, "song")}  ${l.sumOf { it.dl.bytes }.asBytes()}", icon = R.drawable.ic_vinyl_record, trailing = { IconBtn(R.drawable.ic_trash, "Delete ${l[0].dl.groupTitle}", size = 19.dp, tint = c.text3) { ask(app, "Delete ${l[0].dl.groupTitle}?", "${plural(l.size, "file")} will be removed from this phone.", "Delete") { l.forEach { g.downloads.remove(it.dl.trackKey) } } } }) { app.play(l.map { it.row.track }, 0, l[0].dl.groupTitle) } } }
            item("d-h") { Section("Songs", plural(done.size, "song"), sort.key.label) { sortSheet(app, "downloads", listOf(SortKey.ADDED, SortKey.TITLE, SortKey.ARTIST, SortKey.ALBUM, SortKey.SIZE, SortKey.DURATION, SortKey.PLAYS)) } }
            item("d-p") { PlayBar(done.map { it.track }, "Downloads", Modifier.padding(bottom = 8.dp)) }
            val list = done.map { it.track }
            items(done, { "d" + it.key }) { r -> SwipeAway({ ask(app, "Delete this download?", r.title, "Delete") { g.downloads.remove(r.key) } }) { TrackRow(r.track, Modifier.animateItem(), detail = "${r.artist}, ${g.downloads.all.value[r.key]?.format?.uppercase() ?: ""} ${r.sizeBytes.asBytes()}") { app.play(list, list.indexOfFirst { it.key == r.key }, "Downloads") } } }
        }
    }
}

@Composable
fun StorageScreen() {
    val app = LocalApp.current; val g = app.g; val prefs = LocalPrefs.current; val dls by g.downloads.all.collectAsStateWithLifecycle(); var tick by remember { mutableIntStateOf(0) }
    val sizes by produceState(listOf(0L, 0L, 0L, 0L), tick, dls.size) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { listOf(g.sources.cache.cacheSpace, coil.Coil.imageLoader(app.g.app).diskCache?.size ?: 0, g.http.cacheSize(), g.library.dao.lyricsBytes()) } }
    fun clear(what: String, f: suspend () -> Unit) = ask(app, "Clear $what?", "BeatDrop will fetch it again when needed.", "Clear") { app.scope.launch(kotlinx.coroutines.Dispatchers.IO) { f(); tick++ } }
    Page("Storage") {
        item { Group { val b = dls.values.filter { it.state == DlState.DONE }.sumOf { it.bytes }; Row1("Downloads", "${b.asBytes()}, ${plural(dls.values.count { it.state == DlState.DONE }, "song")}", R.drawable.ic_arrow_circle_down) { app.go("downloads") }; Row1("Delete all downloads", null, R.drawable.ic_trash, danger = true, enabled = dls.isNotEmpty()) { ask(app, "Delete all downloads?", "Every downloaded song will be removed from this phone.", "Delete all") { g.downloads.removeAll() } } } }
        item { Group("Temporary files") { Row1("Streaming cache", sizes[0].asBytes(), R.drawable.ic_broadcast) { clear("the streaming cache") { g.sources.clear() } }; Row1("Artwork", sizes[1].asBytes(), R.drawable.ic_image) { clear("saved artwork") { coil.Coil.imageLoader(app.g.app).diskCache?.clear() } }; Row1("Search and page data", sizes[2].asBytes(), R.drawable.ic_globe) { clear("page data") { g.http.clearCache() } }; Row1("Saved lyrics", sizes[3].asBytes(), R.drawable.ic_quotes) { clear("saved lyrics") { g.library.dao.clearLyrics() } } } }
        item { Group("Streaming cache limit") { Column(Modifier.padding(16.dp)) { T("Recently streamed songs replay without using data. This cache is temporary and is separate from downloads.", Type.sub, Bd.colors.text2); FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { listOf(128, 256, 512, 1024, 2048).forEach { m -> Chip(if (m < 1024) "$m MB" else "${m / 1024} GB", prefs.streamCacheMb == m) { g.settings.update { it.copy(streamCacheMb = m) } } } } } } }
    }
}
