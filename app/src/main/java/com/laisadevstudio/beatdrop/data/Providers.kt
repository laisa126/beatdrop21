package com.laisadevstudio.beatdrop.data

import android.util.Xml
import com.laisadevstudio.beatdrop.core.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder

enum class Kind(val label: String) { TOP("Top"), SONGS("Songs"), ARTISTS("Artists"), ALBUMS("Albums"), PLAYLISTS("Playlists"), VIDEOS("Videos"), PODCASTS("Podcasts") }

data class Hits(
    val tracks: List<Track> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val playlists: List<Album> = emptyList(),
    val videos: List<Track> = emptyList(),
    val podcasts: List<Album> = emptyList(),
) {
    operator fun plus(o: Hits) = Hits(tracks + o.tracks, artists + o.artists, albums + o.albums, playlists + o.playlists, videos + o.videos, podcasts + o.podcasts)
    val isEmpty get() = tracks.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && videos.isEmpty() && podcasts.isEmpty()
}

/**
 * One music source. BeatDrop's original YouTube extractor lived behind a single service; here every
 * source is an adapter over a documented public endpoint, and each one can be switched off by the user.
 */
interface MusicProvider {
    val source: Source
    val about: String
    /** What the listener gets: full songs, previews, or live radio. */
    val access: Access
    suspend fun search(q: String, kind: Kind, page: Int): Hits = Hits()
    suspend fun album(id: String): Album? = null
    suspend fun artist(id: String): ArtistPage? = null
    /** Called right before playback, so expiring links are always fresh. */
    suspend fun streamUrl(t: Track, quality: Quality): String? = pick(t.streams, quality)?.url
}

fun pick(v: List<StreamVariant>, q: Quality): StreamVariant? {
    if (v.isEmpty()) return null
    val lossy = v.filter { !it.lossless }.sortedBy { it.kbps }
    return when (q) {
        Quality.LOSSLESS -> v.firstOrNull { it.lossless } ?: lossy.lastOrNull()
        Quality.HIGH -> lossy.lastOrNull() ?: v.first()
        else -> lossy.lastOrNull { it.kbps in 1..q.maxKbps } ?: lossy.firstOrNull() ?: v.first()
    }
}

private const val PAGE = 25

class AudiusProvider(private val http: Http) : MusicProvider {
    override val source = Source.AUDIUS
    override val access = Access.FULL
    override val about = "Full songs published by independent artists. Downloads appear where the artist allows them."
    private val base = "https://api.audius.co/v1"
    private fun u(path: String, vararg q: Pair<String, Any?>) = http.url("$base/$path", *q, "app_name" to "BeatDrop")

    fun track(o: JsonObject): Track? {
        val id = o.str("id") ?: return null
        val gate = o.obj("access")
        if (o.bool("is_delete") || o.bool("is_stream_gated") || gate?.get("stream")?.toString() == "false" || o["is_streamable"]?.toString() == "false") return null
        val user = o.obj("user")
        val download = o.bool("is_downloadable") && !o.bool("is_download_gated") && gate?.get("download")?.toString() != "false"
        return Track(
            key = "audius:$id", title = o.str("title") ?: return null, artist = user?.str("name")?.trim() ?: "Audius artist", source = Source.AUDIUS,
            artistId = user?.str("id")?.let { "audius:$it" }, artwork = art(o.obj("artwork")), durationMs = o.long("duration") * 1000,
            genre = o.str("genre"), mood = o.str("mood"), bpm = Math.round((o.str("bpm")?.toFloatOrNull() ?: 0f)), musicalKey = o.str("musical_key"),
            isrc = o.str("isrc"), year = o.str("release_date")?.take(4)?.toIntOrNull() ?: 0, license = o.str("license"),
            webUrl = o.str("permalink")?.let { "https://audius.co$it" }, popularity = o.long("play_count"),
            streams = listOf(StreamVariant(u("tracks/$id/stream"), "mp3", 320)),
            downloadUrl = if (download) u("tracks/$id/download") else null, description = o.str("description"),
        )
    }

    /** Mirrors travel in the URL fragment; the image client tries them when the first node is down. */
    private fun art(o: JsonObject?, big: String = "480x480"): String? {
        if (o == null) return null
        val url = o.str(big) ?: o.str("150x150") ?: return null
        val mirrors = o.strs("mirrors")
        return if (mirrors.isEmpty()) url else url + "#" + mirrors.joinToString("|")
    }

