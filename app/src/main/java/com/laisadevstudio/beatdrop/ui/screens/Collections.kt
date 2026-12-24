package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.ui.*
import com.laisadevstudio.beatdrop.ui.player.Spinner
import kotlinx.coroutines.launch

/** Cover, title and facts shared by albums, playlists, mixes and shows. */
@Composable
fun CollectionHead(cover: @Composable (Modifier) -> Unit, title: String, by: String?, onBy: (() -> Unit)?, facts: String, about: String?) {
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding(); var open by remember { mutableStateOf(false) }; val c = Bd.colors
    Column(Modifier.fillMaxWidth().padding(top = top + 66.dp, start = 24.dp, end = 24.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        cover(Modifier.size(236.dp))
        T(title, Type.title.copy(fontSize = Type.title.fontSize * 1.18f, lineHeight = Type.title.lineHeight * 1.18f), modifier = Modifier.padding(top = 20.dp), align = TextAlign.Center, lines = 3)
        if (by != null) T(by, Type.head, c.accent, Modifier.padding(top = 4.dp).then(if (onBy != null) Modifier.tap { onBy() } else Modifier), 1)
        T(facts, Type.sub, c.text2, Modifier.padding(top = 6.dp), align = TextAlign.Center)
        if (!about.isNullOrBlank()) T(about, Type.sub, c.text2, Modifier.padding(top = 12.dp).tap(0.99f, label = if (open) "Show less" else "Show more") { open = !open }, if (open) Int.MAX_VALUE else 3, TextAlign.Center)
    }
}

@Composable
fun AlbumScreen(id: String) {
    val app = LocalApp.current; val g = app.g; val m = viewModel(key = id) { PageModel { g.catalog.album(id) } }; val st by m.state.collectAsStateWithLifecycle(); val hint = g.catalog.albumHints[id]; val a = (st as? Load.Ok)?.value ?: hint; val c = Bd.colors
    val saved by remember(id) { g.library.dao.isSaved(id) }.collectAsStateWithLifecycle(false); val dls by g.downloads.all.collectAsStateWithLifecycle()
    var sortNew by remember { mutableStateOf(true) }; val tracks = a?.tracks.orEmpty().let { if (a?.kind == CollectionKind.PODCAST && !sortNew) it.reversed() else it }; val can = tracks.count { it.canDownload }; val done = tracks.count { dls[it.key]?.state == DlState.DONE }
    Page(a?.title ?: "Album", largeTitle = false, actions = { if (a != null) GlassIcon(R.drawable.ic_dots_three, "Options") { albumMenu(app, a) } }) {
        if (a != null) item("head") { CollectionHead({ Cover(art(a.artwork), a.title, it, RoundedCornerShape(22.dp), 700, if (a.kind == CollectionKind.PODCAST) R.drawable.ic_microphone else R.drawable.ic_vinyl_record) }, a.title, a.artist, a.artistId?.let { aid -> { app.open(Artist(aid, a.artist, a.source)) } },
            listOfNotNull(a.kind.label, a.year.takeIf { it > 0 }?.toString(), a.genre, tracks.size.takeIf { it > 0 }?.let { plural(it, if (a.kind == CollectionKind.PODCAST) "episode" else "song") }, tracks.sumOf { it.durationMs }.takeIf { it > 0 && a.kind != CollectionKind.PODCAST }?.asLongDuration(), a.license, if (a.isPreview) "30 second previews" else null).joinToString("  "), a.description) }
        if (a != null && tracks.isNotEmpty()) item("play") {
            PlayBar(tracks, a.title, Modifier.padding(bottom = 12.dp)) {
                if (a.kind != CollectionKind.MIX && a.source != Source.LOCAL) IconBtn(if (saved) R.drawable.ic_check_circle_fill else R.drawable.ic_plus_circle, if (saved) "Remove from library" else "Save to library", size = 26.dp, tint = if (saved) c.accent else c.text) { app.scope.launch { g.library.toggleSave(a, saved) } }
                if (can > 0 && a.kind != CollectionKind.PODCAST) IconBtn(if (done == can) R.drawable.ic_arrow_circle_down_fill else R.drawable.ic_arrow_circle_down, if (done == can) "Downloaded" else "Download", size = 26.dp, tint = if (done == can) c.good else c.text) { if (done == can) app.go("downloads") else app.download(tracks, a.id, a.title) }
            }
        }
        if (a?.kind == CollectionKind.PODCAST && tracks.size > 1) item("order") { Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) { Chip("Newest first", sortNew) { sortNew = true }; Chip("Oldest first", !sortNew) { sortNew = false } } }
        when (val s = st) {
            Load.Busy -> item("busy") { RowSkeleton(8) }
            is Load.Failed -> item("fail") { Failed(s.message) { m.retry() } }
            is Load.Ok -> if (tracks.isEmpty()) item("none") { Empty(R.drawable.ic_music_note, "No playable songs", "The source lists this release but doesn't offer its songs for playback here.") } else {
                val various = tracks.map { it.artist }.distinct().size > 1
                tracks(tracks, a?.title, numbered = a?.kind in setOf(CollectionKind.ALBUM, CollectionKind.SINGLE)) { t -> when { a?.kind == CollectionKind.PODCAST -> listOfNotNull(t.year.takeIf { it > 0 }?.toString(), t.description?.replace('\n', ' ')?.take(80)).joinToString("  "); various -> t.artist; else -> null } }
                a?.webUrl?.let { u -> item("src") { Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp).tap { app.browse(u) }, verticalAlignment = Alignment.CenterVertically) { T(if (a.isPreview) "Play the full album in ${if (a.source == Source.DEEZER) "Deezer" else "Apple Music"}" else "View on ${a.source.label}", Type.sub.copy(fontWeight = Type.head.fontWeight), c.accent); Spacer(Modifier.width(6.dp)); Ic(R.drawable.ic_arrow_square_out, 15.dp, c.accent) } } }
            }
        }
    }
}

