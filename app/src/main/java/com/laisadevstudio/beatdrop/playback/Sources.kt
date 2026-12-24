package com.laisadevstudio.beatdrop.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.laisadevstudio.beatdrop.core.Track
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.TreeSet

/** Least-recently-used evictor whose limit can change while the app runs. */
@OptIn(UnstableApi::class)
class FlexibleEvictor(@Volatile var maxBytes: Long) : CacheEvictor {
    private val spans = TreeSet<CacheSpan> { a, b -> if (a.lastTouchTimestamp == b.lastTouchTimestamp) a.compareTo(b) else a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp) }
    private var size = 0L
    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() {}
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) { if (length != C.LENGTH_UNSET.toLong()) trim(cache, length) }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { spans.add(span); size += span.length; trim(cache, 0) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { spans.remove(span); size -= span.length }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }
    fun trim(cache: Cache, need: Long) { while (size + need > maxBytes && spans.isNotEmpty()) cache.removeSpan(spans.first()) }
}

/** Thrown when a track cannot be opened for a reason the listener should be told. */
class PlaybackBlocked(message: String) : IOException(message)

/**
 * Queue items carry `beatdrop://track/<key>`. The real location is decided when playback opens it:
 * the downloaded file, the local file, or a fresh link from the provider.
 */
@OptIn(UnstableApi::class)
class TrackSources(context: Context, http: OkHttpClient, cacheMb: Int, private val locate: suspend (Track) -> Located) {
    data class Located(val uri: Uri, val cacheKey: String?)

    val evictor = FlexibleEvictor(cacheMb.toLong() shl 20)
    val cache = SimpleCache(File(context.cacheDir, "stream"), evictor, StandaloneDatabaseProvider(context))
    private val plain = DefaultDataSource.Factory(context, OkHttpDataSource.Factory(http))
    private val cached = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(plain).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    private val known = java.util.concurrent.ConcurrentHashMap<String, Track>()

    fun uri(t: Track): Uri { known[t.key] = t; return Uri.parse("beatdrop://track/" + Uri.encode(t.key)) }

    /** True when the start of the song is already on disk, so it can begin without waiting for the network. */
    fun hasCached(cacheKey: String) = cache.keys.contains(cacheKey)

    val factory = DataSource.Factory { Routed(plain.createDataSource(), cached.createDataSource()) }

    private inner class Routed(private val direct: DataSource, private val viaCache: DataSource) : DataSource {
        private var active: DataSource = direct
        override fun addTransferListener(l: TransferListener) { direct.addTransferListener(l); viaCache.addTransferListener(l) }
        override fun open(spec: DataSpec): Long {
            if (spec.uri.scheme != "beatdrop") { active = direct; return direct.open(spec) }
            val key = spec.uri.lastPathSegment.orEmpty()
            val track = known[key] ?: throw PlaybackBlocked("This song is no longer available")
            val at = try { runBlocking { locate(track) } } catch (e: IOException) { throw e } catch (e: InterruptedException) { throw java.io.InterruptedIOException() } catch (e: Exception) { throw IOException(e) }
            active = if (at.cacheKey != null) viaCache else direct
            return active.open(spec.buildUpon().setUri(at.uri).setKey(at.cacheKey).build())
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = active.read(buffer, offset, length)
        override fun getUri(): Uri? = active.uri
        override fun getResponseHeaders() = active.responseHeaders
        override fun close() = active.close()
    }

    fun clear() { cache.keys.toList().forEach { cache.removeResource(it) } }
}
