package com.laisadevstudio.beatdrop.data

import android.content.Context
import android.net.Uri
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.playback.PlaybackBlocked
import com.laisadevstudio.beatdrop.playback.TrackSources
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.random.Random

/** Online shelves of the home screen, saved so the page opens instantly and still has content offline. */
@Serializable
data class Feed(
    val at: Long = 0,
    val trending: List<Track> = emptyList(),
    val underground: List<Track> = emptyList(),
    val charts: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val chartAlbums: List<Album> = emptyList(),
    val fresh: List<Album> = emptyList(),
    val playlists: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val radio: List<Track> = emptyList(),
    val mixes: List<Album> = emptyList(),
    val weekly: Album? = null,
) { val isEmpty get() = trending.isEmpty() && charts.isEmpty() && albums.isEmpty() && radio.isEmpty() && playlists.isEmpty() }

data class SearchState(val hits: Hits = Hits(), val loading: Boolean = false, val correction: String? = null, val failed: Set<Source> = emptySet(), val page: Int = 0, val more: Boolean = true, /** The words as typed also gave results. */ val also: Boolean = false)

class Catalog(private val context: Context, private val http: Http, private val settings: Settings, private val library: Library, private val net: NetworkMonitor, private val scope: CoroutineScope) {
    val country: String get() = settings.now.country.ifEmpty { Locale.getDefault().country.takeIf { it.length == 2 } ?: "US" }.lowercase()
    val audius = AudiusProvider(http)
    val archive = ArchiveProvider(http)
    val deezer = DeezerProvider(http)
    val itunes = ITunesProvider(http) { country }
    val podcasts = PodcastProvider(http) { country }
    val radio = RadioProvider(http)
    val providers: List<MusicProvider> = listOf(audius, archive, podcasts, radio, deezer, itunes)
    private fun on(p: MusicProvider) = p.source in settings.now.sources
    private fun provider(s: Source) = providers.firstOrNull { it.source == s }

    /** Recently seen headers, so album and artist pages open with their title and cover already in place. */
    val albumHints = ConcurrentHashMap<String, Album>()
    val artistHints = ConcurrentHashMap<String, Artist>()

    // Playback ---------------------------------------------------------------------------------------

    suspend fun locate(t: Track, downloaded: File?): TrackSources.Located {
        if (downloaded != null) return TrackSources.Located(Uri.fromFile(downloaded), null)
        t.localUri?.let { return TrackSources.Located(Uri.parse(it), null) }
        val n = net.now; val p = settings.now
        val q = if (n.metered) p.cellQuality else p.wifiQuality
        val key = "${t.key}@${if (t.source == Source.ARCHIVE) q.name else "std"}"
        if (n.online && n.metered && !p.cellStreaming) throw PlaybackBlocked("Streaming on mobile data is off. Turn it on in Settings, or use Wi-Fi.")
        val url = provider(t.source)?.streamUrl(t, q) ?: throw PlaybackBlocked("${t.source.label} has no playable link for this song")
        return TrackSources.Located(Uri.parse(url), if (t.isLive) null else key)
    }

    // Search -------------------------------------------------------------------------------------------