    fun artist(o: JsonObject): Artist? {
        return Artist(
            id = "audius:" + (o.str("id") ?: return null), name = o.str("name")?.trim() ?: return null, source = source,
            artwork = art(o.obj("profile_picture")), cover = art(o.obj("cover_photo"), "2000x") ?: art(o.obj("cover_photo"), "640x"),
            bio = o.str("bio"), bioSource = "Audius", fans = o.long("follower_count"), webUrl = o.str("handle")?.let { "https://audius.co/$it" },
        )
    }

    fun playlist(o: JsonObject): Album? {
        val user = o.obj("user")
        return Album(
            id = "audius:" + (o.str("id") ?: return null), title = o.str("playlist_name") ?: return null, artist = user?.str("name") ?: "Audius", source = source,
            artistId = user?.str("id")?.let { "audius:$it" }, artwork = art(o.obj("artwork")), trackCount = o.int("track_count"),
            kind = if (o.bool("is_album")) CollectionKind.ALBUM else CollectionKind.PLAYLIST, description = o.str("description"),
            releaseDate = o.str("release_date"), year = o.str("release_date")?.take(4)?.toIntOrNull() ?: 0,
            webUrl = o.str("permalink")?.let { "https://audius.co$it" }, popularity = o.long("total_play_count"),
        )
    }

    suspend fun trending(genre: String? = null, time: String = "week", limit: Int = 40, offset: Int = 0) =
        http.json(u("tracks/trending", "genre" to genre, "time" to time, "limit" to limit, "offset" to offset), 60).arr("data").mapNotNull(::track)

    suspend fun underground(limit: Int = 40) = http.json(u("tracks/trending/underground", "limit" to limit), 60).arr("data").mapNotNull(::track)

    suspend fun byMood(mood: String, genre: String? = null, limit: Int = 40, offset: Int = 0) =
        http.json(u("tracks/search", "query" to "", "mood" to mood, "genre" to genre, "sort_method" to "popular", "limit" to limit, "offset" to offset), 240).arr("data").mapNotNull(::track)

    suspend fun trendingPlaylists(albums: Boolean) =
        http.json(u("playlists/trending", "type" to if (albums) "album" else null), 120).arr("data").mapNotNull(::playlist)

    override suspend fun search(q: String, kind: Kind, page: Int): Hits = coroutineScope {
        val songs = async {
            if (kind != Kind.TOP && kind != Kind.SONGS) emptyList()
            else http.json(u("tracks/search", "query" to q, "limit" to PAGE, "offset" to page * PAGE)).arr("data").mapNotNull(::track)
        }
        val people = async {
            if (kind != Kind.TOP && kind != Kind.ARTISTS) emptyList()
            else http.json(u("users/search", "query" to q, "limit" to if (kind == Kind.TOP) 6 else PAGE, "offset" to page * PAGE)).arr("data").filter { it.long("track_count") > 0 }.mapNotNull(::artist)
        }
        val lists = async {
            if (kind == Kind.TOP || kind == Kind.ALBUMS || kind == Kind.PLAYLISTS) http.json(u("playlists/search", "query" to q, "limit" to PAGE, "offset" to page * PAGE)).arr("data").mapNotNull(::playlist).filter { it.trackCount > 0 }
            else emptyList()
        }
        val l = lists.await()
        Hits(songs.await(), people.await(), l.filter { it.kind == CollectionKind.ALBUM }, l.filter { it.kind != CollectionKind.ALBUM })
    }

    override suspend fun album(id: String): Album? = coroutineScope {
        val head = async { http.json(u("playlists/$id"), 60).arr("data").firstOrNull()?.let(::playlist) }
        val tracks = async { http.json(u("playlists/$id/tracks"), 60).arr("data").mapNotNull(::track) }
        head.await()?.let { a ->
            val t = tracks.await()
            a.copy(tracks = t.mapIndexed { i, x -> x.copy(album = a.title, albumId = a.id, trackNo = i + 1) }, trackCount = t.size)
        }
    }

    override suspend fun artist(id: String): ArtistPage? = coroutineScope {
        val head = async { http.json(u("users/$id"), 60).obj("data")?.let(::artist) }
        val top = async { runCatching { http.json(u("users/$id/tracks", "sort" to "plays", "limit" to 50), 60).arr("data").mapNotNull(::track).sortedByDescending { it.popularity } }.getOrDefault(emptyList()) }
        val albums = async { runCatching { http.json(u("users/$id/albums", "limit" to 50), 60).arr("data").mapNotNull(::playlist) }.getOrDefault(emptyList()) }
        val lists = async { runCatching { http.json(u("users/$id/playlists", "limit" to 30), 60).arr("data").mapNotNull(::playlist) }.getOrDefault(emptyList()) }
        val related = async { runCatching { http.json(u("users/$id/related", "limit" to 15), 240).arr("data").mapNotNull(::artist) }.getOrDefault(emptyList()) }
        head.await()?.let { ArtistPage(it, top.await(), albums.await(), emptyList(), lists.await(), related.await()) }
    }
}

