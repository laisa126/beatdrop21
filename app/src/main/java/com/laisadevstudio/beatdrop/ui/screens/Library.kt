package com.laisadevstudio.beatdrop.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.ui.*
import kotlinx.coroutines.launch

private enum class Tab(val label: String) { ALL("All"), PLAYLISTS("Playlists"), FAVORITES("Favorites"), ALBUMS("Albums"), ARTISTS("Artists"), ADDED("Recently added"), PLAYED("Recently played"), MOST("Most played"), FOLDERS("Folders"), GENRES("Genres") }

/** One or two columns, following the listener's grid choice. */
private fun <T> LazyListScope.cells(list: List<T>, grid: Boolean, key: (T) -> String, row: @Composable (T) -> Unit, card: @Composable (T, androidx.compose.ui.unit.Dp) -> Unit) {
    if (!grid) items(list, { key(it) }) { row(it) }
    else items(list.chunked(2), { key(it[0]) }) { p -> BoxWithConstraints { val w = (maxWidth - 54.dp) / 2; Row(Modifier.padding(horizontal = 20.dp, vertical = 9.dp), Arrangement.spacedBy(14.dp)) { p.forEach { card(it, w) } } } }
}

@Composable
fun LibraryScreen() {
    val app = LocalApp.current; val g = app.g; val c = Bd.colors; val prefs = LocalPrefs.current; var tab by rememberSaveable { mutableIntStateOf(0) }; val t = Tab.entries[tab]; var find by rememberSaveable { mutableStateOf<String?>(null) }
    val rows by g.library.rows.collectAsStateWithLifecycle(); val lists by g.library.playlists.collectAsStateWithLifecycle(); val scan by g.scanner.status.collectAsStateWithLifecycle(); val dl by g.downloads.doneKeys.collectAsStateWithLifecycle()
    val recent by remember { g.library.dao.recent(200) }.collectAsStateWithLifecycle(emptyList()); val most by remember { g.library.dao.mostPlayed(200) }.collectAsStateWithLifecycle(emptyList())
    val savedAlbums by remember { g.library.dao.saved("album") }.collectAsStateWithLifecycle(emptyList()); val follows by remember { g.library.dao.saved("artist") }.collectAsStateWithLifecycle(emptyList())
    var allowed by remember { mutableStateOf(g.scanner.allowed) }
    val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> allowed = ok; if (ok) g.scanner.scan() else app.say("Without access, BeatDrop can't see songs on this device") }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.scope.launch { runCatching { g.backup.importPlaylist(g.backup.read(uri), "Imported playlist") }.onSuccess { (id, msg) -> app.say(msg, "Open") { app.go("playlist/$id") } }.onFailure { app.say(friendly(it)) } } }
    val sort = prefs.sorts["lib-${t.name}"] ?: when (t) { Tab.ARTISTS, Tab.ALBUMS, Tab.FOLDERS, Tab.GENRES -> SortSpec(SortKey.TITLE, true); Tab.PLAYED -> SortSpec(SortKey.PLAYED); Tab.MOST -> SortSpec(SortKey.PLAYS); else -> SortSpec() }
    val q = find.orEmpty()
    fun List<TrackRow>.match() = if (q.isBlank()) this else filter { Fuzzy.score(q, "${it.title} ${it.artist} ${it.album.orEmpty()}") > 0.55 }
    val songs = remember(rows, recent, most, t, sort, q) { when (t) { Tab.ALL -> rows; Tab.FAVORITES -> rows.filter { it.liked }; Tab.ADDED -> rows.sortedByDescending { it.addedAt }.take(200); Tab.PLAYED -> recent; Tab.MOST -> most; else -> emptyList() }.match().sortedWith(sort) }

    Page("Library", back = false, state = rememberLazyListState(), actions = {
        GlassIcon(if (find == null) R.drawable.ic_magnifying_glass else R.drawable.ic_x, if (find == null) "Search your library" else "Close search") { find = if (find == null) "" else null }
        GlassIcon(R.drawable.ic_dj, "DJ mode") { app.go("dj") }
        GlassIcon(R.drawable.ic_plus, "Create or import") { app.sheet { SheetTitle("Add to library"); MenuRow(R.drawable.ic_playlist, "New playlist") { app.swapSheet { NewPlaylist() } }; MenuRow(R.drawable.ic_sparkle, "Smart playlist", "Fills itself from rules you choose") { app.swapSheet(true) { SmartPlaylist() } }; MenuRow(R.drawable.ic_file_arrow_down, "Import a playlist", "BeatDrop .json or .m3u") { app.closeSheet(); import.launch(arrayOf("*/*")) }; MenuRow(R.drawable.ic_arrows_clockwise, "Scan this device", if (scan.at > 0) "${plural(scan.found, "song")} found last time" else null) { app.closeSheet(); if (g.scanner.allowed) g.scanner.scan() else permit.launch(g.scanner.permission) } } }
    }) {
        if (find != null) item("find") { Field(q, "Find in your library", Modifier.padding(horizontal = 20.dp), R.drawable.ic_magnifying_glass) { find = it } }
        item("tabs") { Chips(Tab.entries.map { it.label }, tab, Modifier.padding(vertical = 10.dp)) { tab = it } }
        if (!allowed && t in setOf(Tab.ALL, Tab.FOLDERS)) item("perm") { Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().frost().padding(18.dp)) { T("Play the music on this device", Type.head); T("BeatDrop needs access to audio files to list them here. They stay on your device.", Type.sub, c.text2, Modifier.padding(top = 4.dp, bottom = 14.dp)); Btn("Allow access") { permit.launch(g.scanner.permission) } } }
        if (scan.running) item("scan") { Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { com.laisadevstudio.beatdrop.ui.player.Spinner(18.dp); T(if (scan.total > 0) "Scanning ${scan.done} of ${scan.total}" else "Scanning this device", Type.sub, c.text2, Modifier.padding(start = 10.dp)) } }
        val songTab = t in setOf(Tab.ALL, Tab.FAVORITES, Tab.ADDED, Tab.PLAYED, Tab.MOST)
        item("tools") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                T(if (songTab) plural(songs.size, "song") + songs.sumOf { it.durationMs }.let { if (it > 0) ", ${it.asLongDuration()}" else "" } else "", Type.sub, c.text2, Modifier.weight(1f))
                if (t != Tab.PLAYLISTS) Row(Modifier.heightIn(min = 44.dp).tap { sortSheet(app, "lib-${t.name}", if (songTab) SortKey.entries else listOf(SortKey.TITLE, SortKey.PLAYS, SortKey.ADDED), sort) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(if (sort.asc) R.drawable.ic_sort_ascending else R.drawable.ic_sort_descending, 18.dp, c.accent); T(sort.key.label, Type.sub.copy(fontWeight = Type.head.fontWeight), c.accent, Modifier.padding(start = 6.dp)) }
                IconBtn(if (prefs.grid) R.drawable.ic_list_bullets else R.drawable.ic_squares_four, if (prefs.grid) "Show as list" else "Show as grid", tint = c.text2) { g.settings.update { it.copy(grid = !it.grid) } }
            }
        }
        if (songTab) {
            if (songs.isEmpty()) item("empty") { when { q.isNotBlank() -> Empty(R.drawable.ic_magnifying_glass, "No matches", "Nothing in this list matches \"$q\"."); t == Tab.FAVORITES -> Empty(R.drawable.ic_heart, "No favorites yet", "Tap the heart on any song, or double tap its cover while it plays."); t == Tab.PLAYED || t == Tab.MOST -> Empty(R.drawable.ic_clock_counter_clockwise, "Nothing played yet", "Songs show up here after about 30 seconds of listening."); else -> Empty(R.drawable.ic_music_notes, "Your library is empty", "Like or download songs, or scan this device.", "Find music") { app.nav.navigate("search") { launchSingleTop = true } } } }
            else { item("play") { PlayBar(songs.map { it.track }, t.label, Modifier.padding(top = 4.dp, bottom = 10.dp)) }; val list = songs.map { it.track }
                cells(songs.withIndex().toList(), prefs.grid, { "s" + it.value.key }, { (i, r) -> TrackRow(r.track, detail = when (sort.key) { SortKey.PLAYS -> "${r.artist}, ${plural(r.playCount, "play")}"; SortKey.SIZE -> if (r.sizeBytes > 0) "${r.artist}, ${r.sizeBytes.asBytes()}" else null; SortKey.YEAR -> if (r.year > 0) "${r.artist}, ${r.year}" else null; else -> null }) { app.play(list, i, t.label) } }) { (i, r), w -> Column(Modifier.width(w).tap(onLong = { trackMenu(app, r.track) }) { app.play(list, i, t.label) }) { Cover(art(r.track), r.title, Modifier.size(w), RoundedCornerShape(14.dp), 400); T(r.title, Type.head, modifier = Modifier.padding(top = 8.dp), lines = 1); T(r.artist, Type.sub, c.text2, lines = 1) } }
            }
        }
        when (t) {
            Tab.PLAYLISTS -> {
                val l = lists.filter { q.isBlank() || Fuzzy.score(q, it.row.name) > 0.55 }
                item("fav") { MediaRow(null, "Favorites", plural(rows.count { it.liked }, "song"), RoundedCornerShape(12.dp), R.drawable.ic_heart_fill) { app.go("smart/FAVORITES") } }
                if (l.isEmpty()) item("nopl") { Empty(R.drawable.ic_playlist, "No playlists yet", "Collect songs from any source, mixed with your own files.", "New playlist") { app.sheet { NewPlaylist() } } }
                cells(l, prefs.grid, { "p${it.row.id}" }, { p -> PlaylistRowItem(p) { app.go("playlist/${p.row.id}") } }) { p, w -> Column(Modifier.width(w).tap { app.go("playlist/${p.row.id}") }) { PlaylistCover(p.row, Modifier.size(w)); T(p.row.name, Type.head, modifier = Modifier.padding(top = 8.dp), lines = 1); T(if (p.row.smart != null) "Smart playlist" else plural(p.count, "song"), Type.sub, c.text2) } }
            }
            Tab.ALBUMS -> {
                val own = rows.filter { it.track.isLocal && it.album != null }.groupBy { it.album!! }.map { (n, l) -> Triple(Album("local:$n", n, l.map { it.artist }.distinct().let { if (it.size == 1) it[0] else "Various artists" }, Source.LOCAL, artwork = l[0].track.artwork, trackCount = l.size), l.sumOf { it.playCount }, l.maxOf { it.addedAt }) }
                val kept = savedAlbums.mapNotNull { s -> runCatching { Triple(AppJson.decodeFromString(Album.serializer(), s.json), 0, s.at) }.getOrNull() }
                val all = (own + kept).filter { q.isBlank() || Fuzzy.score(q, "${it.first.title} ${it.first.artist}") > 0.55 }.order(sort) { it.first.title to (it.second to it.third) }.map { it.first }
                if (all.isEmpty()) item("noal") { Empty(R.drawable.ic_vinyl_record, "No albums yet", "Save an album from its page and it stays here.") }
                cells(all, prefs.grid, { it.id }, { a -> MediaRow(art(a.artwork), a.title, listOfNotNull(a.artist, a.trackCount.takeIf { it > 0 }?.let { plural(it, "song") }).joinToString("  "), icon = R.drawable.ic_vinyl_record, preview = a.isPreview, onLong = { albumMenu(app, a) }) { app.open(a) } }) { a, w -> AlbumCard(a, width = w) }
            }
            Tab.ARTISTS -> {
                val own = rows.groupBy { it.artist }.map { (n, l) -> val x = l.firstOrNull { it.track.artistId != null }?.track; Triple(Artist(x?.artistId ?: "local:$n", n, x?.source ?: Source.LOCAL, l[0].track.artwork), l.sumOf { it.playCount } to l.size, l.maxOf { it.addedAt }) }
                val kept = follows.mapNotNull { s -> runCatching { Triple(AppJson.decodeFromString(Artist.serializer(), s.json), 0 to 0, s.at) }.getOrNull() }
                val ids = kept.map { it.first.id }.toSet(); val all = (kept + own.filter { it.first.id !in ids }).filter { q.isBlank() || Fuzzy.score(q, it.first.name) > 0.55 }.order(sort) { it.first.name to (it.second.first to it.third) }
                if (all.isEmpty()) item("noar") { Empty(R.drawable.ic_user, "No artists yet", "Follow an artist, or add their songs to your library.") }
                cells(all, prefs.grid, { it.first.id }, { (a, n, _) -> ArtistRow(a, listOfNotNull("Following".takeIf { a.id in ids }, n.second.takeIf { it > 0 }?.let { plural(it, "song") }).joinToString("  ")) { app.open(a) } }) { (a, _, _), w -> ArtistCard(a, w) }
            }
            Tab.FOLDERS -> { val l = rows.filter { it.folder != null }.groupBy { it.folder!! }.toList().filter { q.isBlank() || it.first.contains(q, true) }.order(sort) { it.first.substringAfterLast('/') to (it.second.sumOf { r -> r.playCount } to it.second.maxOf { r -> r.addedAt }) }
                if (l.isEmpty()) item("nofo") { Empty(R.drawable.ic_folder, "No folders", "Folders with audio on this device appear here after a scan.") }
                items(l, { it.first }) { (f, s) -> MediaRow(null, f.substringAfterLast('/'), "${plural(s.size, "song")}  ${f.removePrefix("/storage/emulated/0/")}", RoundedCornerShape(12.dp), R.drawable.ic_folder_fill) { app.go("folder/" + android.net.Uri.encode(f)) } } }
            Tab.GENRES -> { val l = rows.filter { !it.genre.isNullOrBlank() }.groupBy { it.genre!! }.toList().filter { q.isBlank() || it.first.contains(q, true) }.order(sort) { it.first to (it.second.sumOf { r -> r.playCount } to it.second.maxOf { r -> r.addedAt }) }
                if (l.isEmpty()) item("noge") { Empty(R.drawable.ic_tag, "No genres yet", "Genres come from the tags of songs in your library.", "Browse all genres") { app.go("genres") } }
                items(l, { it.first }) { (n, s) -> MediaRow(art(s[0].track), n, plural(s.size, "song")) { app.go("libgenre/" + android.net.Uri.encode(n)) } } }
            else -> Unit
        }
    }
}