    /** Every source answers on its own schedule; results appear as they arrive and are ranked together. */
    fun search(q: String, kind: Kind, page: Int, before: Hits = Hits()): Flow<SearchState> = channelFlow {
        val lock = Mutex(); var raw = Hits(); val failed = mutableSetOf<Source>(); var correction: String? = null; var got = 0
        suspend fun show(loading: Boolean) { val ranked = rank(q, raw, kind); send(SearchState(merge(before, ranked), loading, correction, failed.toSet(), page, got > 0)) }
        send(SearchState(before, true, page = page))
        coroutineScope {
            providers.filter(::on).forEach { p ->
                launch {
                    val h = try { withTimeout(14_000) { p.search(q, kind, page) } } catch (e: TimeoutCancellationException) { lock.withLock { failed += p.source }; Hits() } catch (e: CancellationException) { throw e } catch (e: Exception) { lock.withLock { failed += p.source }; Hits() }
                    lock.withLock { raw = raw + h; if (!h.isEmpty) got++; show(true) }
                }
            }
        }
        remember(raw)
        // Nothing convincing, or only a name nobody listens to: look for the closest known spelling and search again with that.
        val weak = raw.best(q) < 0.62
        if (page == 0 && (weak || !raw.wellKnown(q))) {
            val fix = Fuzzy.correct(q, vocabulary())
            if (fix != null) {
                correction = fix
                val again = providers.filter(::on).map { p -> async { runCatching { withTimeout(14_000) { p.search(fix, kind, 0) } }.getOrDefault(Hits()) } }.awaitAll().fold(Hits(), Hits::plus)
                remember(again); if (!again.isEmpty) got++
                send(SearchState(if (weak) merge(rank(fix, again, kind), rank(q, raw, kind)) else rank(q, raw + again, kind), false, fix, failed.toSet(), 0, got > 0, also = !weak)); return@channelFlow
            }
        }
        show(false)
    }

    private fun Hits.best(q: String) = maxOf(tracks.maxOfOrNull { Fuzzy.score(q, "${it.title} ${it.artist}") } ?: 0.0, artists.maxOfOrNull { Fuzzy.score(q, it.name) } ?: 0.0, albums.maxOfOrNull { Fuzzy.score(q, "${it.title} ${it.artist}") } ?: 0.0, podcasts.maxOfOrNull { Fuzzy.score(q, it.title) } ?: 0.0)

    /** Something close to the query that people actually play, so the spelling can be trusted. */
    private fun Hits.wellKnown(q: String) = artists.any { it.fans > 20_000 && Fuzzy.score(q, it.name) > 0.8 } || tracks.any { it.popularity > 100_000 && maxOf(Fuzzy.score(q, it.title), Fuzzy.score(q, "${it.title} ${it.artist}"), Fuzzy.score(q, "${it.artist} ${it.title}")) > 0.8 } ||
        albums.any { it.popularity > 1000 && maxOf(Fuzzy.score(q, it.title), Fuzzy.score(q, "${it.title} ${it.artist}")) > 0.8 } || podcasts.any { Fuzzy.score(q, it.title) > 0.8 }

    private fun merge(a: Hits, b: Hits) = Hits((a.tracks + b.tracks).distinctBy { it.key }, (a.artists + b.artists).distinctBy { it.id }, (a.albums + b.albums).distinctBy { it.id }, (a.playlists + b.playlists).distinctBy { it.id }, (a.videos + b.videos).distinctBy { it.key }, (a.podcasts + b.podcasts).distinctBy { it.id })

    private fun remember(h: Hits) { (h.albums + h.playlists + h.podcasts).forEach { albumHints[it.id] = it }; h.artists.forEach { artistHints[it.id] = it } }