class ArchiveProvider(private val http: Http) : MusicProvider {
    override val source = Source.ARCHIVE
    override val access = Access.FULL
    override val about = "Creative Commons releases from the Netlabels collection. Full songs, free to download."
    private val scope = "collection:netlabels AND mediatype:audio AND licenseurl:*creativecommons*"
    private val fields = "identifier,title,creator,licenseurl,downloads,date,subject,description"

    private suspend fun query(q: String, sort: String?, page: Int, rows: Int = PAGE): List<Album> = http.json(
        http.url("https://archive.org/advancedsearch.php", "q" to q, "fl[]" to fields, "sort[]" to sort, "rows" to rows, "page" to page + 1, "output" to "json"), 120,
    ).obj("response")?.arr("docs").orEmpty().mapNotNull { d ->
        val id = d.str("identifier") ?: return@mapNotNull null
        val creator = d.strs("creator").firstOrNull()
        Album(
            id = "archive:$id", title = clean(d.str("title") ?: id, creator), artist = creator ?: "Various artists", source = source,
            artistId = creator?.let { "archive:$it" }, artwork = "https://archive.org/services/img/$id", year = d.str("date")?.take(4)?.toIntOrNull() ?: 0,
            releaseDate = d.str("date")?.take(10), genre = d.strs("subject").firstOrNull(), license = license(d.str("licenseurl")),
            webUrl = "https://archive.org/details/$id", popularity = d.long("downloads"),
        )
    }

    /** "Artist - Title [CAT123]" becomes "Title". */
    private fun clean(title: String, creator: String?): String {
        var t = title.replace(Regex("\\s*\\[[^]]{2,16}]\\s*$"), "").replace(Regex("^\\s*\\[[\\w.\\- ]*\\d{2,}]\\s*"), "")
        if (creator != null) t = t.replace(Regex("^" + Regex.escape(creator) + "\\s*[-–—:]\\s*", RegexOption.IGNORE_CASE), "")
        return t.trim().ifEmpty { title }
    }

    fun license(url: String?): String? = url?.let {
        Regex("licenses/([a-z-]+)/([0-9.]+)").find(it)?.let { m -> "CC ${m.groupValues[1].uppercase()} ${m.groupValues[2]}" } ?: if ("zero" in it) "CC0" else if ("publicdomain" in it) "Public domain" else null
    }

    suspend fun newest(page: Int = 0) = query(scope, "publicdate desc", page)

    /** This year's releases that people actually listen to; the raw newest list is mostly untitled noise experiments. */
    suspend fun fresh(): List<Album> {
        val day = java.time.LocalDate.now()
        val heard = query("$scope AND downloads:[150 TO *] AND publicdate:[${day.minusMonths(12)} TO ${day.plusDays(1)}] AND NOT subject:(noise OR harsh OR drone OR audiobook OR radio)", "downloads desc", 0, 60)
        return heard.distinctBy { it.artist }.take(30).ifEmpty { newest() }
    }
    suspend fun popular(page: Int = 0, genre: String? = null) = query(if (genre == null) scope else "$scope AND subject:(${lucene(genre)})", "downloads desc", page)

