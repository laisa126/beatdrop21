package com.laisadevstudio.beatdrop.data

import android.content.Context
import androidx.room.*
import com.laisadevstudio.beatdrop.core.AppJson
import com.laisadevstudio.beatdrop.core.Track
import kotlinx.coroutines.flow.Flow

/** A track the app remembers, plus everything the listener did with it. */
@Entity(tableName = "tracks", indices = [Index("inLibrary"), Index("liked"), Index("lastPlayedAt"), Index("playCount")])
data class TrackRow(
    @PrimaryKey val key: String,
    val title: String,
    val artist: String,
    val album: String?,
    val genre: String?,
    val folder: String?,
    val source: String,
    val durationMs: Long,
    val year: Int,
    val sizeBytes: Long,
    val json: String,
    val inLibrary: Boolean = false,
    val addedAt: Long = 0,
    val liked: Boolean = false,
    val likedAt: Long = 0,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    val lastPlayedAt: Long = 0,
    val listenedMs: Long = 0,
    val positionMs: Long = 0,
    val edited: Boolean = false,
) {
    @delegate:Ignore
    val track: Track by lazy(LazyThreadSafetyMode.PUBLICATION) { AppJson.decodeFromString(Track.serializer(), json) }
}

fun Track.row() = TrackRow(key, title, artist, album, genre, folder, source.name, durationMs, year, sizeBytes, AppJson.encodeToString(Track.serializer(), this))

@Entity(tableName = "plays", indices = [Index("at"), Index("trackKey")])
data class PlayRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val trackKey: String, val at: Long, val listenedMs: Long)

@Entity(tableName = "playlists")
data class PlaylistRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val artwork: String? = null,
    val smart: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long = 0,
)

@Entity(tableName = "playlist_items", indices = [Index("playlistId"), Index("trackKey")])
data class ItemRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val playlistId: Long, val trackKey: String, val position: Int, val addedAt: Long = System.currentTimeMillis())

enum class DlState { QUEUED, RUNNING, PAUSED, DONE, FAILED }

@Entity(tableName = "downloads")
data class DownloadRow(
    @PrimaryKey val trackKey: String,
    val state: DlState,
    val bytes: Long = 0,
    val total: Long = 0,
    val path: String? = null,
    val format: String? = null,
    val error: String? = null,
    val groupId: String? = null,
    val groupTitle: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0,
) { val progress get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f }

@Entity(tableName = "saved") // followed artists and saved albums
data class SavedRow(@PrimaryKey val id: String, val type: String, val name: String, val subtitle: String, val artwork: String?, val json: String, val at: Long)

@Entity(tableName = "searches")
data class SearchRow(@PrimaryKey val query: String, val at: Long)

@Entity(tableName = "lyrics")
data class LyricsRow(@PrimaryKey val trackKey: String, val json: String, val plain: String, val at: Long)

data class PlaylistInfo(
    @Embedded val row: PlaylistRow,
    val count: Int,
    val durationMs: Long,
)

data class PlaylistEntry(val itemId: Long, val position: Int, val itemAddedAt: Long, @Embedded val row: TrackRow)
data class PlayEntry(val playId: Long, val at: Long, @Embedded val row: TrackRow)
data class Count(val name: String, val n: Long)
data class DownloadEntry(@Embedded(prefix = "d_") val dl: DownloadRow, @Embedded val row: TrackRow)

