package com.laisadevstudio.beatdrop

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.laisadevstudio.beatdrop.core.Track
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.playback.PlayerEngine
import com.laisadevstudio.beatdrop.playback.TrackSources
import com.laisadevstudio.beatdrop.ui.EmbeddedArtFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-wired object graph; one process, one instance of everything. */
class Graph(val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(app)
    val http = Http(app)
    val net = NetworkMonitor(app)
    val db = Db.open(app)
    val library = Library(db, settings, scope)
    val catalog = Catalog(app, http, settings, library, net, scope)
    val downloads = Downloads(app, http, library, settings, net, scope)
    val lyrics = LyricsRepo(http, library.dao, settings)
    val scanner = LocalScanner(app, library, settings, scope)
    val backup = Backup(app, library, settings)
    val sources = TrackSources(app, http.media, settings.now.streamCacheMb) { t -> catalog.locate(t, downloads.file(t.key)) }
    val engine = PlayerEngine(app, sources, settings, library, net, { it in downloads.doneKeys.value }, catalog::similar)

    init { scope.launch(Dispatchers.Main) { library.dao.unfinished().collect { l -> engine.setResumePoints(l.associate { it.key to it.positionMs }) } } }

    /** Can this song play right now with no network? */
    fun offline(t: Track) = t.isLocal || t.key in downloads.doneKeys.value
}

class BeatDropApp : Application(), ImageLoaderFactory, OfflineIndex {
    lateinit var graph: Graph private set
    override fun onCreate() { super.onCreate(); graph = Graph(this); if (graph.settings.now.scanOnStart) graph.scanner.scan() }
    override fun isOffline(key: String) = key in graph.downloads.doneKeys.value

    override fun newImageLoader() = ImageLoader.Builder(this)
        .okHttpClient {
            graph.http.client.newBuilder().cache(null).addInterceptor { c ->
                // Audius lists mirror hosts for every image; use them when the first node is unreachable.
                val req = c.request(); val mirrors = req.url.fragment?.split('|').orEmpty()
                val first = runCatching { c.proceed(req) }
                if (first.getOrNull()?.isSuccessful == true || mirrors.isEmpty()) return@addInterceptor first.getOrThrow()
                first.getOrNull()?.close()
                for (m in mirrors) { val r = runCatching { c.proceed(req.newBuilder().url(m + req.url.encodedPath).build()) }.getOrNull(); if (r?.isSuccessful == true) return@addInterceptor r; r?.close() }
                throw first.exceptionOrNull() ?: java.io.IOException("No mirror has this image")
            }.build()
        }
        .components { add(EmbeddedArtFetcher.Key()); add(EmbeddedArtFetcher.Factory()) }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("art")).maxSizeBytes(200L shl 20).build() }
        .respectCacheHeaders(false).crossfade(220).build()

    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) coil.Coil.imageLoader(this).memoryCache?.clear() }
}

val Context.graph: Graph get() = (applicationContext as BeatDropApp).graph
