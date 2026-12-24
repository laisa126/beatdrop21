package com.laisadevstudio.beatdrop.data

import android.content.Context
import android.net.Uri
import com.laisadevstudio.beatdrop.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable data class PlaylistFile(val app: String = "BeatDrop", val version: Int = 1, val name: String, val description: String = "", val smart: String? = null, val tracks: List<Track> = emptyList())
@Serializable data class TrackState(val track: Track, val inLibrary: Boolean, val addedAt: Long, val liked: Boolean, val likedAt: Long, val playCount: Int, val lastPlayedAt: Long, val listenedMs: Long, val edited: Boolean)
@Serializable data class PlayState(val key: String, val at: Long, val ms: Long)
@Serializable data class SavedState(val id: String, val type: String, val name: String, val subtitle: String, val artwork: String?, val json: String, val at: Long)
@Serializable data class BackupFile(val app: String = "BeatDrop", val version: Int = 1, val at: Long, val prefs: Prefs, val tracks: List<TrackState>, val plays: List<PlayState>, val playlists: List<PlaylistFile>, val saved: List<SavedState>)

/** Backups are ordinary JSON files the listener stores wherever they like. No account involved. */
class Backup(private val context: Context, private val library: Library, private val settings: Settings) {
    private val dao = library.dao
    private suspend fun write(uri: Uri, text: String) = withContext(Dispatchers.IO) { (context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Couldn't open that file")).use { it.write(text.toByteArray()) } }
    suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) { (context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Couldn't open that file")).use { it.readBytes().decodeToString() } }

    suspend fun build(): BackupFile {
        val plays = dao.allPlays(); val lists = dao.playlistsNow()
        val keys = (dao.libraryNow().map { it.key } + plays.map { it.trackKey } + dao.keysInPlaylists()).distinct()
        val rows = keys.chunked(400).flatMap { dao.tracks(it) }
        val byKey = rows.associateBy { it.key }
        return BackupFile(at = System.currentTimeMillis(), prefs = settings.now.copy(backdropImage = null), tracks = rows.map { TrackState(it.track, it.inLibrary, it.addedAt, it.liked, it.likedAt, it.playCount, it.lastPlayedAt, it.listenedMs, it.edited) }, plays = plays.map { PlayState(it.trackKey, it.at, it.listenedMs) },
            playlists = lists.map { p -> PlaylistFile(name = p.name, description = p.description, smart = p.smart, tracks = dao.items(p.id).mapNotNull { byKey[it.trackKey]?.track }) }, saved = dao.savedNow().map { SavedState(it.id, it.type, it.name, it.subtitle, it.artwork, it.json, it.at) })
    }

    suspend fun export(uri: Uri): Int { val b = build(); write(uri, AppJson.encodeToString(BackupFile.serializer(), b)); return b.tracks.size }

    /** Merges into the current library, so restoring twice never duplicates anything. */
    suspend fun restore(text: String): String {
        val b = runCatching { AppJson.decodeFromString(BackupFile.serializer(), text) }.getOrNull()?.takeIf { it.app == "BeatDrop" } ?: throw java.io.IOException("This is not a BeatDrop backup file")
        settings.update { b.prefs.copy(onboarded = true, backdropImage = it.backdropImage) }
        library.remember(b.tracks.map { it.track })
        b.tracks.chunked(400).forEach { part ->
            val now = dao.tracks(part.map { it.track.key }).associateBy { it.key }
            dao.upsert(part.mapNotNull { s -> now[s.track.key]?.let { it.copy(inLibrary = it.inLibrary || s.inLibrary, addedAt = if (it.addedAt == 0L) s.addedAt else it.addedAt, liked = it.liked || s.liked, likedAt = maxOf(it.likedAt, s.likedAt), playCount = maxOf(it.playCount, s.playCount), lastPlayedAt = maxOf(it.lastPlayedAt, s.lastPlayedAt), listenedMs = maxOf(it.listenedMs, s.listenedMs), edited = it.edited || s.edited) } })
        }
        val have = dao.allPlays().map { it.trackKey to it.at }.toSet()
        b.plays.filter { (it.key to it.at) !in have }.forEach { dao.addPlay(PlayRow(trackKey = it.key, at = it.at, listenedMs = it.ms)) }
        val names = dao.playlistsNow().map { it.name }.toSet()
        val added = b.playlists.filter { it.name !in names }.onEach { importPlaylist(it) }.size
        b.saved.forEach { dao.save(SavedRow(it.id, it.type, it.name, it.subtitle, it.artwork, it.json, it.at)) }
        return "Restored ${plural(b.tracks.size, "song")}, ${plural(added, "playlist")} and your settings"
    }

    private suspend fun importPlaylist(p: PlaylistFile): Long = library.createPlaylist(p.name, p.tracks, p.description, smart = p.smart?.let { AppJson.decodeFromString(SmartRule.serializer(), it) })

    suspend fun exportPlaylist(id: Long, uri: Uri, m3u: Boolean) {
        val p = dao.playlistNow(id) ?: return; val keys = dao.items(id).map { it.trackKey }; val rows = keys.distinct().chunked(400).flatMap { dao.tracks(it) }.associateBy { it.key }
        val t = keys.mapNotNull { rows[it]?.track }
        write(uri, if (!m3u) AppJson.encodeToString(PlaylistFile.serializer(), PlaylistFile(name = p.name, description = p.description, smart = p.smart, tracks = t)) else toM3u(p.name, t))
    }

    fun toM3u(name: String, t: List<Track>) = buildString {
        append("#EXTM3U\n#PLAYLIST:$name\n")
        t.forEach { append("#EXTINF:${it.durationMs / 1000},${it.artist} - ${it.title}\n${it.localUri ?: it.webUrl ?: it.streams.firstOrNull()?.url ?: it.key}\n") }
    }

    /** Accepts BeatDrop JSON and M3U/M3U8. M3U entries are matched against songs on the device. */
    suspend fun importPlaylist(text: String, fallbackName: String): Pair<Long, String> {
        runCatching { AppJson.decodeFromString(PlaylistFile.serializer(), text) }.getOrNull()?.takeIf { it.app == "BeatDrop" }?.let { return importPlaylist(it) to "Imported ${plural(it.tracks.size, "song")}" }
        if (!text.contains("#EXTM3U") && !text.contains("#EXTINF")) throw java.io.IOException("Choose a BeatDrop playlist (.json) or an .m3u file")
        val rows = library.rows.value; var name = fallbackName; val found = ArrayList<Track>(); var missing = 0; var info: String? = null
        for (l in text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) when {
            l.startsWith("#PLAYLIST:") -> name = l.substringAfter(':').trim().ifEmpty { name }
            l.startsWith("#EXTINF") -> info = l.substringAfter(',', "")
            l.startsWith("#") -> Unit
            else -> {
                val file = Uri.decode(l).substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
                val hit = rows.firstOrNull { it.track.localUri == l || it.track.webUrl == l } ?: rows.map { it to maxOf(info?.let { q -> Fuzzy.score(q, "${it.artist} ${it.title}") } ?: 0.0, Fuzzy.score(file, "${it.artist} ${it.title}"), Fuzzy.score(file, it.title)) }.maxByOrNull { it.second }?.takeIf { it.second > 0.8 }?.first
                if (hit != null) found += hit.track else missing++
                info = null
            }
        }
        if (found.isEmpty()) throw java.io.IOException("None of the ${plural(missing, "song")} in that file are in your library")
        return library.createPlaylist(name, found) to "Imported ${plural(found.size, "song")}" + if (missing > 0) ", $missing not found on this device" else ""
    }
}
