package com.laisadevstudio.beatdrop.data

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.laisadevstudio.beatdrop.MainActivity
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.graph
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads complete files from sources that permit it, with resumable transfers. A row only becomes
 * DONE after the whole file is on disk and recognised as audio.
 */
class Downloads(private val context: Context, private val http: Http, private val library: Library, private val settings: Settings, private val net: NetworkMonitor, private val scope: CoroutineScope) {
    private val dao = library.dao
    val dir: File get() = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "Downloads").apply { mkdirs() }

    val all: StateFlow<Map<String, DownloadRow>> = dao.downloads().map { l -> l.associateBy { it.trackKey } }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    val doneKeys: StateFlow<Set<String>> = all.map { m -> m.values.filter { it.state == DlState.DONE }.map { it.trackKey }.toSet() }.stateIn(scope, SharingStarted.Eagerly, emptySet())
    /** Live byte counts; kept out of the database so progress stays smooth. */
    val live = MutableStateFlow<Map<String, Pair<Long, Long>>>(emptyMap())
    val waiting = MutableStateFlow<String?>(null)
    private val running = ConcurrentHashMap<String, Job>()
    private val gate = Mutex()

    init {
        scope.launch {
            // Work interrupted by a crash or reboot goes back to the queue.
            dao.downloadsNow().filter { it.state == DlState.RUNNING }.forEach { dao.save(it.copy(state = DlState.QUEUED)) }
            dao.downloadsNow().filter { it.state == DlState.DONE && (it.path == null || !File(it.path).exists()) }.forEach { dao.save(it.copy(state = DlState.FAILED, path = null, error = "The file is missing. Download it again.")) }
            combine(all, net.state, settings.flow.map { it.downloadWifiOnly to it.parallelDownloads }.distinctUntilChanged()) { _, _, _ -> }.collect { pump() }
        }
    }

    fun file(key: String): File? = all.value[key]?.takeIf { it.state == DlState.DONE }?.path?.let(::File)?.takeIf { it.exists() }

    /** Returns how many of [tracks] may be downloaded and were added. */
    fun enqueue(tracks: List<Track>, groupId: String? = null, groupTitle: String? = null): Int {
        val ok = tracks.filter { it.canDownload && all.value[it.key]?.state !in setOf(DlState.DONE, DlState.RUNNING, DlState.QUEUED) }
        if (ok.isNotEmpty()) scope.launch {
            library.remember(ok); val now = System.currentTimeMillis()
            dao.saveDownloads(ok.mapIndexed { i, t -> val old = all.value[t.key]; DownloadRow(t.key, DlState.QUEUED, old?.bytes ?: 0, old?.total ?: 0, groupId = groupId, groupTitle = groupTitle, createdAt = now + i) })
        }
        return ok.size
    }

    private suspend fun stop(key: String) { running.remove(key)?.let { it.cancelAndJoin() }; live.update { it - key } }
    fun pause(key: String) = scope.launch { stop(key); dao.download(key)?.let { if (it.state != DlState.DONE) dao.save(it.copy(state = DlState.PAUSED, bytes = part(key).length())) } }
    fun resume(key: String) = scope.launch { dao.download(key)?.let { if (it.state != DlState.DONE) dao.save(it.copy(state = DlState.QUEUED, error = null)) } }
    fun remove(key: String) = scope.launch { stop(key); val d = dao.download(key); dao.deleteDownload(key); d?.path?.let { File(it).delete() }; part(key).delete() }
    fun pauseAll() = scope.launch { all.value.values.filter { it.state == DlState.RUNNING || it.state == DlState.QUEUED }.forEach { pause(it.trackKey) } }
    fun resumeAll() = scope.launch { all.value.values.filter { it.state == DlState.PAUSED || it.state == DlState.FAILED }.forEach { resume(it.trackKey) } }
    fun removeAll() = scope.launch { all.value.keys.forEach { remove(it) } }
    fun clearFinishedFailures() = scope.launch { all.value.values.filter { it.state == DlState.FAILED }.forEach { remove(it.trackKey) } }
    fun moveToTop(key: String) = scope.launch { val first = all.value.values.filter { it.state == DlState.QUEUED }.minOfOrNull { it.createdAt } ?: return@launch; dao.download(key)?.let { dao.save(it.copy(createdAt = first - 1)) } }

    private fun part(key: String) = File(dir, "." + safe(key) + ".part")
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(90) + "_" + Integer.toHexString(s.hashCode())

    private suspend fun pump() = gate.withLock {
        val p = settings.now; val n = net.now
        val queued = dao.downloadsNow().filter { it.state == DlState.QUEUED }.sortedBy { it.createdAt }
        val blocked = when { !n.online -> "Waiting for a connection"; p.downloadWifiOnly && n.metered -> "Waiting for Wi-Fi"; else -> null }
        waiting.value = if (queued.isNotEmpty()) blocked else null
        if (blocked != null) {
            if (p.downloadWifiOnly && n.metered) running.keys.toList().forEach { k -> stop(k); dao.download(k)?.let { if (it.state == DlState.RUNNING) dao.save(it.copy(state = DlState.QUEUED, bytes = part(k).length())) } }
            return@withLock
        }
        queued.take((p.parallelDownloads - running.size).coerceAtLeast(0)).forEach { d ->
            val row = dao.track(d.trackKey) ?: run { dao.deleteDownload(d.trackKey); return@forEach }
            dao.save(d.copy(state = DlState.RUNNING, error = null))
            running[d.trackKey] = scope.launch(Dispatchers.IO) { transfer(row.track) }
        }
        if (running.isNotEmpty()) DownloadService.start(context)
    }

    private suspend fun transfer(t: Track) {
        val key = t.key
        try {
            var attempt = 0
            while (true) {
                try { fetch(t); break } catch (e: IOException) {
                    if (e is Fatal || ++attempt > 3) throw e
                    if (!net.now.online) { dao.download(key)?.let { dao.save(it.copy(state = DlState.QUEUED, bytes = part(key).length())) }; return }
                    delay(1500L * attempt)
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            dao.download(key)?.let { dao.save(it.copy(state = DlState.FAILED, bytes = part(key).length(), error = e.message ?: "Download failed")) }
        } finally { running.remove(key); live.update { it - key }; scope.launch { pump() } }
    }

    private class Fatal(m: String) : IOException(m)

    private suspend fun fetch(t: Track) = withContext(Dispatchers.IO) {
        val q = settings.now.downloadQuality
        // Audius offers one download; the Archive offers several files per song.
        val v = if (t.source == Source.ARCHIVE) pick(t.streams, q) else null
        val url = v?.url ?: t.downloadUrl ?: throw Fatal("This song may not be downloaded")
        val tmp = part(t.key); var have = tmp.length()
        val call = http.media.newCall(Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build())
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { r ->
                if (r.code == 416) { tmp.delete(); throw IOException("Restarting the transfer") }
                if (r.code in 400..499 && r.code != 429 && r.code != 408) throw Fatal(if (r.code in setOf(401, 403)) "The artist does not allow this download" else "The file is no longer available (${r.code})")
                if (!r.isSuccessful) throw IOException("The server answered ${r.code}")
                if (r.code != 206) have = 0
                val body = r.body ?: throw IOException("Empty response")
                val type = r.header("Content-Type").orEmpty()
                if (type.startsWith("text/") || "json" in type) throw Fatal("The source did not return an audio file")
                val total = if (body.contentLength() > 0) have + body.contentLength() else 0
                val room = dir.usableSpace; if (total - have > room - (20L shl 20)) throw Fatal("Not enough storage: ${(total - have).asBytes()} needed")
                dao.progress(t.key, have, total)
                RandomAccessFile(tmp, "rw").use { f ->
                    f.setLength(have); f.seek(have)
                    val src = body.byteStream(); val buf = ByteArray(64 * 1024); var last = 0L
                    while (true) { ensureActive(); val n = src.read(buf); if (n < 0) break; f.write(buf, 0, n); have += n; val now = System.currentTimeMillis(); if (now - last > 250) { last = now; live.update { it + (t.key to (have to total)) } } }
                }
                if (total > 0 && have != total) throw IOException("The transfer stopped early")
                val ext = sniff(tmp) ?: run { tmp.delete(); throw Fatal("The downloaded data is not playable audio") }
                val out = File(dir, safe(t.key) + "." + ext); out.delete()
                if (!tmp.renameTo(out)) throw Fatal("Couldn't save the file")
                dao.save((dao.download(t.key) ?: DownloadRow(t.key, DlState.DONE)).copy(state = DlState.DONE, bytes = out.length(), total = out.length(), path = out.path, format = ext, error = null, finishedAt = System.currentTimeMillis()))
                dao.setInLibrary(t.key, true, System.currentTimeMillis())
            }
        } catch (e: IOException) { ensureActive(); throw e } finally { handle?.dispose() }
    }

    companion object {
        /** Identifies audio by its first bytes, so an error page can never pass as a song. */
        fun sniff(f: File): String? {
            val b = ByteArray(16); val n = f.inputStream().use { it.read(b) }; if (n < 12) return null
            fun at(i: Int, s: String) = s.indices.all { b[i + it] == s[it].code.toByte() }
            return when {
                at(0, "ID3") || (b[0] == 0xFF.toByte() && (b[1].toInt() and 0xE6) in setOf(0xE2, 0xE4, 0xE6)) -> "mp3"
                at(0, "fLaC") -> "flac"; at(0, "RIFF") && at(8, "WAVE") -> "wav"; at(0, "OggS") -> "ogg"; at(4, "ftyp") -> "m4a"
                b[0] == 0xFF.toByte() && (b[1].toInt() and 0xF6) == 0xF0 -> "aac"; at(0, "FORM") -> "aiff"
                // MP3 with leading padding
                b.all { it == 0.toByte() } -> "mp3"
                else -> null
            }
        }
    }
}