@Composable
fun ArtistScreen(id: String) {
    val app = LocalApp.current; val g = app.g; val m = viewModel(key = id) { PageModel { g.catalog.artist(id) } }; val st by m.state.collectAsStateWithLifecycle(); val p = (st as? Load.Ok)?.value; val a = p?.artist ?: g.catalog.artistHints[id]; val c = Bd.colors
    val saved by remember(id) { g.library.dao.isSaved(id) }.collectAsStateWithLifecycle(false); var all by remember { mutableStateOf(false) }; var more by remember { mutableStateOf(false) }
    val bio by produceState<Pair<String, String?>?>(a?.bio?.let { it to null }, p?.artist?.name) { val x = p?.artist ?: return@produceState; value = x.bio?.let { it to null } ?: g.catalog.bio(x.name) }
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    Page(a?.name ?: "Artist", largeTitle = false, actions = { a?.webUrl?.let { u -> GlassIcon(R.drawable.ic_share_network, "Share") { app.share(a.name, "${a.name}\n$u") } } }) {
        if (a != null) item("head") { Box(Modifier.fillMaxWidth().height(top + 330.dp)) {
            Cover(art(a.cover ?: a.artwork), a.name, Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0.45f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }, RoundedCornerShape(0.dp), 1000, R.drawable.ic_user)
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) { T(a.name, Type.hero, lines = 2); T(listOfNotNull(a.fans.takeIf { it > 0 }?.let { "${it.compact()} followers" }, a.source.label).joinToString("  "), Type.sub, c.text2, Modifier.padding(top = 3.dp)) }
        } }
        if (a != null && p != null) item("play") { PlayBar(p.top, a.name, Modifier.padding(bottom = 6.dp)) { IconBtn(if (saved) R.drawable.ic_check_circle_fill else R.drawable.ic_plus_circle, if (saved) "Unfollow" else "Follow", size = 26.dp, tint = if (saved) c.accent else c.text) { app.scope.launch { g.library.toggleFollow(p.artist, saved); app.say(if (saved) "Unfollowed ${a.name}" else "Following ${a.name}") } } } }
        when (val s = st) { Load.Busy -> item("busy") { RowSkeleton(6) }; is Load.Failed -> item("fail") { Failed(s.message) { m.retry() } }; is Load.Ok -> Unit }
        if (p != null) {
            if (p.top.isNotEmpty()) { item("top-h") { Section("Top songs", action = if (p.top.size > 5) (if (all) "Show less" else "Show all") else null) { all = !all } }; tracks(if (all) p.top else p.top.take(5), a?.name) }
            fun shelf(k: String, t: String, l: List<Album>) { if (l.isNotEmpty()) { item("$k-h") { Section(t, action = if (l.size > 8) "See all" else null) { shelves[k + id] = t to l; app.go("list/" + android.net.Uri.encode(k + id)) } }; item(k) { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(l.take(12), { it.id }) { AlbumCard(it) } } } } }
            shelf("al", "Albums", p.albums); shelf("si", "Singles", p.singles); shelf("pl", "Playlists", p.playlists)
            bio?.let { (text, url) -> item("bio") { Section("About"); Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().tap(0.99f, label = if (more) "Show less" else "Show more") { more = !more }.frost().padding(18.dp)) { T(text, Type.body, c.text2, lines = if (more) Int.MAX_VALUE else 5); T(if (url != null) "From Wikipedia, CC BY-SA" else "From ${a?.source?.label}", Type.cap, c.text3, Modifier.padding(top = 10.dp).then(if (url != null) Modifier.tap { app.browse(url) } else Modifier)) } } }
            if (p.related.isNotEmpty()) { item("rel-h") { Section("Related artists") }; item("rel") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(p.related, { it.id }) { ArtistCard(it) } } } }
            if (p.top.isEmpty() && p.albums.isEmpty() && p.singles.isEmpty() && p.playlists.isEmpty()) item("none") { Empty(R.drawable.ic_user, "Nothing published yet", "This artist has no playable songs on ${a?.source?.label}.") }
        }
    }
}

