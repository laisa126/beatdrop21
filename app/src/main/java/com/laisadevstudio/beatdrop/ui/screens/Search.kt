package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.laisadevstudio.beatdrop.Graph
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.ui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class SearchSort(val label: String) { BEST("Best match"), POPULAR("Most popular"), TITLE("Title"), SHORT("Shortest first"), LONG("Longest first"), NEW("Newest first") }
data class SearchFilter(val full: Boolean = false, val download: Boolean = false, val sort: SearchSort = SearchSort.BEST) { val on get() = full || download || sort != SearchSort.BEST }

class SearchModel(private val g: Graph) : ViewModel() {
    val query = MutableStateFlow(""); val kind = MutableStateFlow(Kind.TOP); val filter = MutableStateFlow(SearchFilter())
    /** What the results belong to; empty while the listener is still typing. */
    val asked = MutableStateFlow("")
    val state = MutableStateFlow(SearchState(more = false)); val suggestions = MutableStateFlow<List<String>>(emptyList()); val mine = MutableStateFlow<List<TrackRow>>(emptyList()); val lyrics = MutableStateFlow<List<TrackRow>>(emptyList())
    private var job: Job? = null; private var typing: Job? = null

    fun type(q: String) {
        query.value = q; typing?.cancel()
        if (q.isBlank()) { job?.cancel(); asked.value = ""; state.value = SearchState(more = false); suggestions.value = emptyList(); mine.value = emptyList(); lyrics.value = emptyList(); return }
        typing = viewModelScope.launch { delay(180); mine.value = g.catalog.searchLibrary(q); launch { suggestions.value = g.catalog.suggest(q) }; delay(520); if (q.trim().length >= 2) run(q, false) }
    }
    fun submit(q: String = query.value) { if (q.isBlank()) return; query.value = q; typing?.cancel(); viewModelScope.launch { mine.value = g.catalog.searchLibrary(q) }; run(q, true) }
    fun pick(k: Kind) { kind.value = k; if (asked.value.isNotEmpty()) run(asked.value, false) }

    private fun run(q: String, save: Boolean) {
        val text = q.trim(); job?.cancel(); asked.value = text
        if (save) remember(text)
        job = viewModelScope.launch {
            launch { lyrics.value = g.catalog.searchLyrics(text) }
            if (!g.net.now.online) { state.value = SearchState(more = false); return@launch }
            g.catalog.search(text, kind.value, 0).collect { state.value = it }
        }
    }
    fun remember(text: String) { if (g.settings.now.saveSearches && text.isNotBlank()) viewModelScope.launch { g.library.dao.save(SearchRow(text.trim(), System.currentTimeMillis())) } }
    fun more() { val s = state.value; if (s.loading || !s.more || asked.value.isEmpty() || !g.net.now.online) return; job = viewModelScope.launch { g.catalog.search(s.correction ?: asked.value, kind.value, s.page + 1, s.hits).collect { state.value = it.copy(correction = s.correction, also = s.also) } } }
}

private fun List<Track>.apply(f: SearchFilter): List<Track> = filter { (!f.full || it.access == Access.FULL) && (!f.download || it.canDownload) }.let { l -> when (f.sort) { SearchSort.BEST -> l; SearchSort.POPULAR -> l.sortedByDescending { it.popularity / if (it.source == Source.DEEZER) 10 else 1 }; SearchSort.TITLE -> l.sortedBy { it.title.lowercase() }; SearchSort.SHORT -> l.sortedBy { it.durationMs }; SearchSort.LONG -> l.sortedByDescending { it.durationMs }; SearchSort.NEW -> l.sortedByDescending { it.year } } }

