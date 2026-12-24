package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.ui.*
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

private fun greeting() = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Up late" }

private fun LazyListScope.shelf(key: String, title: String, sub: String?, list: List<Album>, more: Boolean = true) {
    if (list.isEmpty()) return
    item("$key-h") { val app = LocalApp.current; Section(title, sub, if (more && list.size > 6) "See all" else null) { app.go("shelf/$key") } }
    item("$key-r") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(list.take(14), { it.id }) { AlbumCard(it) } } }
}

/** Three songs per column, so a shelf shows real rows without taking the whole page. */
@Composable
private fun SongColumns(list: List<Track>, from: String) {
    val app = LocalApp.current; val n = minOf(3, list.size); val show = list.take(15)
    BoxWithConstraints { val w = (maxWidth - 44.dp).coerceAtMost(420.dp); LazyHorizontalGrid(GridCells.Fixed(n), Modifier.height(66.dp * n)) { itemsIndexed(show, key = { i, t -> "$i${t.key}" }) { i, t -> TrackRow(t, Modifier.width(w)) { app.play(list, i, from) } } } }
}

private fun LazyListScope.songs(key: String, title: String, sub: String?, list: List<Track>, route: String? = null) {
    if (list.isEmpty()) return
    item("$key-h") { val app = LocalApp.current; Section(title, sub, if (route != null) "See all" else null) { route?.let(app::go) } }
    item("$key-r") { SongColumns(list, title) }
}