    private fun lucene(s: String) = s.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" AND ").ifEmpty { "music" }

    override suspend fun search(q: String, kind: Kind, page: Int): Hits {
        if (kind != Kind.TOP && kind != Kind.ALBUMS) return Hits()
        val t = lucene(q)
        return Hits(albums = query("$scope AND (title:($t) OR creator:($t) OR subject:($t))", "downloads desc", page))
    }

    override suspend fun album(id: String): Album? {
        val root = http.json("https://archive.org/metadata/$id", 720)
        val m = root.obj("metadata") ?: return null
        val creator = m.strs("creator").firstOrNull() ?: "Various artists"
        val title = clean(m.strs("title").firstOrNull() ?: id, creator)
        val lic = license(m.strs("licenseurl").firstOrNull())
        val files = root.arr("files").filter { it.str("private") != "true" }
        val cover = files.firstOrNull { it.str("format")?.contains("JPEG", true) == true && it.str("name")?.contains(Regex("cover|front|folder|artwork", RegexOption.IGNORE_CASE)) == true && it.long("size") < 4_000_000 }
        val art = cover?.str("name")?.let { fileUrl(id, it) } ?: "https://archive.org/services/img/$id"
        val tracks = parseFiles(id, files).map {
            it.copy(artist = it.artist.ifEmpty { creator }, artistId = "archive:$creator", album = title, albumId = "archive:$id", artwork = art, license = lic,
                genre = m.strs("subject").firstOrNull()?.split(";", ",")?.firstOrNull()?.trim(), year = m.strs("date").firstOrNull()?.take(4)?.toIntOrNull() ?: 0, webUrl = "https://archive.org/details/$id")
        }
        return Album(
            id = "archive:$id", title = title, artist = creator, source = source, artistId = "archive:$creator", artwork = art, tracks = tracks, trackCount = tracks.size,
            year = m.strs("date").firstOrNull()?.take(4)?.toIntOrNull() ?: 0, releaseDate = m.strs("date").firstOrNull()?.take(10), license = lic,
            description = m.strs("description").joinToString("\n").plainText(), genre = tracks.firstOrNull()?.genre, webUrl = "https://archive.org/details/$id",
            kind = if (tracks.size == 1) CollectionKind.SINGLE else CollectionKind.ALBUM,
        )
    }

    /** One song is stored as several files (original plus derivatives); group them into one track with quality variants. */
    fun parseFiles(id: String, files: List<JsonObject>): List<Track> {
        fun audio(f: JsonObject) = f.str("name")?.substringAfterLast('.')?.lowercase() in setOf("mp3", "flac", "ogg", "wav", "m4a", "opus")
        val groups = LinkedHashMap<String, MutableList<JsonObject>>()
        files.filter(::audio).forEach { f ->
            val root = f.strs("original").firstOrNull { o -> files.any { it.str("name") == o && audio(it) } } ?: f.str("name")!!
            groups.getOrPut(root.substringBeforeLast('.')) { mutableListOf() }.add(f)
        }
        return groups.values.mapNotNull { g ->
            val main = g.firstOrNull { it.str("source") == "original" } ?: g.first()
            val tag = g.firstOrNull { it.str("title") != null } ?: main
            val ms = g.firstNotNullOfOrNull { f -> f.str("length")?.let(::seconds)?.takeIf { it > 0 } } ?: 0L
            val variants = g.map { f ->
                val ext = f.str("name")!!.substringAfterLast('.').lowercase()
                val size = f.long("size")
                val kbps = when { f.str("format")?.startsWith("64") == true -> 64; f.int("bitrate") > 0 -> f.int("bitrate"); ms > 0 && size > 0 -> (size * 8 / ms).toInt(); else -> 160 }
                StreamVariant(fileUrl(id, f.str("name")!!), ext, kbps, size, ext == "flac" || ext == "wav")
            }.filter { it.format != "ogg" || g.size == 1 }
            val name = main.str("name")!!
            Track(
                key = "archive:$id/$name", title = tag.str("title") ?: name.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').replace(Regex("^\\d{1,3}[ .-]+"), ""),
                artist = tag.strs("creator").firstOrNull() ?: tag.str("artist") ?: "", source = source, durationMs = ms, streams = variants,
                trackNo = tag.str("track")?.substringBefore('/')?.trim()?.toIntOrNull() ?: 0, downloadUrl = pick(variants, Quality.HIGH)?.url, sizeBytes = main.long("size"),
            )
        }.let { l -> if (l.all { it.trackNo > 0 }) l.sortedBy { it.trackNo } else l.sortedBy { it.key } }.mapIndexed { i, t -> if (t.trackNo == 0) t.copy(trackNo = i + 1) else t }
    }

    private fun seconds(s: String): Long = if (':' in s) s.split(':').fold(0L) { a, p -> a * 60 + (p.toDoubleOrNull()?.toLong() ?: 0) } * 1000 else ((s.toDoubleOrNull() ?: 0.0) * 1000).toLong()
    private fun fileUrl(id: String, name: String) = "https://archive.org/download/$id/" + name.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    override suspend fun artist(id: String): ArtistPage {
        val albums = query("$scope AND creator:(\"${id.replace("\"", " ")}\")", "date desc", 0, 50)
        val top = albums.maxByOrNull { it.popularity }?.let { album(it.id.substringAfter(':')) }?.tracks?.take(10).orEmpty()
        return ArtistPage(Artist("archive:$id", id, source, artwork = albums.firstOrNull()?.artwork, webUrl = "https://archive.org/search?query=creator%3A%22${URLEncoder.encode(id, "UTF-8")}%22"), top, albums)
    }
}