    companion object {
        /** Text match decides first, then whether the full song can be played, then popularity. */
        fun rank(q: String, h: Hits, kind: Kind): Hits {
            fun pop(n: Long) = ln(1.0 + n) / 18.0
            fun t(x: Track) = maxOf(Fuzzy.score(q, "${x.title} ${x.artist}"), Fuzzy.score(q, "${x.artist} ${x.title}"), Fuzzy.score(q, x.title) * 0.97, Fuzzy.score(q, x.artist) * 0.95) * 10 + pop(x.popularity) * 1.6 + (if (x.access == Access.FULL) 0.7 else 0.0)
            val floor = if (kind == Kind.TOP) 3.2 else 2.0
            val songs = h.tracks.map { it to t(it) }.filter { it.second > floor }.sortedByDescending { it.second }.map { it.first }
            // The same recording from two catalogues is shown once, in its most playable form.
            val seen = HashMap<String, Int>(); val out = ArrayList<Track>()
            songs.forEach { s -> val k = s.title.norm() + "|" + s.artist.norm(); val i = seen[k]; if (i == null) { seen[k] = out.size; out += s } else if (out[i].access != Access.FULL && s.access == Access.FULL) out[i] = s else if (out[i].access == s.access && abs(out[i].durationMs - s.durationMs) > 5000) out += s }
            fun a(x: Album) = maxOf(Fuzzy.score(q, "${x.title} ${x.artist}"), Fuzzy.score(q, "${x.artist} ${x.title}"), Fuzzy.score(q, x.artist) * 0.92) * 10 + pop(x.popularity) + if (x.isPreview) 0.0 else 0.4
            return Hits(
                out, h.artists.map { it to Fuzzy.score(q, it.name) * 10 + pop(it.fans) * 3 }.filter { it.second > 3 }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.name.norm() + it.source.name },
                h.albums.sortedByDescending(::a).distinctBy { it.title.norm() + "|" + it.artist.norm() }, h.playlists.sortedByDescending(::a), h.videos.sortedByDescending(::t), h.podcasts.sortedByDescending { Fuzzy.score(q, "${it.title} ${it.artist}") },
            )
        }
    }

    /** The listener's own songs, tolerant of typos; works offline. */
    suspend fun searchLibrary(q: String): List<TrackRow> = withContext(Dispatchers.Default) {
        library.rows.value.map { it to maxOf(Fuzzy.score(q, "${it.title} ${it.artist}"), Fuzzy.score(q, it.title), Fuzzy.score(q, it.artist), it.album?.let { a -> Fuzzy.score(q, a) * 0.95 } ?: 0.0) }.filter { it.second >= 0.55 }.sortedByDescending { it.second + ln(1.0 + it.first.playCount) / 50 }.take(40).map { it.first }
    }

    /** Matches words of lyrics that were saved when the song was played. */
    suspend fun searchLyrics(q: String): List<TrackRow> = if (q.trim().split(' ').size < 2) emptyList() else library.dao.byLyrics(q.fold().trim())

    suspend fun suggest(q: String): List<String> {
        val own = withContext(Dispatchers.Default) { (library.rows.value.asSequence().flatMap { sequenceOf(it.artist, it.title) } + vocab.asSequence()).distinct().map { it to Fuzzy.score(q, it) }.filter { it.second > 0.6 }.sortedByDescending { it.second }.take(4).map { it.first }.toList() }
        val web = if (net.now.online && on(deezer)) runCatching { withTimeout(4000) { deezer.suggest(q) } }.getOrDefault(emptyList()) else emptyList()
        return (own.take(2) + web + own).distinctBy { it.norm() }.filter { it.norm() != q.norm() }.take(8)
    }

    private val vocabFile = File(context.filesDir, "artists.txt")
    @Volatile private var vocab: List<String> = emptyList()
    private val vocabLock = Mutex()
    /** Names of well-known artists across all genres, refreshed weekly, for spelling correction. */
    suspend fun vocabulary(): List<String> = vocabLock.withLock {
        withContext(Dispatchers.IO) {
            if (vocab.isEmpty() && vocabFile.exists()) vocab = vocabFile.readLines()
            if ((vocab.size < 100 || System.currentTimeMillis() - vocabFile.lastModified() > 7 * 86_400_000L) && net.now.online && on(deezer)) {
                val names = runCatching { withTimeout(12_000) { deezer.genreIds().map { id -> async { runCatching { deezer.genreArtists(id).map { it.name } }.getOrDefault(emptyList()) } }.awaitAll().flatten().distinct() } }.getOrDefault(emptyList())
                if (names.size > vocab.size / 2 && names.isNotEmpty()) { vocab = names; vocabFile.writeText(names.joinToString("\n")) }
            }
        }
        vocab + library.rows.value.flatMap { listOf(it.artist, it.title) }.distinct()
    }

    // Pages ----------------------------------------------------------------------------------------------

    suspend fun album(id: String): Album {
        val s = id.substringBefore(':'); val raw = id.substringAfter(':')
        if (s == "local") {
            val t = library.rows.value.filter { it.track.isLocal && it.album == raw }.map { it.track }.sortedBy { it.trackNo }
            return Album(id, raw, t.map { it.artist }.distinct().let { if (it.size == 1) it[0] else "Various artists" }, Source.LOCAL, artwork = t.firstOrNull()?.artwork, tracks = t, trackCount = t.size, year = t.firstOrNull()?.year ?: 0, genre = t.firstOrNull()?.genre)
        }
        if (s == "mix") return (feed.value.mixes + listOfNotNull(feed.value.weekly)).firstOrNull { it.id == id } ?: throw java.io.IOException("This mix has been replaced by a newer one")
        val a = provider(source(s))?.album(raw) ?: throw java.io.IOException("This page is no longer available")
        // Artwork order: provider first, then the artwork seen in search or charts.
        return a.copy(artwork = a.artwork ?: albumHints[id]?.artwork, description = a.description ?: albumHints[id]?.description).also { albumHints[id] = it.copy(tracks = emptyList()) }
    }

    private fun source(s: String) = Source.entries.firstOrNull { it.name.equals(s, true) } ?: throw java.io.IOException("Unknown source")

    suspend fun artist(id: String): ArtistPage {
        val s = id.substringBefore(':'); val raw = id.substringAfter(':')
        val page = if (s == "local") {
            val t = library.rows.value.filter { it.artist == raw }
            val albums = t.filter { it.album != null && it.track.isLocal }.groupBy { it.album!! }.map { (n, l) -> Album("local:$n", n, raw, Source.LOCAL, artwork = l[0].track.artwork, trackCount = l.size, year = l[0].year) }
            ArtistPage(Artist(id, raw, Source.LOCAL, artwork = t.firstOrNull()?.track?.artwork), t.sortedByDescending { it.playCount }.map { it.track }, albums)
        } else provider(source(s))?.artist(raw) ?: throw java.io.IOException("This artist is no longer available")
        (page.albums + page.singles + page.playlists).forEach { albumHints[it.id] = it }; (page.related + page.artist).forEach { artistHints[it.id] = it }
        return page
    }

    /** Short biography with attribution. Only accepted when the article is clearly about a musician. */
    suspend fun bio(name: String): Pair<String, String>? = runCatching {
        if (name.length < 2 || !net.now.online) return null
        val hit = http.json(http.url("https://en.wikipedia.org/w/rest.php/v1/search/page", "q" to "$name musician", "limit" to 4), 10080).arr("pages").firstOrNull { p -> p.str("title")?.replace(Regex("\\s*\\(.*\\)$"), "")?.norm() == name.norm() } ?: return null
        val o = http.json("https://en.wikipedia.org/api/rest_v1/page/summary/" + Uri.encode(hit.str("key") ?: return null), 10080)
        val text = o.str("extract") ?: return null
        if (o.str("type") != "standard" || !Regex("sing|music|rapper|band|duo|producer|dj\\b|group|composer|songwriter|label", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
        text to (o.obj("content_urls")?.obj("desktop")?.str("page") ?: "https://en.wikipedia.org")
    }.getOrNull()

    // Home and recommendations -----------------------------------------------------------------------------

    private val feedFile = File(context.filesDir, "home.json")
    private val _feed = MutableStateFlow(Feed())
    val feed: StateFlow<Feed> = _feed
    val refreshing = MutableStateFlow(false)
    val feedError = MutableStateFlow<String?>(null)
    private val feedLock = Mutex()

    init { scope.launch(Dispatchers.IO) { runCatching { AppJson.decodeFromString(Feed.serializer(), feedFile.readText()) }.getOrNull()?.let { if (_feed.value.isEmpty) publish(it) } } }

    private fun publish(f: Feed) { (f.albums + f.chartAlbums + f.fresh + f.playlists + f.mixes + listOfNotNull(f.weekly)).forEach { albumHints[it.id] = it.copy(tracks = emptyList()) }; f.artists.forEach { artistHints[it.id] = it }; _feed.value = f }

    suspend fun refresh(force: Boolean) = feedLock.withLock {
        val old = _feed.value
        if (!net.now.online) { feedError.value = if (old.isEmpty) "You're offline" else null; return@withLock }
        if (!force && !old.isEmpty && System.currentTimeMillis() - old.at < 45 * 60_000) return@withLock
        refreshing.value = true
        try {
            coroutineScope {
                val lost = java.util.concurrent.atomic.AtomicInteger()
                // One slow answer should not cost the listener a whole shelf, so each source gets a second try.
                suspend fun <T> get(p: MusicProvider, was: T, f: suspend () -> T): T {
                    if (!on(p)) return empty(was)
                    repeat(2) { i -> try { return withTimeout(12_000) { f() } } catch (e: TimeoutCancellationException) { } catch (e: CancellationException) { throw e } catch (e: Exception) { if (i == 0) delay(1200) } }
                    lost.incrementAndGet(); return was
                }
                val trending = async { get(audius, old.trending) { audius.trending(limit = 60) } }
                val under = async { get(audius, old.underground) { audius.underground(40) } }
                val charts = async { get(itunes, old.charts) { itunes.chartSongs() } }
                val albums = async { get(audius, old.albums) { audius.trendingPlaylists(true) } }
                val playlists = async { get(audius, old.playlists) { audius.trendingPlaylists(false) } }
                val chartAlbums = async { get(itunes, old.chartAlbums) { itunes.chartAlbums() } }
                val fresh = async { get(archive, old.fresh) { archive.fresh() } }
                val stars = async { get(deezer, old.artists.filter { it.source == Source.DEEZER }) { deezer.chartArtists() } }
                val radios = async { get(radio, old.radio) { radio.stations() } }
                // Show the quick shelves first; personal mixes take a little longer.
                val tr = trending.await()
                val indie = tr.filter { it.artistId != null }.distinctBy { it.artistId }.take(12).map { Artist(it.artistId!!, it.artist, it.source, it.artwork) }
                val rest = listOf(under, charts, albums, playlists, chartAlbums, fresh, stars, radios)
                fun <T> Deferred<List<T>>.orOld(was: List<T>) = if (isCompleted) getCompleted() else was
                fun now() = Feed(System.currentTimeMillis(), tr, under.orOld(old.underground), charts.orOld(old.charts), albums.orOld(old.albums), chartAlbums.orOld(old.chartAlbums), fresh.orOld(old.fresh), playlists.orOld(old.playlists), (indie + stars.orOld(old.artists.filter { it.source == Source.DEEZER })).shuffled(Random(dayOfYear())), radios.orOld(old.radio), old.mixes, old.weekly)
                // On a first start one slow source must not hold back the others.
                if (old.isEmpty && withTimeoutOrNull(4000) { rest.joinAll() } == null) now().takeIf { !it.isEmpty }?.let(::publish)
                rest.joinAll(); var f = now(); publish(f)
                if (on(audius)) { f = f.copy(mixes = runCatching { mixes(f) }.getOrDefault(old.mixes), weekly = runCatching { weekly(f, old.weekly) }.getOrDefault(old.weekly)); publish(f) }
                feedError.value = if (f.isEmpty) "The music sources didn't answer. Pull down to try again." else null
                // Something was missing: allow another look in five minutes instead of forty-five.
                if (lost.get() > 0) f = f.copy(at = System.currentTimeMillis() - 40 * 60_000).also { _feed.value = it }
                if (!f.isEmpty) withContext(Dispatchers.IO) { runCatching { feedFile.writeText(AppJson.encodeToString(Feed.serializer(), f)) } }
            }
        } finally { refreshing.value = false }
    }

    @Suppress("UNCHECKED_CAST") private fun <T> empty(like: T): T = (if (like is List<*>) emptyList<Any>() else like) as T
    private fun dayOfYear() = Calendar.getInstance().run { get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR) }
    private fun week() = Calendar.getInstance().run { "${get(Calendar.YEAR)}-${get(Calendar.WEEK_OF_YEAR)}" }

    data class Taste(val genres: Map<String, Double>, val moods: Map<String, Double>, val artists: Map<String, Double>, val bpm: Int, val heard: Set<String>) { val cold get() = genres.isEmpty() }

    /** Built only from what this listener played, liked and chose. Nothing leaves the device. */
    suspend fun taste(): Taste = withContext(Dispatchers.Default) {
        val rows = (library.dao.recent(200).first() + library.dao.mostPlayed(200).first() + library.dao.liked().first()).distinctBy { it.key }
        val g = HashMap<String, Double>(); val m = HashMap<String, Double>(); val a = HashMap<String, Double>(); val now = System.currentTimeMillis()
        rows.forEach { r ->
            val age = (now - r.lastPlayedAt).coerceAtLeast(0) / 86_400_000.0
            val w = (ln(1.0 + r.playCount) + (if (r.liked) 1.5 else 0.0) - r.skipCount * 0.3).coerceAtLeast(0.1) / (1 + age / 30)
            r.genre?.takeIf { r.track.source != Source.PODCAST }?.let { g.merge(it, w, Double::plus) }; r.track.mood?.let { m.merge(it, w, Double::plus) }; a.merge(r.artist, w, Double::plus)
        }
        settings.now.genres.forEach { g.merge(it, 0.8, Double::plus) }
        val bpms = rows.map { it.track.bpm }.filter { it > 0 }
        Taste(g, m, a, if (bpms.isEmpty()) 0 else bpms.sorted()[bpms.size / 2], rows.map { it.key }.toSet())
    }

    private fun score(t: Track, taste: Taste): Double {
        val gMax = taste.genres.values.maxOrNull() ?: 1.0; val mMax = taste.moods.values.maxOrNull() ?: 1.0
        return (taste.genres[t.genre] ?: 0.0) / gMax * 3 + (taste.moods[t.mood] ?: 0.0) / mMax * 1.5 + (if (t.artist in taste.artists) 1.0 else 0.0) + (if (taste.bpm > 0 && t.bpm > 0) 1.0 - (abs(t.bpm - taste.bpm) / 60.0).coerceAtMost(1.0) else 0.0) + ln(1.0 + t.popularity) / 12
    }

    private fun spread(l: List<Track>, perArtist: Int = 2): List<Track> { val n = HashMap<String, Int>(); return l.filter { val c = n.merge(it.artist, 1, Int::plus)!!; c <= perArtist } }
    private fun songs(l: List<Track>) = l.filter { it.durationMs in 60_000..720_000 }

    private suspend fun mixes(f: Feed): List<Album> = coroutineScope {
        val taste = taste(); val r = Random(dayOfYear())
        val genres = if (taste.cold) f.trending.mapNotNull { it.genre }.filter { it in Genres.all }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } else taste.genres.entries.sortedByDescending { it.value }.map { it.key }.filter { it in Genres.all }
        val byGenre = genres.take(4).map { g -> async { runCatching { val l = songs(audius.trending(g, "month", 50)); g to spread(l.sortedByDescending { score(it, taste) + r.nextDouble() * 1.5 }).take(25) }.getOrNull() } }.awaitAll().filterNotNull().filter { it.second.size >= 5 }
        val mood = (taste.moods.entries.sortedByDescending { it.value }.map { it.key } + "Peaceful").firstOrNull { m -> Moods.all.any { it.audius == m } } ?: "Peaceful"
        val moodMix = async { runCatching { Moods.all.first { it.audius == mood }.name to spread(songs(audius.byMood(mood)).shuffled(r)).take(25) }.getOrNull() }
        byGenre.map { (g, l) -> mix("mix:g-$g", "$g mix", if (taste.cold) "Popular on Audius this month" else "Because you play $g", l) } + listOfNotNull(moodMix.await()?.takeIf { it.second.size >= 5 }?.let { (n, l) -> mix("mix:m-$n", "$n mix", l.take(3).joinToString { it.artist }, l) })
    }

    private suspend fun weekly(f: Feed, old: Album?): Album? {
        val id = "mix:weekly-${week()}"; if (old?.id == id && old.tracks.size >= 10) return old
        val taste = taste(); val r = Random(id.hashCode())
        val extra = taste.genres.entries.sortedByDescending { it.value }.map { it.key }.filter { it in Genres.all }.take(3).flatMap { g -> runCatching { audius.trending(g, "month", 50, 20) }.getOrDefault(emptyList()) }
        val pool = songs((f.underground + extra + f.trending).distinctBy { it.key }).filter { it.key !in taste.heard && it.artist !in taste.artists }
        val pick = spread(pool.sortedByDescending { score(it, taste) + r.nextDouble() * 2 }, 1).take(30)
        return if (pick.size < 5) null else mix(id, "Discover Weekly", "New artists, refreshed every week", pick)
    }

    private fun mix(id: String, title: String, sub: String, l: List<Track>) = Album(id, title, sub, Source.AUDIUS, artwork = l.firstOrNull()?.artwork, trackCount = l.size, kind = CollectionKind.MIX, tracks = l, description = sub)

    /** Autoplay: continues in the spirit of the last songs, online or from the device. */
    suspend fun similar(seed: List<Track>, exclude: Set<String>): List<Track> = coroutineScope {
        val last = seed.last(); val offline = !net.now.online || !on(audius) || (net.now.metered && !settings.now.cellStreaming)
        val heard = library.dao.recent(60).first().map { it.key }.toSet()
        fun rate(t: Track) = (if (t.genre != null && t.genre == last.genre) 3.0 else 0.0) + (if (t.mood != null && t.mood == last.mood) 2.0 else 0.0) + (if (t.bpm > 0 && last.bpm > 0) 2.0 - (abs(t.bpm - last.bpm) / 20.0).coerceAtMost(2.0) else 0.0) + (if (t.artist == last.artist) 0.6 else 0.0) - (if (t.key in heard) 4.0 else 0.0) + Random.nextDouble()
        if (offline || last.isLocal) {
            val have = library.rows.value.map { it.track }.filter { (it.isLocal || (context as? OfflineIndex)?.isOffline(it.key) == true) && it.key !in exclude }
            if (have.size >= 5 || offline) return@coroutineScope spread(have.sortedByDescending(::rate)).take(12)
        }
        val g = last.genre?.takeIf { it in Genres.all } ?: seed.mapNotNull { it.genre }.lastOrNull { it in Genres.all }
        val a = async { runCatching { audius.trending(g, "month", 60) }.getOrDefault(emptyList()) }
        val b = async { last.mood?.let { m -> runCatching { audius.byMood(m, g) }.getOrDefault(emptyList()) } ?: emptyList() }
        spread(songs((a.await() + b.await()).distinctBy { it.key }).filter { it.key !in exclude }.sortedByDescending(::rate)).take(12)
    }

    /** Fills in missing covers for the listener's own files from permitted public artwork, never a random picture. */
    suspend fun coverFor(t: Track): String? = runCatching {
        if (!net.now.online || t.artist == "Unknown artist") return null
        val h = deezer.search("${t.artist} ${t.album ?: t.title}", Kind.SONGS, 0).tracks.firstOrNull { Fuzzy.score(t.artist, it.artist) > 0.85 && (Fuzzy.score(t.title, it.title) > 0.85 || (t.album != null && Fuzzy.score(t.album, it.album.orEmpty()) > 0.85)) }
        h?.artwork
    }.getOrNull()
}

/** Lets the catalogue ask which songs are on the device without depending on the download manager. */
fun interface OfflineIndex { fun isOffline(key: String): Boolean }