/** Keeps the process alive and shows progress while transfers run. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun onBind(i: Intent?): IBinder? = null
    private val nm get() = getSystemService(NotificationManager::class.java)

    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW))
        val d = graph.downloads
        try { ServiceCompat.startForeground(this, 41, note("Preparing", 0f, true), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0) } catch (e: Exception) { stopSelf(); return }
        scope.launch {
            combine(d.all, d.live) { a, l -> a to l }.sample(500).collect { (a, l) ->
                val active = a.values.filter { it.state == DlState.RUNNING }; val queued = a.values.count { it.state == DlState.QUEUED }
                if (active.isEmpty() && (queued == 0 || d.waiting.value != null)) { ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf(); return@collect }
                val bytes = active.sumOf { l[it.trackKey]?.first ?: it.bytes }; val total = active.sumOf { l[it.trackKey]?.second ?: it.total }
                val name = active.firstOrNull()?.let { graph.library.dao.track(it.trackKey)?.title }.orEmpty()
                nm.notify(41, note(if (active.size + queued > 1) "$name and ${active.size + queued - 1} more" else name, if (total > 0) bytes.toFloat() / total else 0f, total == 0L))
            }
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { if (i?.action == "pause") graph.downloads.pauseAll(); return START_NOT_STICKY }
    override fun onTimeout(startId: Int, type: Int) { graph.downloads.pauseAll(); stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun note(text: String, p: Float, unknown: Boolean): Notification = NotificationCompat.Builder(this, "downloads").setSmallIcon(R.drawable.ic_notification).setContentTitle("Downloading").setContentText(text).setProgress(100, (p * 100).toInt(), unknown).setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra("open", "downloads").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .addAction(0, "Pause all", PendingIntent.getService(this, 2, Intent(this, DownloadService::class.java).setAction("pause"), PendingIntent.FLAG_IMMUTABLE)).build()

    companion object { fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, DownloadService::class.java)) } } }
}