class DeezerProvider(private val http: Http) : MusicProvider {
    override val source = Source.DEEZER
    override val access = Access.PREVIEW
    override val about = "Mainstream catalogue: artwork, albums and official 30 second previews."
    private val base = "https://api.deezer.com"

    private suspend fun get(path: String, vararg q: Pair<String, Any?>, age: Int = 120): JsonObject {
        val o = http.json(http.url("$base/$path", *q), age)
        o.obj("error")?.let { throw java.io.IOException("Deezer: ${it.str("message")}") }
        return o
    }

    private fun track(o: JsonObject, album: Album? = null): Track? {
        if (o.str("preview") == null) return null
        val al = o.obj("album"); val ar = o.obj("artist")
        return Track(
            key = "deezer:" + (o.str("id") ?: return null), title = o.str("title") ?: return null, artist = ar?.str("name") ?: album?.artist ?: "", source = source, access = Access.PREVIEW,
            artistId = ar?.str("id")?.let { "deezer:$it" }, album = al?.str("title") ?: album?.title, albumId = al?.str("id")?.let { "deezer:$it" } ?: album?.id,
            artwork = al?.str("cover_xl") ?: al?.str("cover_big") ?: album?.artwork, durationMs = o.long("duration") * 1000, isrc = o.str("isrc"), trackNo = o.int("track_position"),
            explicit = o.bool("explicit_lyrics"), webUrl = o.str("link"), popularity = o.long("rank"), bpm = o.int("bpm"), year = album?.year ?: 0, genre = album?.genre,
        )
    }

    private fun artist(o: JsonObject): Artist? {
        return Artist("deezer:" + (o.str("id") ?: return null), o.str("name") ?: return null, source, o.str("picture_xl") ?: o.str("picture_big"), fans = o.long("nb_fan"), webUrl = o.str("link"))
    }

    private fun album(o: JsonObject, by: Artist? = null): Album? {
        return Album(
            id = "deezer:" + (o.str("id") ?: return null), title = o.str("title") ?: return null, artist = o.obj("artist")?.str("name") ?: by?.name ?: "", source = source,
            artistId = o.obj("artist")?.str("id")?.let { "deezer:$it" } ?: by?.id, artwork = o.str("cover_xl") ?: o.str("cover_big"), trackCount = o.int("nb_tracks"), releaseDate = o.str("release_date"),
            year = o.str("release_date")?.take(4)?.toIntOrNull() ?: 0, kind = if (o.str("record_type") == "single") CollectionKind.SINGLE else CollectionKind.ALBUM, webUrl = o.str("link"), popularity = o.long("fans"),
        )
    }

    private fun playlist(o: JsonObject): Album? {
        return Album(
            id = "deezer:pl-" + (o.str("id") ?: return null), title = o.str("title") ?: return null, artist = o.obj("user")?.str("name") ?: o.obj("creator")?.str("name") ?: "Deezer", source = source,
            artwork = o.str("picture_xl") ?: o.str("picture_big"), trackCount = o.int("nb_tracks"), kind = CollectionKind.PLAYLIST, webUrl = o.str("link"), description = o.str("description"),
        )
    }

    override suspend fun search(q: String, kind: Kind, page: Int): Hits = coroutineScope {
        suspend fun page(path: String, n: Int = PAGE) = get(path, "q" to q, "limit" to n, "index" to page * n, age = 60).arr("data")
        when (kind) {
            Kind.TOP -> {
                val t = async { page("search").mapNotNull { track(it) } }
                val a = async { page("search/artist", 6).mapNotNull { artist(it) } }
                val al = async { page("search/album", 12).mapNotNull { album(it) } }
                val p = async { page("search/playlist", 8).mapNotNull { playlist(it) } }
                Hits(t.await(), a.await(), al.await(), p.await())
            }
            Kind.SONGS -> Hits(tracks = page("search").mapNotNull { track(it) })
            Kind.ARTISTS -> Hits(artists = page("search/artist").mapNotNull { artist(it) })
            Kind.ALBUMS -> Hits(albums = page("search/album").mapNotNull { album(it) })
            Kind.PLAYLISTS -> Hits(playlists = page("search/playlist").mapNotNull { playlist(it) })
            else -> Hits()
        }
    }

    suspend fun suggest(q: String): List<String> {
        val o = get("search/autocomplete", "q" to q, age = 240)
        val names = o.obj("artists")?.arr("data").orEmpty().take(4).mapNotNull { it.str("name") }
        val songs = o.obj("tracks")?.arr("data").orEmpty().take(6).mapNotNull { t -> t.str("title_short")?.let { "$it ${t.obj("artist")?.str("name").orEmpty()}".trim() } }
        return names + songs
    }