@Composable
fun HomeScreen() {
    val app = LocalApp.current; val g = app.g; val feed by g.catalog.feed.collectAsStateWithLifecycle(); val busy by g.catalog.refreshing.collectAsStateWithLifecycle(); val error by g.catalog.feedError.collectAsStateWithLifecycle(); val net by g.net.state.collectAsStateWithLifecycle(); val prefs = LocalPrefs.current
    val recent by remember { g.library.dao.recent(30) }.collectAsStateWithLifecycle(emptyList()); val most by remember { g.library.dao.mostPlayed(30) }.collectAsStateWithLifecycle(emptyList()); val unfinished by remember { g.library.dao.unfinished() }.collectAsStateWithLifecycle(emptyList())
    val rows by g.library.rows.collectAsStateWithLifecycle(); val dls by g.downloads.all.collectAsStateWithLifecycle(); val lists by g.library.playlists.collectAsStateWithLifecycle(); val liked by g.library.likedKeys.collectAsStateWithLifecycle()
    LaunchedEffect(net.online, prefs.sources) { g.catalog.refresh(false) }
    val done = remember(rows, dls) { rows.filter { dls[it.key]?.state == DlState.DONE }.sortedByDescending { dls[it.key]!!.finishedAt }.map { it.track } }
    val onDevice = remember(rows, dls) { rows.filter { it.track.isLocal || dls[it.key]?.state == DlState.DONE } }
    val offlinePick = remember(onDevice.size) { onDevice.sortedByDescending { it.playCount * 2 + (if (it.liked) 5 else 0) + kotlin.random.Random.nextInt(4) }.take(30).map { it.track } }
    val country = Locale("", g.catalog.country.uppercase()).displayCountry

    Page(greeting(), back = false, refreshing = busy && !feed.isEmpty, onRefresh = { app.scope.launch { g.catalog.refresh(true) } }, actions = {
        GlassIcon(R.drawable.ic_clock_counter_clockwise, "Listening history") { app.go("history") }; GlassIcon(R.drawable.ic_chart_bar, "Statistics") { app.go("stats") }
    }) {
        item("offline") { OfflineNote() }
        item("quick") { Quick(liked.size, lists, recent.map { it.track }, onDevice.map { it.track }) }
        if (unfinished.isNotEmpty()) { item("cont-h") { Section("Continue listening") }; item("cont") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { itemsIndexed(unfinished, { _, r -> r.key }) { i, r -> Continue(r) { app.play(unfinished.map { it.track }, i, "Continue listening") } } } } }
        songs("recent", "Recently played", null, recent.map { it.track }, "history")
        if (!net.online) {
            songs("offpick", "Ready offline", "Picked from this device and your downloads", offlinePick)
            if (onDevice.isEmpty()) item("nothing") { Empty(R.drawable.ic_wifi_slash, "Nothing saved yet", "Reconnect to browse, or download songs next time so they play anywhere.") }
        } else {
            feed.weekly?.let { w -> item("weekly") { Weekly(w) } }
            shelf("mixes", "Made for you", if (recent.isEmpty()) "Gets personal as you listen" else "From what you play and like", feed.mixes, false)
            if (feed.isEmpty) {
                if (error != null) item("err") { Failed(error!!) { app.scope.launch { g.catalog.refresh(true) } } }
                else if (prefs.sources.none { it != Source.LOCAL }) item("nosrc") { Empty(R.drawable.ic_globe, "All sources are off", "Turn on at least one music source to discover songs.", "Choose sources") { app.go("settings/sources") } }
                else { item("sk1") { Section("Trending"); RowSkeleton(3) }; item("sk2") { Section("Popular albums"); CardSkeleton() }; item("sk3") { Section("Artists"); CardSkeleton(true) } }
            }
            songs("trending", "Trending", "Full songs from Audius", feed.trending, "songs/trending")
            item("moods-h") { Section("Moods", null, "Genres") { app.go("genres") } }
            item("moods") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(Moods.all, { it.name }) { MoodCard(it, Modifier.size(132.dp, 76.dp)) } } }
            songs("charts", "Top in $country", "30 second previews from the local chart", feed.charts, "songs/charts")
            shelf("albums", "Popular albums", "Full albums from independent artists", feed.albums)
            shelf("chartAlbums", "Chart albums in $country", null, feed.chartAlbums)
            shelf("fresh", "New releases", "Free to download under Creative Commons", feed.fresh)
            if (feed.radio.isNotEmpty()) { item("radio-h") { Section("Live radio", "Commercial free, from SomaFM", "See all") { app.go("radio") } }; item("radio") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { itemsIndexed(feed.radio.take(12), { _, t -> t.key }) { i, t -> Column(Modifier.width(118.dp).tap(onLong = { trackMenu(app, t) }) { app.play(feed.radio, i, "Live radio") }) { Cover(t.artwork, t.title, Modifier.size(118.dp), RoundedCornerShape(26.dp), 300, R.drawable.ic_radio); T(t.title, Type.sub.copy(fontWeight = Type.head.fontWeight), modifier = Modifier.padding(top = 8.dp), lines = 1); T(t.genre.orEmpty(), Type.cap, Bd.colors.text2, lines = 1) } } } } }
            if (feed.artists.isNotEmpty()) { item("artists-h") { Section("Artists to know") }; item("artists") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(feed.artists.take(18), { it.id }) { ArtistCard(it) } } } }
            shelf("playlists", "Playlists people love", null, feed.playlists)
            songs("under", "Under the radar", "Rising artists with small followings", feed.underground, "songs/underground")
        }
        songs("most", "Most played", null, most.map { it.track }, "smart/MOST_PLAYED")
        songs("dl", "Recently downloaded", null, done, "downloads")
    }
}

@Composable
private fun Quick(liked: Int, lists: List<PlaylistInfo>, recent: List<Track>, device: List<Track>) {
    val app = LocalApp.current
    data class Tile(val title: String, val model: Any?, val icon: Int, val go: () -> Unit)
    val tiles = buildList {
        add(Tile("Favorites", null, R.drawable.ic_heart_fill) { app.go("smart/FAVORITES") })
        lists.sortedByDescending { maxOf(it.row.lastPlayedAt, it.row.updatedAt) }.take(3).forEach { p -> add(Tile(p.row.name, p.row.artwork, R.drawable.ic_playlist) { app.go("playlist/${p.row.id}") }) }
        if (device.isNotEmpty()) add(Tile("On this device", null, R.drawable.ic_device_mobile_speaker) { app.go("smart/DOWNLOADED") })
        recent.filter { it.albumId != null }.distinctBy { it.albumId }.take(2).forEach { t -> add(Tile(t.album.orEmpty(), art(t), R.drawable.ic_vinyl_record) { app.openAlbum(t) }) }
        if (size < 4) { add(Tile("New playlist", null, R.drawable.ic_plus) { app.sheet { NewPlaylist() } }); add(Tile("Live radio", null, R.drawable.ic_radio) { app.go("radio") }) }
    }.take(6)
    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.spacedBy(10.dp)) { tiles.chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { pair.forEach { t -> Row(Modifier.weight(1f).height(58.dp).tap { t.go() }.frost(RoundedCornerShape(16.dp)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) { if (t.model != null) Cover(t.model, t.title, Modifier.size(46.dp), RoundedCornerShape(11.dp), 150, t.icon) else Box(Modifier.size(46.dp).clip(RoundedCornerShape(11.dp)).background(Bd.colors.accent.copy(alpha = 0.18f)), Alignment.Center) { Ic(t.icon, 21.dp, Bd.colors.accent) }; T(t.title, Type.sub.copy(fontWeight = Type.head.fontWeight), modifier = Modifier.padding(start = 10.dp, end = 4.dp), lines = 2) } }; if (pair.size == 1) Spacer(Modifier.weight(1f)) } } }
}