@Composable
fun SearchScreen() {
    val app = LocalApp.current; val g = app.g; val m = viewModel { SearchModel(g) }; val c = Bd.colors; val keys = LocalSoftwareKeyboardController.current
    val q by m.query.collectAsStateWithLifecycle(); val asked by m.asked.collectAsStateWithLifecycle(); val kind by m.kind.collectAsStateWithLifecycle(); val s by m.state.collectAsStateWithLifecycle(); val sug by m.suggestions.collectAsStateWithLifecycle(); val mine by m.mine.collectAsStateWithLifecycle(); val byLyrics by m.lyrics.collectAsStateWithLifecycle(); val f by m.filter.collectAsStateWithLifecycle()
    val past by remember { g.library.dao.searches() }.collectAsStateWithLifecycle(emptyList()); val feed by g.catalog.feed.collectAsStateWithLifecycle(); val net by g.net.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val end by remember { derivedStateOf { val i = list.layoutInfo; i.totalItemsCount > 0 && (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 6 } }
    LaunchedEffect(end, s.loading, asked) { if (end && kind != Kind.TOP) m.more() }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) keys?.hide() }
    LaunchedEffect(asked, kind) { if (asked.isNotEmpty()) list.scrollToItem(0) }
    fun open(f: () -> Unit) { m.remember(asked); f() }

    Page("Search", back = false, state = list, actions = { if (q.isNotEmpty()) GlassIcon(R.drawable.ic_funnel, "Filter and sort", tint = if (f.on) c.accent else c.text) { filterSheet(app, m) } }) {
        item("field") { Field(q, "Songs, artists, albums, lyrics", Modifier.padding(horizontal = 20.dp), R.drawable.ic_magnifying_glass, ImeAction.Search, onDone = { keys?.hide(); m.submit() }) { m.type(it) } }
        item("offline") { OfflineNote(Modifier.padding(top = 6.dp)) }
        if (q.isBlank()) {
            if (past.isNotEmpty()) {
                item("past-h") { Section("Recent searches", action = "Clear") { ask(app, "Clear recent searches?", "This removes your search history from this device.", "Clear") { app.scope.launch { g.library.dao.clearSearches() } } } }
                items(past.take(8), { "p" + it.query }) { p -> Row(Modifier.animateItem().fillMaxWidth().heightIn(min = 48.dp).tap(0.98f) { m.submit(p.query) }.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ic(R.drawable.ic_clock_counter_clockwise, 19.dp, c.text2); T(p.query, modifier = Modifier.weight(1f).padding(horizontal = 14.dp), lines = 1); IconBtn(R.drawable.ic_x, "Remove ${p.query}", size = 15.dp, tint = c.text3) { app.scope.launch { g.library.dao.deleteSearch(p.query) } } } }
            }
            val hot = (feed.charts.map { it.artist.substringBefore(" & ").substringBefore(", ") }.distinct().take(5) + feed.trending.map { it.artist }.distinct().take(5))
            if (hot.isNotEmpty()) { item("hot-h") { Section("Trending now", "Artists on today's charts") }; item("hot") { FlowRow(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { hot.forEach { h -> Chip(h, false, icon = R.drawable.ic_trend_up) { m.submit(h) } } } } }
            item("moods-h") { Section("Browse by mood") }
            items(Moods.all.chunked(2), { it[0].name }) { p -> Row(Modifier.padding(horizontal = 20.dp, vertical = 5.dp), Arrangement.spacedBy(10.dp)) { p.forEach { MoodCard(it, Modifier.weight(1f).height(84.dp)) } } }
            item("genres-h") { Section("Genres", action = "See all") { app.go("genres") } }
            item("genres") { FlowRow(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { Genres.all.take(14).forEach { x -> Chip(x, false) { app.go("genre/" + android.net.Uri.encode(x)) } } } }
            return@Page
        }
        if (sug.isNotEmpty() && asked != q.trim()) items(sug.take(6), { "s$it" }) { x -> Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).tap(0.98f) { keys?.hide(); m.submit(x) }.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { Ic(R.drawable.ic_magnifying_glass, 18.dp, c.text3); T(x, modifier = Modifier.weight(1f).padding(horizontal = 14.dp), lines = 1); IconBtn(R.drawable.ic_arrow_up_left, "Edit $x", size = 16.dp, tint = c.text3) { m.type(x) } } }
        if (asked.isEmpty() && net.online) { item("sk") { Spacer(Modifier.height(10.dp)); RowSkeleton(5) }; return@Page }
        item("kinds") { Chips(Kind.entries.map { it.label }, kind.ordinal, Modifier.padding(vertical = 12.dp)) { m.pick(Kind.entries[it]) } }
        s.correction?.let { x -> item("fix") { T(if (s.also) "Including results for $x." else "No close match for \"$asked\". Showing results for $x.", Type.sub, c.text2, Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) } }

        val h = s.hits; val songs = h.tracks.apply(f); val top = kind == Kind.TOP
        if ((top || kind == Kind.SONGS) && mine.isNotEmpty()) { item("mine-h") { Section("In your library") }; tracks(mine.take(if (top) 4 else 12).map { it.track }, "Search", "m") }
        if ((top || kind == Kind.SONGS) && byLyrics.isNotEmpty()) { item("ly-h") { Section("Matches in saved lyrics") }; tracks(byLyrics.map { it.track }, "Search", "l") }
        if (net.online) {
            if (top) {
                val lead = h.artists.firstOrNull()?.takeIf { maxOf(Fuzzy.score(asked, it.name), s.correction?.let { x -> Fuzzy.score(x, it.name) } ?: 0.0) > 0.8 }
                if (lead != null) { item("lead-h") { Section("Top result") }; item("lead") { Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().tap(0.98f) { open { app.open(lead) } }.frost(RoundedCornerShape(24.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) { Cover(lead.artwork, lead.name, Modifier.size(84.dp), RoundedCornerShape(50), 260, R.drawable.ic_user); Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { T(lead.name, Type.title, lines = 2); T("Artist on ${lead.source.label}", Type.sub, c.text2) }; Ic(R.drawable.ic_caret_right, 18.dp, c.text3) } } }
            }
            if ((top || kind == Kind.SONGS) && songs.isNotEmpty()) { item("songs-h") { Section("Songs", action = if (top) "See all" else null) { m.pick(Kind.SONGS) } }; tracks(if (top) songs.take(8) else songs, "Search: $asked", "w") }
            if (top) {
                if (h.artists.isNotEmpty()) { item("ar-h") { Section("Artists", action = "See all") { m.pick(Kind.ARTISTS) } }; item("ar") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(h.artists.take(10), { it.id }) { ArtistCard(it) } } } }
                fun shelf(k: String, title: String, l: List<Album>, to: Kind) { if (l.isNotEmpty()) { item("$k-h") { Section(title, action = "See all") { m.pick(to) } }; item(k) { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(l.take(12), { it.id }) { AlbumCard(it) } } } } }
                shelf("al", "Albums", h.albums, Kind.ALBUMS); shelf("pl", "Playlists", h.playlists, Kind.PLAYLISTS)
                if (h.videos.isNotEmpty()) { item("v-h") { Section("Music videos", "Official 30 second previews", "See all") { m.pick(Kind.VIDEOS) } }; item("v") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(h.videos, { it.key }) { VideoCard(it, Modifier.width(220.dp)) } } } }
                shelf("pc", "Podcasts", h.podcasts, Kind.PODCASTS)
            }
            when (kind) {
                Kind.ARTISTS -> items(h.artists, { it.id }) { a -> ArtistRow(a) { open { app.open(a) } } }
                Kind.ALBUMS, Kind.PLAYLISTS, Kind.PODCASTS -> items(when (kind) { Kind.ALBUMS -> h.albums; Kind.PLAYLISTS -> h.playlists; else -> h.podcasts }, { it.id }) { a -> MediaRow(a.artwork, a.title, listOfNotNull(a.artist, a.year.takeIf { it > 0 }?.toString(), a.trackCount.takeIf { it > 0 }?.let { plural(it, if (kind == Kind.PODCASTS) "episode" else "song") }).joinToString("  "), icon = R.drawable.ic_vinyl_record, preview = a.isPreview, onLong = { albumMenu(app, a) }) { open { app.open(a) } } }
                Kind.VIDEOS -> items(h.videos.chunked(2), { it[0].key }) { p -> Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) { p.forEach { VideoCard(it, Modifier.weight(1f)) }; if (p.size == 1) Spacer(Modifier.weight(1f)) } }
                else -> Unit
            }
            if (s.loading) item("load") { if (h.isEmpty) RowSkeleton() else Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { com.laisadevstudio.beatdrop.ui.player.Spinner(26.dp) } }
            else if (h.isEmpty || (kind == Kind.SONGS && songs.isEmpty())) item("none") { if (s.failed.size >= 4) Failed("The music sources didn't answer.") { m.submit(asked) } else Empty(R.drawable.ic_magnifying_glass, "No results", if (f.on) "Your filters hide everything. Try removing one." else "Check the spelling or try fewer words.", if (f.on) "Remove filters" else null) { m.filter.value = SearchFilter() } }
            else if (s.failed.isNotEmpty()) item("part") { T("${s.failed.joinToString { it.label }} didn't answer, so some results may be missing.", Type.sub, c.text3, Modifier.padding(20.dp)) }
        } else if (mine.isEmpty()) item("off") { Empty(R.drawable.ic_wifi_slash, "Not in your library", "Online search needs a connection.") }
    }
}