@androidx.room.Dao
interface Dao {
    // Tracks
    @Query("SELECT * FROM tracks WHERE `key` = :key") suspend fun track(key: String): TrackRow?
    @Query("SELECT * FROM tracks WHERE `key` = :key") fun trackFlow(key: String): Flow<TrackRow?>
    @Query("SELECT * FROM tracks WHERE `key` IN (:keys)") suspend fun tracks(keys: List<String>): List<TrackRow>
    @Upsert suspend fun upsert(rows: List<TrackRow>)
    @Query("SELECT * FROM tracks WHERE inLibrary = 1") fun library(): Flow<List<TrackRow>>
    @Query("SELECT * FROM tracks WHERE inLibrary = 1") suspend fun libraryNow(): List<TrackRow>
    @Query("SELECT `key` FROM tracks WHERE liked = 1") fun likedKeys(): Flow<List<String>>
    @Query("SELECT * FROM tracks WHERE liked = 1 ORDER BY likedAt DESC") fun liked(): Flow<List<TrackRow>>
    @Query("UPDATE tracks SET liked = :liked, likedAt = :at, inLibrary = CASE WHEN :liked THEN 1 ELSE inLibrary END, addedAt = CASE WHEN :liked AND addedAt = 0 THEN :at ELSE addedAt END WHERE `key` = :key") suspend fun setLiked(key: String, liked: Boolean, at: Long)
    @Query("UPDATE tracks SET inLibrary = :inLib, addedAt = CASE WHEN :inLib AND addedAt = 0 THEN :at ELSE addedAt END WHERE `key` = :key") suspend fun setInLibrary(key: String, inLib: Boolean, at: Long)
    @Query("UPDATE tracks SET positionMs = :pos WHERE `key` = :key") suspend fun setPosition(key: String, pos: Long)
    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAt = :at WHERE `key` = :key") suspend fun countPlay(key: String, at: Long)
    @Query("UPDATE tracks SET listenedMs = listenedMs + :ms WHERE `key` = :key") suspend fun addListened(key: String, ms: Long)
    @Query("UPDATE tracks SET skipCount = skipCount + 1 WHERE `key` = :key") suspend fun countSkip(key: String)
    @Query("SELECT * FROM tracks WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :n") fun recent(n: Int): Flow<List<TrackRow>>
    @Query("SELECT * FROM tracks WHERE playCount > 0 ORDER BY playCount DESC, lastPlayedAt DESC LIMIT :n") fun mostPlayed(n: Int): Flow<List<TrackRow>>
    @Query("SELECT * FROM tracks WHERE positionMs > 30000 AND durationMs > 480000 AND positionMs < durationMs * 0.95 ORDER BY lastPlayedAt DESC LIMIT 12") fun unfinished(): Flow<List<TrackRow>>
    @Query("SELECT * FROM tracks WHERE source = 'LOCAL'") suspend fun local(): List<TrackRow>
    @Query("DELETE FROM tracks WHERE `key` IN (:keys)") suspend fun deleteTracks(keys: List<String>)
    @Query("UPDATE tracks SET lastPlayedAt = 0, playCount = 0, listenedMs = 0, skipCount = 0, positionMs = 0") suspend fun resetStats()

    // History
    @Insert suspend fun addPlay(p: PlayRow): Long
    @Query("SELECT p.id AS playId, p.at AS at, t.* FROM plays p JOIN tracks t ON t.`key` = p.trackKey ORDER BY p.at DESC LIMIT :n") fun history(n: Int): Flow<List<PlayEntry>>
    @Query("SELECT * FROM plays WHERE at >= :since") suspend fun playsSince(since: Long): List<PlayRow>
    @Query("SELECT * FROM plays ORDER BY at") suspend fun allPlays(): List<PlayRow>
    @Query("UPDATE plays SET listenedMs = listenedMs + :ms WHERE id = :id") suspend fun extendPlay(id: Long, ms: Long)
    @Query("DELETE FROM plays WHERE id = :id") suspend fun deletePlay(id: Long)
    @Query("DELETE FROM plays") suspend fun clearPlays()
    @Query("SELECT COUNT(*) FROM plays") fun playTotal(): Flow<Int>

    // Playlists
    @Query("SELECT p.*, (SELECT COUNT(*) FROM playlist_items i WHERE i.playlistId = p.id) AS count, (SELECT COALESCE(SUM(t.durationMs), 0) FROM playlist_items i JOIN tracks t ON t.`key` = i.trackKey WHERE i.playlistId = p.id) AS durationMs FROM playlists p ORDER BY p.updatedAt DESC") fun playlists(): Flow<List<PlaylistInfo>>
    @Query("SELECT * FROM playlists") suspend fun playlistsNow(): List<PlaylistRow>
    @Query("SELECT * FROM playlists WHERE id = :id") fun playlist(id: Long): Flow<PlaylistRow?>
    @Query("SELECT * FROM playlists WHERE id = :id") suspend fun playlistNow(id: Long): PlaylistRow?
    @Upsert suspend fun save(p: PlaylistRow): Long
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun deletePlaylist(id: Long)
    @Query("DELETE FROM playlist_items WHERE playlistId = :id") suspend fun clearPlaylist(id: Long)
    @Query("SELECT i.id AS itemId, i.position AS position, i.addedAt AS itemAddedAt, t.* FROM playlist_items i JOIN tracks t ON t.`key` = i.trackKey WHERE i.playlistId = :id ORDER BY i.position, i.id") fun entries(id: Long): Flow<List<PlaylistEntry>>
    @Query("SELECT * FROM playlist_items WHERE playlistId = :id ORDER BY position, id") suspend fun items(id: Long): List<ItemRow>
    @Upsert suspend fun saveItems(items: List<ItemRow>)
    @Query("DELETE FROM playlist_items WHERE id = :itemId") suspend fun deleteItem(itemId: Long)
    @Query("SELECT DISTINCT trackKey FROM playlist_items") suspend fun keysInPlaylists(): List<String>

