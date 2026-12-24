package com.laisadevstudio.beatdrop.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.laisadevstudio.beatdrop.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Finds the listener's own audio through MediaStore and reads real tags, never file names when tags exist. */
class LocalScanner(private val context: Context, private val library: Library, private val settings: Settings, private val scope: CoroutineScope) {
    data class Status(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val found: Int = 0, val duplicates: Int = 0, val at: Long = 0, val folders: Map<String, Int> = emptyMap(), val error: String? = null)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private var job: Job? = null
    /** A request that arrives during a scan runs right after it, so a changed folder setting is never lost. */
    @Volatile private var again = false

    val permission get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val allowed get() = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    init {
        var pending: Job? = null
        context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(self: Boolean) { if (settings.now.scanOnStart && allowed) { pending?.cancel(); pending = scope.launch { delay(4000); scan() } } }
        })
    }

    fun scan() { if (!allowed) return; if (job?.isActive == true) { again = true; return }; job = scope.launch(Dispatchers.IO) { do { again = false; runCatching { run() }.onFailure { e -> if (e is CancellationException) throw e; _status.value = _status.value.copy(running = false, error = e.message ?: "Scan failed") } } while (again) } }

    private data class Raw(val track: Track, val addedAt: Long, val modified: Long)

    private suspend fun run() {
        _status.value = _status.value.copy(running = true, done = 0, total = 0, error = null)
        val p = settings.now; val raws = ArrayList<Raw>(); val folders = sortedMapOf<String, Int>()
        val M = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.DATA)
        if (Build.VERSION.SDK_INT >= 30) cols += MediaStore.Audio.Media.GENRE
        context.contentResolver.query(M, cols.toTypedArray(), "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND ${MediaStore.Audio.Media.IS_ALARM} = 0", null, null)?.use { c ->
            fun s(n: String) = c.getColumnIndex(n).takeIf { it >= 0 }?.let(c::getString)?.takeIf { it.isNotBlank() && it != "<unknown>" }
            fun l(n: String) = c.getColumnIndex(n).takeIf { it >= 0 }?.let(c::getLong) ?: 0L
            _status.value = _status.value.copy(total = c.count)
            while (c.moveToNext()) {
                yield()
                val id = l(MediaStore.Audio.Media._ID); val uri = ContentUris.withAppendedId(M, id)
                val path = s(MediaStore.Audio.Media.DATA).orEmpty()
                val folder = path.substringBeforeLast('/', "").ifEmpty { "Unknown folder" }
                folders.merge(folder, 1, Int::plus)
                val name = s(MediaStore.Audio.Media.DISPLAY_NAME).orEmpty(); val stem = name.substringBeforeLast('.')
                var title = s(MediaStore.Audio.Media.TITLE)?.takeIf { it != stem }; var artist = s(MediaStore.Audio.Media.ARTIST); var album = s(MediaStore.Audio.Media.ALBUM)?.takeIf { it != folder.substringAfterLast('/') || artist != null }
                var genre = if (Build.VERSION.SDK_INT >= 30) s(MediaStore.Audio.Media.GENRE) else null
                var dur = l(MediaStore.Audio.Media.DURATION); var kbps = 0; var year = l(MediaStore.Audio.Media.YEAR).toInt()
                // MediaStore misses tags in some containers; read the file itself only when needed.
                if (title == null || artist == null || dur <= 0 || genre == null && Build.VERSION.SDK_INT < 30) runCatching {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(context, uri)
                        fun k(x: Int) = r.extractMetadata(x)?.takeIf { it.isNotBlank() }
                        title = title ?: k(MediaMetadataRetriever.METADATA_KEY_TITLE); artist = artist ?: k(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: k(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        album = album ?: k(MediaMetadataRetriever.METADATA_KEY_ALBUM); genre = genre ?: k(MediaMetadataRetriever.METADATA_KEY_GENRE)
                        if (dur <= 0) dur = k(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                        kbps = (k(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000
                        if (year == 0) year = k(MediaMetadataRetriever.METADATA_KEY_YEAR)?.toIntOrNull() ?: 0
                    } finally { r.release() }
                }
                // Untagged "Artist - Title.mp3" files still carry the answer in their name.
                if (title == null) { val parts = stem.split(" - ", limit = 2); if (parts.size == 2) { if (artist == null) artist = parts[0].replace(Regex("^\\d{1,3}[. ]+"), "").trim(); title = parts[1].trim() } }
                val size = l(MediaStore.Audio.Media.SIZE); val ext = name.substringAfterLast('.', "").lowercase()
                if (kbps == 0 && dur > 0) kbps = (size * 8 / dur).toInt()
                val a = artist ?: "Unknown artist"
                if (dur >= p.minSeconds * 1000L && folder !in p.excludedFolders) raws += Raw(
                    Track("local:$id", title ?: stem.replace('_', ' '), a, Source.LOCAL, artistId = "local:$a", album = album, albumId = album?.let { "local:$it" }, artwork = "embedded:$uri", durationMs = dur, genre = genre, year = year,
                        trackNo = (l(MediaStore.Audio.Media.TRACK) % 1000).toInt(), localUri = uri.toString(), folder = folder, sizeBytes = size, streams = listOf(StreamVariant(uri.toString(), ext, kbps, size, ext == "flac" || ext == "wav"))),
                    l(MediaStore.Audio.Media.DATE_ADDED) * 1000, l(MediaStore.Audio.Media.DATE_MODIFIED))
                if (c.position % 25 == 0) _status.value = _status.value.copy(done = c.position)
            }
        } ?: throw IllegalStateException("The media library is not available")

        val unique = dedupe(raws.map { it.track }); val keep = unique.map { it.key }.toSet()
        val existing = library.dao.local(); val now = System.currentTimeMillis()
        library.remember(unique)
        val added = raws.associate { it.track.key to it.addedAt }
        library.dao.upsert(library.dao.local().filter { it.key in keep && (!it.inLibrary || it.addedAt == 0L) }.map { it.copy(inLibrary = true, addedAt = added[it.key]?.takeIf { a -> a > 0 } ?: now) })
        val gone = existing.map { it.key }.filter { it !in keep }
        gone.chunked(400).forEach { library.dao.deleteTracks(it) }
        _status.value = Status(false, raws.size, raws.size, unique.size, raws.size - unique.size, now, folders)
    }

    companion object {
        /** Same title, artist and length within two seconds is one song; the best quality copy wins. */
        fun dedupe(l: List<Track>): List<Track> = l.groupBy { it.title.norm() + "|" + it.artist.norm() }.values.flatMap { g ->
            val out = ArrayList<Track>()
            g.sortedByDescending { t -> (if (t.streams.any { it.lossless }) 1_000_000 else 0) + (t.streams.maxOfOrNull { it.kbps } ?: 0) }.forEach { t -> if (out.none { kotlin.math.abs(it.durationMs - t.durationMs) < 2000 }) out += t }
            out
        }
    }
}