@Composable
fun VideoCard(t: Track, modifier: Modifier) {
    val app = LocalApp.current
    Column(modifier.tap(onLong = { trackMenu(app, t) }) { app.video(t) }) { Box { Cover(t.artwork, t.title, Modifier.fillMaxWidth().aspectRatio(16 / 9f), RoundedCornerShape(14.dp), 480, R.drawable.ic_film_strip); Ic(R.drawable.ic_play_circle_fill, 38.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.92f), modifier = Modifier.align(Alignment.Center)) }; T(t.title, Type.sub.copy(fontWeight = Type.head.fontWeight), modifier = Modifier.padding(top = 8.dp), lines = 1); T(t.artist, Type.cap, Bd.colors.text2, lines = 1) }
}

private fun filterSheet(app: AppState, m: SearchModel) = app.sheet {
    val f by m.filter.collectAsStateWithLifecycle()
    SheetTitle("Filter and sort songs")
    Row(Modifier.padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { T("Full songs only", modifier = Modifier.weight(1f)); Switch(f.full, "Full songs only") { m.filter.value = f.copy(full = it) } }
    Row(Modifier.padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { T("Can be downloaded", modifier = Modifier.weight(1f)); Switch(f.download, "Can be downloaded") { m.filter.value = f.copy(download = it) } }
    FlowRow(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { SearchSort.entries.forEach { x -> Chip(x.label, x == f.sort) { m.filter.value = f.copy(sort = x) } } }
}