/** "See all" lists handed over from artist pages. */
val shelves = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<Album>>>()

@Composable
fun AlbumGrid(title: String, list: List<Album>, busy: Boolean = false, onEnd: (() -> Unit)? = null) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState(); val end by remember { derivedStateOf { val i = state.layoutInfo; (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 4 } }
    LaunchedEffect(end, list.size) { if (end) onEnd?.invoke() }
    Page(title, state = state) {
        if (list.isEmpty() && !busy) item { Empty(R.drawable.ic_vinyl_record, "Nothing here right now", "Pull down on the home page to load it again.") }
        items(list.chunked(2), { it[0].id }) { p -> BoxWithConstraints { val w = (maxWidth - 54.dp) / 2; Row(Modifier.padding(horizontal = 20.dp, vertical = 9.dp), Arrangement.spacedBy(14.dp)) { p.forEach { AlbumCard(it, width = w) } } } }
        if (busy) item { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner(26.dp) } }
    }
}

@Composable
fun ShelfScreen(key: String) {
    val app = LocalApp.current; val feed by app.g.catalog.feed.collectAsStateWithLifecycle()
    if (key != "fresh") { AlbumGrid(when (key) { "albums" -> "Popular albums"; "chartAlbums" -> "Chart albums"; "playlists" -> "Playlists"; else -> "Made for you" }, when (key) { "albums" -> feed.albums; "chartAlbums" -> feed.chartAlbums; "playlists" -> feed.playlists; else -> feed.mixes }); return }
    var list by remember { mutableStateOf(feed.fresh) }; var page by remember { mutableIntStateOf(0) }; var busy by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    AlbumGrid("New releases", list, busy) { if (!busy) { busy = true; scope.launch { runCatching { app.g.catalog.archive.newest(++page) }.onSuccess { list = (list + it).distinctBy { a -> a.id } }; busy = false } } }
}