    suspend fun chartArtists() = get("chart/0/artists", "limit" to 30, age = 720).arr("data").mapNotNull { artist(it) }
    suspend fun genreArtists(id: Int) = get("genre/$id/artists", age = 10080).arr("data").mapNotNull { artist(it) }
    suspend fun genreIds() = get("genre", age = 10080).arr("data").map { it.int("id") }.filter { it > 0 }

    override suspend fun album(id: String): Album? {
        if (id.startsWith("pl-")) {
            val o = get("playlist/${id.drop(3)}")
            val a = playlist(o) ?: return null
            return a.copy(tracks = o.obj("tracks")?.arr("data").orEmpty().mapNotNull { track(it) })
        }
        val o = get("album/$id", age = 1440)
        val a = album(o)?.copy(genre = o.obj("genres")?.arr("data")?.firstOrNull()?.str("name")) ?: return null
        return a.copy(tracks = get("album/$id/tracks", "limit" to 200, age = 1440).arr("data").mapNotNull { track(it, a) })
    }

    override suspend fun artist(id: String): ArtistPage? = coroutineScope {
        val a = artist(get("artist/$id", age = 1440)) ?: return@coroutineScope null
        val top = async { runCatching { get("artist/$id/top", "limit" to 30).arr("data").mapNotNull { track(it) } }.getOrDefault(emptyList()) }
        val rel = async { runCatching { get("artist/$id/related", "limit" to 20).arr("data").mapNotNull { artist(it) } }.getOrDefault(emptyList()) }
        val al = runCatching { get("artist/$id/albums", "limit" to 100).arr("data").mapNotNull { album(it, a) } }.getOrDefault(emptyList()).sortedByDescending { it.releaseDate }
        ArtistPage(a, top.await(), al.filter { it.kind == CollectionKind.ALBUM }, al.filter { it.kind == CollectionKind.SINGLE }, emptyList(), rel.await())
    }

    /** Preview links are signed and expire, so fetch a new one each time. */
    override suspend fun streamUrl(t: Track, quality: Quality): String? = get("track/${t.id}", age = 5).str("preview")
}

class ITunesProvider(private val http: Http, private val country: () -> String) : MusicProvider {
    override val source = Source.ITUNES
    override val access = Access.PREVIEW
    override val about = "Local charts, music videos and official previews from Apple's public feeds."

    private fun art(u: String?) = u?.replace(Regex("/\\d+x\\d+bb"), "/600x600bb")

    private fun song(o: JsonObject): Track? {
        val video = o.str("kind") == "music-video"
        val preview = o.str("previewUrl") ?: return null
        return Track(
            key = (if (video) "itunes:v" else "itunes:") + (o.str("trackId") ?: return null), title = o.str("trackName") ?: return null, artist = o.str("artistName").orEmpty(), source = source,
            access = Access.PREVIEW, artistId = o.str("artistId")?.let { "itunes:$it" }, album = o.str("collectionName"), albumId = o.str("collectionId")?.let { "itunes:$it" },
            artwork = art(o.str("artworkUrl100")), durationMs = o.long("trackTimeMillis"), genre = o.str("primaryGenreName"), year = o.str("releaseDate")?.take(4)?.toIntOrNull() ?: 0,
            trackNo = o.int("trackNumber"), explicit = o.str("trackExplicitness") == "explicit", webUrl = o.str("trackViewUrl"), streams = if (video) emptyList() else listOf(StreamVariant(preview, "m4a", 256)), videoUrl = if (video) preview else null,
        )
    }

    private fun album(o: JsonObject): Album? {
        return Album(
            id = "itunes:" + (o.str("collectionId") ?: return null), title = o.str("collectionName") ?: return null, artist = o.str("artistName").orEmpty(), source = source,
            artistId = o.str("artistId")?.let { "itunes:$it" }, artwork = art(o.str("artworkUrl100")), trackCount = o.int("trackCount"), releaseDate = o.str("releaseDate")?.take(10),
            year = o.str("releaseDate")?.take(4)?.toIntOrNull() ?: 0, genre = o.str("primaryGenreName"), webUrl = o.str("collectionViewUrl"), kind = if (o.int("trackCount") in 1..2) CollectionKind.SINGLE else CollectionKind.ALBUM,
        )
    }

    private suspend fun lookup(id: String, vararg q: Pair<String, Any?>) = http.json(http.url("https://itunes.apple.com/lookup", "id" to id, "country" to country(), *q), 1440).arr("results")