private fun <T> List<T>.order(s: SortSpec, f: (T) -> Pair<String, Pair<Int, Long>>): List<T> { val cmp: Comparator<T> = when (s.key) { SortKey.PLAYS -> compareBy { f(it).second.first }; SortKey.ADDED -> compareBy { f(it).second.second }; else -> compareBy(String.CASE_INSENSITIVE_ORDER) { f(it).first } }; return sortedWith(if (s.asc) cmp else cmp.reversed()) }

@Composable
fun PlaylistCover(p: PlaylistRow, modifier: Modifier, shape: RoundedCornerShape = RoundedCornerShape(14.dp)) {
    val app = LocalApp.current
    if (p.artwork != null) { Cover(p.artwork, p.name, modifier, shape, 500, R.drawable.ic_playlist); return }
    val entries by remember(p.id) { app.library.dao.entries(p.id) }.collectAsStateWithLifecycle(emptyList()); val arts = entries.map { it.row.track }.filter { it.artwork != null }.distinctBy { it.artwork }.take(4)
    if (arts.size < 4) Cover(art(arts.firstOrNull()), p.name, modifier, shape, 500, if (p.smart != null) R.drawable.ic_sparkle else R.drawable.ic_playlist)
    else Column(modifier.then(Modifier.graphicsLayer { clip = true; this.shape = shape })) { arts.chunked(2).forEach { r -> Row(Modifier.weight(1f)) { r.forEach { Cover(art(it), it.title, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp), 260) } } } }
}

