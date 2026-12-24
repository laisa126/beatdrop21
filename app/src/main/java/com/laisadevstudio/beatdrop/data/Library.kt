package com.laisadevstudio.beatdrop.data

import androidx.room.withTransaction
import com.laisadevstudio.beatdrop.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar

/** Everything the listener owns: favourites, playlists, history, follows and statistics. */
class Library(private val db: Db, private val settings: Settings, private val scope: CoroutineScope) {
    val dao = db.dao()
    val rows: StateFlow<List<TrackRow>> = dao.library().distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())
    val likedKeys: StateFlow<Set<String>> = dao.likedKeys().map { it.toSet() }.stateIn(scope, SharingStarted.Eagerly, emptySet())
    val playlists: StateFlow<List<PlaylistInfo>> = dao.playlists().stateIn(scope, SharingStarted.Eagerly, emptyList())
    val lyricKeys: StateFlow<Set<String>> = dao.lyricKeys().map { it.toSet() }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Stores track metadata without disturbing likes, counts or edits already recorded for it. */
    suspend fun remember(tracks: List<Track>) = db.withTransaction {
        tracks.distinctBy { it.key }.chunked(400).forEach { part ->
            val old = dao.tracks(part.map { it.key }).associateBy { it.key }
            dao.upsert(part.map { t ->
                val o = old[t.key]
                if (o == null) t.row() else if (o.edited) o else t.row().copy(
                    inLibrary = o.inLibrary, addedAt = o.addedAt, liked = o.liked, likedAt = o.likedAt, playCount = o.playCount, skipCount = o.skipCount,
                    lastPlayedAt = o.lastPlayedAt, listenedMs = o.listenedMs, positionMs = o.positionMs)
            })
        }
    }

    fun toggleLike(t: Track) = scope.launch { remember(listOf(t)); dao.setLiked(t.key, t.key !in likedKeys.value, System.currentTimeMillis()) }
    suspend fun setLiked(t: Track, liked: Boolean) { remember(listOf(t)); dao.setLiked(t.key, liked, System.currentTimeMillis()) }
    suspend fun addToLibrary(tracks: List<Track>) { remember(tracks); val now = System.currentTimeMillis(); db.withTransaction { tracks.forEach { dao.setInLibrary(it.key, true, now) } } }
    suspend fun removeFromLibrary(key: String) { dao.setLiked(key, false, 0); dao.setInLibrary(key, false, 0) }

    /** Library-only edits; the audio file itself is never rewritten. */
    suspend fun edit(key: String, f: (Track) -> Track) {
        val o = dao.track(key) ?: return
        val t = f(o.track)
        dao.upsert(listOf(o.copy(title = t.title, artist = t.artist, album = t.album, genre = t.genre, year = t.year, json = AppJson.encodeToString(Track.serializer(), t), edited = true)))
    }

    // Playlists -------------------------------------------------------------------------------

    suspend fun createPlaylist(name: String, tracks: List<Track> = emptyList(), description: String = "", artwork: String? = null, smart: SmartRule? = null): Long {
        val id = dao.save(PlaylistRow(name = name.trim().ifEmpty { "New playlist" }, description = description, artwork = artwork, smart = smart?.let { AppJson.encodeToString(SmartRule.serializer(), it) }))
        if (tracks.isNotEmpty()) addTo(id, tracks)
        return id
    }

    /** Returns how many tracks were new to the playlist. */
    suspend fun addTo(id: Long, tracks: List<Track>, allowDuplicates: Boolean = false): Int {
        remember(tracks)
        return db.withTransaction {
            val have = dao.items(id)
            val keys = have.map { it.trackKey }.toSet()
            val add = if (allowDuplicates) tracks else tracks.filter { it.key !in keys }.distinctBy { it.key }
            val from = (have.maxOfOrNull { it.position } ?: -1) + 1
            dao.saveItems(add.mapIndexed { i, t -> ItemRow(playlistId = id, trackKey = t.key, position = from + i) })
            touch(id)
            add.size
        }
    }

    private suspend fun touch(id: Long) { dao.playlistNow(id)?.let { dao.save(it.copy(updatedAt = System.currentTimeMillis())) } }

    suspend fun reorder(id: Long, itemIds: List<Long>) = db.withTransaction {
        val byId = dao.items(id).associateBy { it.id }
        dao.saveItems(itemIds.mapIndexedNotNull { i, itemId -> byId[itemId]?.copy(position = i) })
        touch(id)
    }

    suspend fun removeItem(playlistId: Long, itemId: Long) { dao.deleteItem(itemId); touch(playlistId) }
    suspend fun restoreItem(playlistId: Long, key: String, position: Int) = db.withTransaction {
        val items = dao.items(playlistId)
        dao.saveItems(items.filter { it.position >= position }.map { it.copy(position = it.position + 1) } + ItemRow(playlistId = playlistId, trackKey = key, position = position))
    }
    suspend fun updatePlaylist(id: Long, f: (PlaylistRow) -> PlaylistRow) { dao.playlistNow(id)?.let { dao.save(f(it).copy(updatedAt = System.currentTimeMillis())) } }
    suspend fun deletePlaylist(id: Long) = db.withTransaction { dao.clearPlaylist(id); dao.deletePlaylist(id) }
    suspend fun duplicate(id: Long): Long {
        val p = dao.playlistNow(id) ?: return 0
        return db.withTransaction {
            val copy = dao.save(p.copy(id = 0, name = p.name + " copy", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
            dao.saveItems(dao.items(id).map { it.copy(id = 0, playlistId = copy) }); copy
        }
    }
    suspend fun markPlaylistPlayed(id: Long) { dao.playlistNow(id)?.let { dao.save(it.copy(lastPlayedAt = System.currentTimeMillis())) } }

    fun rule(p: PlaylistRow): SmartRule? = p.smart?.let { runCatching { AppJson.decodeFromString(SmartRule.serializer(), it) }.getOrNull() }

    fun smartTracks(rule: SmartRule, offline: Flow<Set<String>>): Flow<List<TrackRow>> = combine(rows, dao.recent(500), offline) { lib, recent, off -> applyRule(rule, (lib + recent).distinctBy { it.key }, off) }.flowOn(Dispatchers.Default)

    fun applyRule(r: SmartRule, all: List<TrackRow>, offline: Set<String>): List<TrackRow> {
        val v = r.value.trim()
        return when (r.kind) {
            SmartRule.Kind.FAVORITES -> all.filter { it.liked }.sortedByDescending { it.likedAt }
            SmartRule.Kind.MOST_PLAYED -> all.filter { it.playCount > 0 }.sortedByDescending { it.playCount }
            SmartRule.Kind.RECENTLY_PLAYED -> all.filter { it.lastPlayedAt > 0 }.sortedByDescending { it.lastPlayedAt }
            SmartRule.Kind.RECENTLY_ADDED -> all.filter { it.inLibrary }.sortedByDescending { it.addedAt }
            SmartRule.Kind.NEVER_PLAYED -> all.filter { it.inLibrary && it.playCount == 0 }.sortedByDescending { it.addedAt }
            SmartRule.Kind.DOWNLOADED -> all.filter { it.key in offline || it.track.isLocal }.sortedByDescending { it.addedAt }
            SmartRule.Kind.GENRE -> all.filter { v.isNotEmpty() && it.genre?.contains(v, true) == true }.sortedByDescending { it.playCount }
            SmartRule.Kind.ARTIST -> all.filter { v.isNotEmpty() && it.artist.fold().contains(v.fold()) }.sortedByDescending { it.playCount }
            SmartRule.Kind.BPM_ABOVE -> (v.toIntOrNull() ?: 0).let { b -> all.filter { b > 0 && it.track.bpm >= b }.sortedByDescending { it.track.bpm } }
            SmartRule.Kind.SHORT -> all.filter { it.durationMs in 1..179_999 }.sortedByDescending { it.playCount }
            SmartRule.Kind.LOSSLESS -> all.filter { t -> t.track.streams.any { it.lossless } }.sortedByDescending { it.addedAt }
        }.take(r.limit)
    }

    // Saved ------------------------------------------------------------------------------------

    suspend fun toggleFollow(a: Artist, saved: Boolean) = if (saved) dao.unsave(a.id) else dao.save(SavedRow(a.id, "artist", a.name, a.source.label, a.artwork, AppJson.encodeToString(Artist.serializer(), a), System.currentTimeMillis()))
    suspend fun toggleSave(a: Album, saved: Boolean) = if (saved) dao.unsave(a.id) else dao.save(SavedRow(a.id, "album", a.title, a.artist, a.artwork, AppJson.encodeToString(Album.serializer(), a.copy(tracks = emptyList())), System.currentTimeMillis()))

    // Listening ----------------------------------------------------------------------------------

    /** Returns the history entry, or 0 when the listener switched history off. */
    suspend fun recordPlay(t: Track, listenedMs: Long): Long {
        if (!settings.now.saveHistory) return 0
        remember(listOf(t))
        val now = System.currentTimeMillis()
        dao.countPlay(t.key, now); dao.addListened(t.key, listenedMs)
        return dao.addPlay(PlayRow(trackKey = t.key, at = now, listenedMs = listenedMs))
    }

    suspend fun addListened(key: String, playId: Long, ms: Long) { if (playId > 0) { dao.extendPlay(playId, ms); dao.addListened(key, ms) } }

    suspend fun clearHistory() { dao.clearPlays(); dao.resetStats() }

    data class Stats(val minutes: Long, val plays: Int, val streak: Int, val byDay: List<Pair<String, Long>>, val byHour: List<Int>, val artists: List<Count>, val genres: List<Count>, val tracks: List<Pair<Track, Long>>)

    suspend fun stats(days: Int): Stats {
        val now = System.currentTimeMillis(); val day = 86_400_000L
        val midnight = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val since = if (days == 0) 0 else midnight - (days - 1) * day
        val plays = dao.playsSince(since)
        val names = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val byDay = (6 downTo 0).map { d ->
            val s = midnight - d * day
            names[Calendar.getInstance().apply { timeInMillis = s + day / 2 }.get(Calendar.DAY_OF_WEEK) - 1] to plays.filter { it.at in s until s + day }.sumOf { it.listenedMs } / 60000
        }
        val hours = IntArray(24); plays.forEach { hours[Calendar.getInstance().apply { timeInMillis = it.at }.get(Calendar.HOUR_OF_DAY)]++ }
        val activeDays = dao.playsSince(now - 400 * day).map { (it.at - midnight).floorDiv(day) }.toSet()
        var streak = 0; var d = if (0L in activeDays) 0L else -1L
        while (d in activeDays) { streak++; d-- }
        val top = dao.topTracks(since, 10); val rows = dao.tracks(top.map { it.name }).associateBy { it.key }
        return Stats(plays.sumOf { it.listenedMs } / 60000, plays.size, streak, byDay, hours.toList(), dao.topArtists(since, 8), dao.topGenres(since, 6), top.mapNotNull { c -> rows[c.name]?.let { it.track to c.n } })
    }
}

fun List<TrackRow>.sortedWith(s: SortSpec): List<TrackRow> {
    val cmp: Comparator<TrackRow> = when (s.key) {
        SortKey.TITLE -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        SortKey.ARTIST -> compareBy<TrackRow, String>(String.CASE_INSENSITIVE_ORDER) { it.artist }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        SortKey.ALBUM -> compareBy<TrackRow, String>(String.CASE_INSENSITIVE_ORDER) { it.album ?: "\uFFFF" }.thenBy { it.track.trackNo }
        SortKey.ADDED -> compareBy { it.addedAt }
        SortKey.PLAYED -> compareBy { it.lastPlayedAt }
        SortKey.PLAYS -> compareBy { it.playCount }
        SortKey.DURATION -> compareBy { it.durationMs }
        SortKey.YEAR -> compareBy { it.year }
        SortKey.SIZE -> compareBy { it.sizeBytes }
    }
    return sortedWith(if (s.asc) cmp else cmp.reversed())
}