    private suspend fun rss(kind: String, n: Int) = http.json("https://rss.marketingtools.apple.com/api/v2/${country()}/music/most-played/$n/$kind.json", 240).obj("feed")?.arr("results").orEmpty()

    suspend fun chartSongs(n: Int = 25): List<Track> {
        val ids = rss("songs", n).mapNotNull { it.str("id") }
        val byId = lookup(ids.joinToString(",")).mapNotNull(::song).associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    suspend fun chartAlbums(n: Int = 50): List<Album> = rss("albums", n).mapNotNull { o ->
        Album(id = "itunes:" + (o.str("id") ?: return@mapNotNull null), title = o.str("name") ?: return@mapNotNull null, artist = o.str("artistName").orEmpty(), source = source, artistId = o.str("artistId")?.let { "itunes:$it" },
            artwork = art(o.str("artworkUrl100")), releaseDate = o.str("releaseDate"), year = o.str("releaseDate")?.take(4)?.toIntOrNull() ?: 0, webUrl = o.str("url"))
    }

    override suspend fun search(q: String, kind: Kind, page: Int): Hits {
        if (kind != Kind.VIDEOS && !(kind == Kind.TOP && page == 0)) return Hits()
        val n = if (kind == Kind.TOP) 8 else PAGE
        return Hits(videos = http.json(http.url("https://itunes.apple.com/search", "term" to q, "entity" to "musicVideo", "limit" to n, "offset" to page * n, "country" to country()), 240).arr("results").mapNotNull(::song))
    }

    override suspend fun album(id: String): Album? {
        val r = lookup(id, "entity" to "song", "limit" to 200)
        val a = r.firstOrNull { it.str("wrapperType") == "collection" }?.let(::album) ?: return null
        return a.copy(tracks = r.filter { it.str("wrapperType") == "track" }.mapNotNull(::song).filter { it.videoUrl == null })
    }

    override suspend fun artist(id: String): ArtistPage? {
        val songs = lookup(id, "entity" to "song", "limit" to 30)
        val head = songs.firstOrNull { it.str("wrapperType") == "artist" } ?: return null
        val albums = lookup(id, "entity" to "album", "limit" to 60).filter { it.str("wrapperType") == "collection" }.mapNotNull(::album).sortedByDescending { it.releaseDate }
        return ArtistPage(
            Artist("itunes:$id", head.str("artistName").orEmpty(), source, albums.firstOrNull()?.artwork, webUrl = head.str("artistLinkUrl")),
            songs.filter { it.str("wrapperType") == "track" }.mapNotNull(::song).filter { it.videoUrl == null }, albums.filter { it.kind == CollectionKind.ALBUM }, albums.filter { it.kind == CollectionKind.SINGLE },
        )
    }
}

class PodcastProvider(private val http: Http, private val country: () -> String) : MusicProvider {
    override val source = Source.PODCAST
    override val access = Access.FULL
    override val about = "Shows found through Apple's directory, played and downloaded from each publisher's own feed."

    override suspend fun search(q: String, kind: Kind, page: Int): Hits {
        if (kind != Kind.PODCASTS && !(kind == Kind.TOP && page == 0)) return Hits()
        val n = if (kind == Kind.TOP) 8 else PAGE
        return Hits(podcasts = http.json(http.url("https://itunes.apple.com/search", "term" to q, "entity" to "podcast", "limit" to n, "offset" to page * n, "country" to country()), 240).arr("results").mapNotNull { o ->
            val feed = o.str("feedUrl") ?: return@mapNotNull null
            Album("podcast:" + URLEncoder.encode(feed, "UTF-8"), o.str("collectionName") ?: return@mapNotNull null, o.str("artistName").orEmpty(), source, artwork = o.str("artworkUrl600"), trackCount = o.int("trackCount"),
                kind = CollectionKind.PODCAST, genre = o.str("primaryGenreName"), webUrl = o.str("collectionViewUrl"))
        })
    }

    override suspend fun album(id: String): Album? = parse(id, http.text(URLDecoder.decode(id, "UTF-8"), 60))