@Composable
fun PlaylistRowItem(p: PlaylistInfo, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().tap(0.98f, onClick = onClick).padding(start = 20.dp, end = 14.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) { PlaylistCover(p.row, Modifier.size(54.dp), RoundedCornerShape(10.dp)); Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { T(p.row.name, Type.head, lines = 1); T(if (p.row.smart != null) "Smart playlist" else plural(p.count, "song") + if (p.durationMs > 0) ", ${p.durationMs.asLongDuration()}" else "", Type.sub, Bd.colors.text2, lines = 1) }; Ic(R.drawable.ic_caret_right, 16.dp, Bd.colors.text3) }

@Composable
fun PlaylistScreen(id: Long) {
    val app = LocalApp.current; val g = app.g; val c = Bd.colors; val p by remember(id) { g.library.dao.playlist(id) }.collectAsStateWithLifecycle(null); val row = p
    val saved by remember(id) { g.library.dao.entries(id) }.collectAsStateWithLifecycle(emptyList()); val rule = row?.let { g.library.rule(it) }
    val smart by remember(row?.smart) { if (rule != null) g.library.smartTracks(rule, g.downloads.doneKeys) else kotlinx.coroutines.flow.flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    var entries by remember { mutableStateOf(saved) }; val list = rememberLazyListState(); val buzz = rememberHaptics(); var editing by rememberSaveable { mutableStateOf(false) }; val prefs = LocalPrefs.current; val sort = prefs.sorts["pl-$id"]
    val re = rememberReorder(list, { it is Long }) { a, b -> val i = entries.indexOfFirst { it.itemId == a }; val j = entries.indexOfFirst { it.itemId == b }; if (i >= 0 && j >= 0) { entries = entries.toMutableList().apply { add(j, removeAt(i)) }; buzz(Buzz.TICK) } }
    LaunchedEffect(saved) { if (re.key == null) entries = saved }
    var m3u by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> if (uri != null) app.scope.launch { runCatching { g.backup.exportPlaylist(id, uri, m3u) }.onSuccess { app.say("Playlist exported") }.onFailure { app.say(friendly(it)) } } }
    val tracks = if (rule != null) smart.map { it.track } else if (sort != null && !editing) entries.map { it.row }.sortedWith(sort).map { it.track } else entries.map { it.row.track }
    val name = row?.name ?: "Playlist"

    Page(name, state = list, largeTitle = false, actions = {
        if (rule == null && entries.size > 1) GlassIcon(if (editing) R.drawable.ic_check else R.drawable.ic_arrows_down_up, if (editing) "Finish reordering" else "Reorder songs") { editing = !editing }
        GlassIcon(R.drawable.ic_dots_three, "Playlist options") {
            app.sheet(true) {
                SheetTitle(name, if (rule != null) "Smart playlist: ${rule.kind.label} ${rule.value}".trim() else plural(tracks.size, "song"))
                Column(Modifier.weight(1f, false).then(Modifier)) {
                    MenuRow(R.drawable.ic_pencil_simple, "Edit name, description and cover") { row?.let { r -> app.swapSheet { NewPlaylist(editing = r) } } }
                    MenuRow(R.drawable.ic_queue, "Add to queue") { app.closeSheet(); app.engine.addToQueue(tracks) }
                    MenuRow(R.drawable.ic_arrow_circle_down, "Download", "${tracks.count { it.canDownload }} of ${tracks.size} allow it") { app.closeSheet(); app.download(tracks, "playlist:$id", name) }
                    if (rule == null) MenuRow(R.drawable.ic_sort_ascending, "Sort", sort?.key?.label ?: "Your order") { app.closeSheet(); sortSheet(app, "pl-$id", fallback = SortSpec(SortKey.ADDED, true)) }
                    if (sort != null) MenuRow(R.drawable.ic_arrow_counter_clockwise, "Back to your order") { app.closeSheet(); g.settings.update { it.copy(sorts = it.sorts - "pl-$id") } }
                    MenuRow(R.drawable.ic_copy, "Duplicate") { app.closeSheet(); app.scope.launch { val n = g.library.duplicate(id); app.say("Playlist duplicated", "Open") { app.go("playlist/$n") } } }
                    MenuRow(R.drawable.ic_share_network, "Share as text") { app.closeSheet(); app.share(name, name + "\n\n" + tracks.joinToString("\n") { "${it.title} by ${it.artist}" + (it.webUrl?.let { u -> "\n$u" } ?: "") }) }
                    if (rule == null) { MenuRow(R.drawable.ic_file_arrow_up, "Export for BeatDrop", ".json, keeps everything") { m3u = false; app.closeSheet(); export.launch("$name.json") }; MenuRow(R.drawable.ic_file_arrow_up, "Export for other players", ".m3u8") { m3u = true; app.closeSheet(); export.launch("$name.m3u8") } }
                    MenuRow(R.drawable.ic_trash, "Delete playlist", tint = c.danger) { app.closeSheet(); ask(app, "Delete $name?", "The songs stay in your library.", "Delete") { app.nav.popBackStack(); app.scope.launch { g.library.deletePlaylist(id) } } }
                }
            }
        }
    }) {
        item("head") { row?.let { r -> CollectionHead({ m -> PlaylistCover(r, m, RoundedCornerShape(22.dp)) }, r.name, null, null, listOfNotNull(plural(tracks.size, "song"), tracks.sumOf { it.durationMs }.takeIf { it > 0 }?.asLongDuration(), rule?.let { "Smart playlist" }).joinToString("  "), r.description) } }
        item("play") { PlayBar(tracks, name, Modifier.padding(bottom = 12.dp)) }
        if (tracks.isEmpty()) item("empty") { if (rule != null) Empty(R.drawable.ic_sparkle, "Nothing matches yet", "Songs appear here as your library and listening match the rule.") else Empty(R.drawable.ic_playlist, "Empty playlist", "Open the menu on any song and choose Add to a playlist.", "Find music") { app.go("search") } }
        if (rule != null || (sort != null && !editing)) tracks(tracks, name)
        else items(entries, { it.itemId }) { e -> val moving = re.key == e.itemId
            Box(Modifier.zIndex(if (moving) 1f else 0f).then(if (moving) Modifier else Modifier.animateItem()).graphicsLayer { if (moving) { translationY = re.offset; scaleX = 1.02f; scaleY = 1.02f } }) {
                val i = entries.indexOf(e)
                SwipeAway({ app.scope.launch { g.library.removeItem(id, e.itemId) }; app.say("Removed from $name", "Undo") { app.scope.launch { g.library.restoreItem(id, e.row.key, e.position) } } }) {
                    TrackRow(e.row.track, trailing = if (editing) ({ DragHandle(re, e.itemId) { app.scope.launch { g.library.reorder(id, entries.map { it.itemId }) } } }) else null, onMenu = { trackMenu(app, e.row.track) { MenuRow(R.drawable.ic_minus_circle, "Remove from this playlist") { app.closeSheet(); app.scope.launch { g.library.removeItem(id, e.itemId) } } } }) { app.scope.launch { g.library.markPlaylistPlayed(id) }; app.play(tracks, i, name) }
                }
            } }
        if (tracks.isNotEmpty()) item("stats") { Column(Modifier.padding(20.dp)) { val artists = tracks.groupingBy { it.artist }.eachCount().entries.sortedByDescending { it.value }.take(3); T("Mostly ${artists.joinToString { it.key }}", Type.sub, c.text2); T("${tracks.count { app.g.offline(it) }} of ${tracks.size} play offline", Type.sub, c.text2, Modifier.padding(top = 3.dp)) } }
    }
}