/** A list of songs from any of the home shelves, a smart rule, a folder, a mood or a genre. */
@Composable
fun SongList(title: String, list: List<Track>, sub: String? = null, busy: Boolean = false, error: String? = null, onRetry: () -> Unit = {}, onEnd: (() -> Unit)? = null, empty: Pair<String, String> = "Nothing here yet" to "Songs will appear here.", chips: (@Composable () -> Unit)? = null, before: (@Composable () -> Unit)? = null) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState(); val end by remember { derivedStateOf { val i = state.layoutInfo; (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 5 } }
    LaunchedEffect(end, list.size) { if (end && list.isNotEmpty()) onEnd?.invoke() }
    Page(title, state = state) {
        if (sub != null) item("sub") { T(sub, Type.body, Bd.colors.text2, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp)) }
        chips?.let { x -> item("chips") { x() } }
        if (list.isNotEmpty()) item("play") { PlayBar(list, title, Modifier.padding(vertical = 8.dp)) }
        before?.let { x -> item("before") { x() } }
        tracks(list, title)
        when { busy && list.isEmpty() -> item("sk") { RowSkeleton(8) }; busy -> item("more") { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner(26.dp) } }; error != null && list.isEmpty() -> item("err") { Failed(error, onRetry) }; list.isEmpty() -> item("none") { Empty(R.drawable.ic_music_notes, empty.first, empty.second) } }
    }
}

@Composable
fun FeedSongs(key: String) {
    val app = LocalApp.current; val g = app.g; val feed by g.catalog.feed.collectAsStateWithLifecycle(); var time by remember { mutableStateOf("week") }; var genre by remember { mutableStateOf<String?>(null) }
    if (key != "trending") { SongList(if (key == "charts") "Top songs" else "Under the radar", if (key == "charts") feed.charts else feed.underground, if (key == "charts") "Official 30 second previews. Open a song's menu to play it in full in Apple Music." else null); return }
    Discover("Trending", "$time-$genre", null, { page -> g.catalog.audius.trending(genre, time, 40, page * 40) }) { Column { Chips(listOf("This week", "This month", "All time"), listOf("week", "month", "allTime").indexOf(time), Modifier.padding(bottom = 8.dp)) { time = listOf("week", "month", "allTime")[it] }; Chips(listOf("All genres") + Genres.all, genre?.let { Genres.all.indexOf(it) + 1 } ?: 0, Modifier.padding(bottom = 6.dp)) { genre = if (it == 0) null else Genres.all[it - 1] } } }
}

@Composable
fun Discover(title: String, key: String, sub: String?, load: suspend (Int) -> List<Track>, before: (@Composable () -> Unit)? = null, chips: (@Composable () -> Unit)? = null) {
    var list by remember(key) { mutableStateOf<List<Track>>(emptyList()) }; var page by remember(key) { mutableIntStateOf(0) }; var busy by remember(key) { mutableStateOf(true) }; var error by remember(key) { mutableStateOf<String?>(null) }; var over by remember(key) { mutableStateOf(false) }; var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(key, page, again) { busy = true; error = null; try { val x = load(page); if (x.isEmpty()) over = true; list = (list + x).distinctBy { it.key } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = friendly(e); over = true }; busy = false }
    SongList(title, list, sub, busy, error, { over = false; again++ }, { if (!busy && !over) page++ }, "Nothing found" to "The source has no songs for this right now.", chips, before)
}

@Composable
fun MoodScreen(name: String) { val app = LocalApp.current; val m = Moods.all.firstOrNull { it.name == name } ?: Moods.all[0]; var genre by remember { mutableStateOf<String?>(null) }; Discover(m.name, m.name + genre, "Songs their artists tagged ${m.audius.lowercase()} on Audius", { app.g.catalog.audius.byMood(m.audius, genre, 40, it * 40) }) { Chips(listOf("All genres") + Genres.all, genre?.let { Genres.all.indexOf(it) + 1 } ?: 0, Modifier.padding(bottom = 6.dp)) { genre = if (it == 0) null else Genres.all[it - 1] } } }