@Composable
private fun Continue(r: TrackRow, onClick: () -> Unit) = Column(Modifier.width(236.dp).tap(onClick = onClick).frost().padding(12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Cover(art(r.track), r.title, Modifier.size(52.dp), px = 160); Column(Modifier.padding(start = 12.dp)) { T(r.title, Type.sub.copy(fontWeight = Type.head.fontWeight), lines = 2); T(r.artist, Type.cap, Bd.colors.text2, lines = 1) } }
    Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(Bd.colors.line)) { Box(Modifier.fillMaxHeight().fillMaxWidth((r.positionMs.toFloat() / r.durationMs).coerceIn(0f, 1f)).background(Bd.colors.accent)) }
    T("${(r.durationMs - r.positionMs).asLongDuration()} left", Type.cap, Bd.colors.text2, Modifier.padding(top = 7.dp))
}

@Composable
private fun Weekly(a: Album) {
    val app = LocalApp.current
    Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp).fillMaxWidth().height(190.dp).tap(0.98f, onLong = { albumMenu(app, a) }) { app.open(a) }.clip(RoundedCornerShape(26.dp))) {
        Row(Modifier.fillMaxSize()) { a.tracks.take(3).forEach { Cover(art(it), it.title, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp), 400) } }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)))))
        Row(Modifier.align(Alignment.BottomStart).padding(18.dp), verticalAlignment = Alignment.Bottom) { Column(Modifier.weight(1f)) { T(a.title, Type.title.copy(fontSize = Type.title.fontSize * 1.15f), Color.White); T(a.artist, Type.sub, Color.White.copy(alpha = 0.82f)) }; Box(Modifier.size(50.dp).tap(0.88f, label = "Play ${a.title}") { app.playAll(a.tracks, a.title, false) }.clip(RoundedCornerShape(50)).background(Color.White), Alignment.Center) { Ic(R.drawable.ic_play_fill, 22.dp, Color.Black, "Play ${a.title}") } }
    }
}

fun moodIcon(s: String) = when (s) { "lightning" -> R.drawable.ic_lightning_fill; "leaf" -> R.drawable.ic_leaf_fill; "sun" -> R.drawable.ic_sun_fill; "eye" -> R.drawable.ic_eye_fill; "heart" -> R.drawable.ic_heart_fill; "barbell" -> R.drawable.ic_barbell_fill; "cloud-rain" -> R.drawable.ic_cloud_rain_fill; "moon" -> R.drawable.ic_moon_fill; "confetti" -> R.drawable.ic_confetti_fill; else -> R.drawable.ic_fire_fill }

@Composable
fun MoodCard(m: Mood, modifier: Modifier) {
    val app = LocalApp.current
    Box(modifier.tap { app.go("mood/${m.name}") }.clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(listOf(Color(m.from), Color(m.to)))).padding(13.dp)) { Ic(moodIcon(m.icon), 26.dp, Color.White.copy(alpha = 0.85f), modifier = Modifier.align(Alignment.TopEnd)); T(m.name, Type.head, Color.White, Modifier.align(Alignment.BottomStart), 1) }
}