    // Downloads
    @Query("SELECT * FROM downloads") fun downloads(): Flow<List<DownloadRow>>
    @Query("SELECT * FROM downloads") suspend fun downloadsNow(): List<DownloadRow>
    @Query("SELECT * FROM downloads WHERE trackKey = :key") suspend fun download(key: String): DownloadRow?
    @Upsert suspend fun save(d: DownloadRow)
    @Upsert suspend fun saveDownloads(d: List<DownloadRow>)
    @Query("UPDATE downloads SET bytes = :bytes, total = :total WHERE trackKey = :key AND state = 'RUNNING'") suspend fun progress(key: String, bytes: Long, total: Long)
    @Query("DELETE FROM downloads WHERE trackKey = :key") suspend fun deleteDownload(key: String)
    @Query("SELECT d.trackKey AS d_trackKey, d.state AS d_state, d.bytes AS d_bytes, d.total AS d_total, d.path AS d_path, d.format AS d_format, d.error AS d_error, d.groupId AS d_groupId, d.groupTitle AS d_groupTitle, d.createdAt AS d_createdAt, d.finishedAt AS d_finishedAt, t.* FROM downloads d JOIN tracks t ON t.`key` = d.trackKey") fun downloadEntries(): Flow<List<DownloadEntry>>

    // Saved artists and albums
    @Query("SELECT * FROM saved WHERE type = :type ORDER BY at DESC") fun saved(type: String): Flow<List<SavedRow>>
    @Query("SELECT * FROM saved") suspend fun savedNow(): List<SavedRow>
    @Query("SELECT EXISTS(SELECT 1 FROM saved WHERE id = :id)") fun isSaved(id: String): Flow<Boolean>
    @Upsert suspend fun save(s: SavedRow)
    @Query("DELETE FROM saved WHERE id = :id") suspend fun unsave(id: String)

    // Searches
    @Query("SELECT * FROM searches ORDER BY at DESC LIMIT 30") fun searches(): Flow<List<SearchRow>>
    @Upsert suspend fun save(s: SearchRow)
    @Query("DELETE FROM searches WHERE `query` = :q") suspend fun deleteSearch(q: String)
    @Query("DELETE FROM searches") suspend fun clearSearches()

    // Lyrics
    @Query("SELECT * FROM lyrics WHERE trackKey = :key") suspend fun lyrics(key: String): LyricsRow?
    @Upsert suspend fun save(l: LyricsRow)
    @Query("DELETE FROM lyrics WHERE trackKey = :key") suspend fun deleteLyrics(key: String)
    @Query("DELETE FROM lyrics") suspend fun clearLyrics()
    @Query("SELECT trackKey FROM lyrics") fun lyricKeys(): Flow<List<String>>
    @Query("SELECT t.* FROM lyrics l JOIN tracks t ON t.`key` = l.trackKey WHERE l.plain LIKE '%' || :q || '%' LIMIT 20") suspend fun byLyrics(q: String): List<TrackRow>
    @Query("SELECT COALESCE(SUM(LENGTH(json)), 0) FROM lyrics") suspend fun lyricsBytes(): Long

    // Statistics
    @Query("SELECT t.artist AS name, COUNT(*) AS n FROM plays p JOIN tracks t ON t.`key` = p.trackKey WHERE p.at >= :since GROUP BY t.artist ORDER BY n DESC LIMIT :limit") suspend fun topArtists(since: Long, limit: Int): List<Count>
    @Query("SELECT t.genre AS name, COUNT(*) AS n FROM plays p JOIN tracks t ON t.`key` = p.trackKey WHERE p.at >= :since AND t.genre IS NOT NULL AND t.genre != '' GROUP BY t.genre ORDER BY n DESC LIMIT :limit") suspend fun topGenres(since: Long, limit: Int): List<Count>
    @Query("SELECT t.`key` AS name, COUNT(*) AS n FROM plays p JOIN tracks t ON t.`key` = p.trackKey WHERE p.at >= :since GROUP BY t.`key` ORDER BY n DESC LIMIT :limit") suspend fun topTracks(since: Long, limit: Int): List<Count>
}

@Database(entities = [TrackRow::class, PlayRow::class, PlaylistRow::class, ItemRow::class, DownloadRow::class, SavedRow::class, SearchRow::class, LyricsRow::class], version = 1)
abstract class Db : RoomDatabase() {
    abstract fun dao(): Dao
    companion object { fun open(c: Context) = Room.databaseBuilder(c, Db::class.java, "beatdrop.db").build() }
}