@Composable
fun GenreScreen(name: String) {
    val app = LocalApp.current; val g = app.g; var time by remember { mutableStateOf("month") }; val free by produceState(emptyList<Album>(), name) { value = runCatching { g.catalog.archive.popular(0, name.substringBefore('/')) }.getOrDefault(emptyList()) }
    Discover(name, name + time, null, { g.catalog.audius.trending(name, time, 40, it * 40) }, if (free.isEmpty()) null else ({ Column { Section("Free albums", "Creative Commons, from the Internet Archive"); LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(free.take(15), { it.id }) { AlbumCard(it) } }; Section("Songs") } })) { Chips(listOf("This week", "This month", "All time"), listOf("week", "month", "allTime").indexOf(time), Modifier.padding(bottom = 6.dp)) { time = listOf("week", "month", "allTime")[it] } }
}

@Composable
fun GenresScreen() { val app = LocalApp.current; Page("Genres") { items(Genres.all.chunked(2), { it[0] }) { p -> Row(Modifier.padding(horizontal = 20.dp, vertical = 5.dp), Arrangement.spacedBy(10.dp)) { p.forEach { g -> val hue = ((g.hashCode() % 360) + 360) % 360f; Box(Modifier.weight(1f).height(70.dp).tap { app.go("genre/" + android.net.Uri.encode(g)) }.frost(RoundedCornerShape(18.dp)).padding(14.dp)) { Box(Modifier.align(Alignment.TopEnd).size(10.dp).frostDot(Color.hsl(hue, 0.6f, 0.58f))); T(g, Type.head, modifier = Modifier.align(Alignment.BottomStart), lines = 1) } }; if (p.size == 1) Spacer(Modifier.weight(1f)) } } } }
private fun Modifier.frostDot(c: Color) = drawWithContent { drawCircle(c) }

@Composable
fun SmartScreen(kind: String) { val app = LocalApp.current; val k = SmartRule.Kind.valueOf(kind); val l by remember(kind) { app.library.smartTracks(SmartRule(k, limit = 500), app.g.downloads.doneKeys) }.collectAsStateWithLifecycle(emptyList()); SongList(k.label, l.map { it.track }, empty = when (k) { SmartRule.Kind.FAVORITES -> "No favorites yet" to "Tap the heart on any song to keep it here."; SmartRule.Kind.DOWNLOADED -> "Nothing offline yet" to "Download songs or scan this device."; else -> "Nothing here yet" to "This list fills up as you listen." }) }

@Composable
fun LocalList(title: String, sub: String?, pick: (TrackRow) -> Boolean) { val app = LocalApp.current; val rows by app.library.rows.collectAsStateWithLifecycle(); val l = remember(rows) { rows.filter(pick).sortedWith(compareBy({ it.album }, { it.track.trackNo }, { it.title.lowercase() })).map { it.track } }; SongList(title, l, sub) }

@Composable
fun RadioScreen() {
    val app = LocalApp.current; val g = app.g; val m = viewModel { PageModel { g.catalog.radio.stations(1) } }; val st by m.state.collectAsStateWithLifecycle(); val air by g.catalog.radio.onAir.collectAsStateWithLifecycle()
    val list = (st as? Load.Ok)?.value ?: g.catalog.feed.collectAsStateWithLifecycle().value.radio
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(45_000); runCatching { g.catalog.radio.stations(0) } } }
    Page("Live radio") {
        item("sub") { T("SomaFM is funded by its listeners and has no ads.", Type.body, Bd.colors.text2, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp)) }
        if (list.isEmpty()) item("st") { (st as? Load.Failed)?.let { Failed(it.message) { m.retry() } } ?: RowSkeleton(8) }
        items(list, { it.key }) { t -> TrackRow(t, detail = air[t.key]?.let { "${it.text}, ${it.listeners} listening" } ?: t.genre) { app.play(list, list.indexOf(t), "Live radio") } }
        item("give") { Row(Modifier.padding(20.dp).tap { app.browse("https://somafm.com/support/") }) { T("Support SomaFM", Type.head, Bd.colors.accent) } }
    }
}