    fun parse(id: String, xml: String): Album {
        val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(StringReader(xml)) }
        var title = ""; var author = ""; var art: String? = null; var about: String? = null; var link: String? = null
        val eps = ArrayList<Track>()
        var item: MutableMap<String, String>? = null
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                val name = p.name; val cur = item
                when {
                    name == "item" -> item = HashMap()
                    name == "enclosure" && cur != null -> { cur["url"] = p.getAttributeValue(null, "url").orEmpty(); cur["type"] = p.getAttributeValue(null, "type").orEmpty(); cur["size"] = p.getAttributeValue(null, "length").orEmpty() }
                    name == "itunes:image" -> p.getAttributeValue(null, "href")?.let { if (cur != null) cur["img"] = it else art = it }
                    name in setOf("title", "itunes:author", "description", "itunes:duration", "pubDate", "guid", "link", "itunes:explicit") && p.depth == (if (cur != null) 4 else 3) -> {
                        val text = runCatching { p.nextText() }.getOrDefault("").trim()
                        if (cur != null) cur[name] = text else when (name) { "title" -> title = text; "itunes:author" -> author = text; "description" -> about = text; "link" -> link = text }
                    }
                }
            } else if (p.eventType == XmlPullParser.END_TAG && p.name == "item") {
                val e = item ?: continue; item = null
                val url = e["url"]?.takeIf { it.startsWith("http") } ?: continue
                if (e["type"]?.startsWith("video") == true) continue
                val secs = e["itunes:duration"].orEmpty().split(':').fold(0L) { a, s -> a * 60 + (s.toDoubleOrNull()?.toLong() ?: 0) }
                eps += Track(
                    key = "podcast:" + Integer.toHexString(id.hashCode()) + "-" + Integer.toHexString((e["guid"] ?: url).hashCode()), title = e["title"].orEmpty().ifEmpty { "Episode" }, artist = title, source = source,
                    album = title, albumId = "podcast:$id", artwork = e["img"] ?: art, durationMs = secs * 1000, genre = "Podcast", streams = listOf(StreamVariant(url, "mp3", 128, e["size"]?.toLongOrNull() ?: 0)), downloadUrl = url,
                    year = Regex("\\b(19|20)\\d\\d\\b").find(e["pubDate"].orEmpty())?.value?.toIntOrNull() ?: 0, explicit = e["itunes:explicit"] in setOf("true", "yes"), webUrl = e["link"], description = e["description"]?.plainText(),
                )
            }
        }
        return Album("podcast:$id", title.ifEmpty { "Podcast" }, author, source, artwork = art, trackCount = eps.size, kind = CollectionKind.PODCAST, description = about?.plainText(), webUrl = link, tracks = eps.take(400).map { it.copy(artwork = it.artwork ?: art) })
    }
}

data class NowOnAir(val station: String, val text: String, val listeners: Int)

class RadioProvider(private val http: Http) : MusicProvider {
    override val source = Source.RADIO
    override val access = Access.LIVE
    override val about = "Listener supported, commercial free live radio from SomaFM."
    val onAir = MutableStateFlow<Map<String, NowOnAir>>(emptyMap())

    suspend fun stations(age: Int = 30): List<Track> = http.json("https://somafm.com/channels.json", age).arr("channels").mapNotNull { c ->
        val id = c.str("id") ?: return@mapNotNull null
        val title = c.str("title") ?: return@mapNotNull null
        c.str("lastPlaying")?.let { on -> onAir.value = onAir.value + ("radio:$id" to NowOnAir(title, on, c.int("listeners"))) }
        Track(
            key = "radio:$id", title = title, artist = "SomaFM", source = source, access = Access.LIVE, artwork = c.str("xlimage") ?: c.str("largeimage"), genre = c.str("genre")?.replace("|", ", "),
            description = c.str("description"), popularity = c.long("listeners"), webUrl = "https://somafm.com/$id/",
            streams = c.arr("playlists").mapNotNull { p ->
                val kbps = when (p.str("format")) { "mp3" -> if (p.str("quality") == "highest") 128 else 56; "aac" -> 130; else -> if (p.str("quality") == "high") 64 else 32 }
                p.str("url")?.let { StreamVariant(it, p.str("format") ?: "mp3", kbps) }
            },
        )
    }.sortedByDescending { it.popularity }

    override suspend fun search(q: String, kind: Kind, page: Int): Hits =
        if (page > 0 || (kind != Kind.TOP && kind != Kind.SONGS)) Hits() else Hits(tracks = stations().filter { Fuzzy.score(q, "${it.title} ${it.genre}") > 0.6 }.take(4))

    /** Station links are .pls playlists; resolve one server from the list. */
    override suspend fun streamUrl(t: Track, quality: Quality): String? {
        val pls = pick(t.streams, quality)?.url ?: return null
        return http.text(pls, 60).lineSequence().firstOrNull { it.startsWith("File") }?.substringAfter('=')?.trim()
    }
}

fun String.plainText(): String = replace(Regex("<(br|/p|/div|/li)[^>]*>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace(Regex("\n{3,}"), "\n\n").trim()
