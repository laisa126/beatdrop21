package com.laisadevstudio.beatdrop.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

data class QueueItem(val uid: Long, val track: Track, val auto: Boolean = false)

enum class Repeat { OFF, ALL, ONE }

data class PlayerState(
    val track: Track? = null,
    val index: Int = 0,
    val playing: Boolean = false,      // what the listener asked for
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    val repeat: Repeat = Repeat.OFF,
    val shuffle: Boolean = false,
    val speed: Float = 1f,
    val format: String? = null,
    val fromDevice: Boolean = false,
    val context: String? = null,
    val onAir: String? = null,
)

sealed interface Sleep { data class At(val endsAt: Long, val total: Long) : Sleep; data object EndOfTrack : Sleep }

@Serializable
private data class SavedQueue(val tracks: List<Track>, val auto: List<Boolean>, val order: List<Int>?, val index: Int, val position: Long, val repeat: Repeat, val context: String?)

/**
 * Owns playback. The Media3 playlist is the single source of truth for the queue, so what the queue
 * screen shows is always what will play. Two players exist only so crossfades really overlap.
 */
@OptIn(UnstableApi::class)
class PlayerEngine(
    private val context: Context,
    private val sources: TrackSources,
    private val settings: Settings,
    private val library: Library,
    private val net: NetworkMonitor,
    private val isOffline: (String) -> Boolean,
    private val more: suspend (seed: List<Track>, exclude: Set<String>) -> List<Track>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val file = File(context.filesDir, "queue.json")
    private val uids = AtomicLong(System.currentTimeMillis())
    private val attrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

    private inner class Deck {
        val dsp = DspProcessor()
        val player: ExoPlayer = ExoPlayer.Builder(context, object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(c: Context, float: Boolean, params: Boolean): AudioSink = DefaultAudioSink.Builder(c).setAudioProcessors(arrayOf(dsp)).setEnableAudioTrackPlaybackParams(params).build()
        }).setMediaSourceFactory(DefaultMediaSourceFactory(sources.factory))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 90_000, 1_200, 2_500).build())
            .setWakeMode(C.WAKE_MODE_NETWORK).build()
        var fade = 1f
        init { player.addListener(Events(this)); player.preloadConfiguration = ExoPlayer.PreloadConfiguration(10_000_000) }
    }

    private var deck: Deck = Deck()
    private var spare: Deck? = null
    val player: ExoPlayer get() = deck.player
    /** The media session follows the audible player when a crossfade hands over. */
    var onPlayerChanged: ((ExoPlayer) -> Unit)? = null

    private val _state = MutableStateFlow(PlayerState(speed = settings.now.speed))
    val state: StateFlow<PlayerState> = _state
    private val _queue = MutableStateFlow<List<QueueItem>>(emptyList())
    val queue: StateFlow<List<QueueItem>> = _queue
    private val _sleep = MutableStateFlow<Sleep?>(null)
    val sleep: StateFlow<Sleep?> = _sleep
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages
    private val _output = MutableStateFlow<AudioDeviceInfo?>(null)
    val output: StateFlow<AudioDeviceInfo?> = _output
    /** Lyrics found inside the playing file's own tags. */
    val embeddedLyrics = MutableStateFlow<Pair<String, String>?>(null)
    val level: Float get() = if (player.isPlaying) deck.dsp.level else 0f

    private var original: List<Long>? = null   // queue order before shuffle
    private var sleepVolume = 1f
    private var retries = 0
    private var failedInRow = 0
    private var fadeJob: Job? = null
    private var pauseJob: Job? = null
    private var resumeWhenOnline = false
    private var fetchingMore = false
    private var listened = 0L
    private var counted = false
    private var lastTick = 0L

    private fun focus(d: Deck, own: Boolean) = d.player.setAudioAttributes(attrs, own)

    private fun item(q: QueueItem): MediaItem {
        val t = q.track
        return MediaItem.Builder().setMediaId(t.key).setUri(sources.uri(t)).setTag(q).setMediaMetadata(
            MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).setGenre(t.genre).setArtworkUri(t.artwork?.let(Uri::parse))
                .setDurationMs(t.durationMs.takeIf { it > 0 && t.access == Access.FULL }).setIsPlayable(true).setIsBrowsable(false).setMediaType(if (t.source == Source.PODCAST) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else if (t.isLive) MediaMetadata.MEDIA_TYPE_RADIO_STATION else MediaMetadata.MEDIA_TYPE_MUSIC).build()
        ).build()
    }

    private fun wrap(t: Track, auto: Boolean = false) = QueueItem(uids.incrementAndGet(), t, auto)
    private fun tag(i: Int) = player.getMediaItemAt(i).localConfiguration?.tag as? QueueItem
    val current: QueueItem? get() = if (player.mediaItemCount == 0) null else tag(player.currentMediaItemIndex)

    // Queue ------------------------------------------------------------------------------------------

    fun play(tracks: List<Track>, start: Int = 0, context: String? = null, shuffle: Boolean = false) {
        val list = tracks.filter { it.videoUrl == null }
        if (list.isEmpty()) return
        val first = tracks.getOrNull(start)?.let { t -> list.indexOfFirst { it.key == t.key } }?.coerceAtLeast(0) ?: 0
        flushListening(skipped = true); endFade(); retries = 0; failedInRow = 0; resumeWhenOnline = false
        val items = list.map { wrap(it) }
        val lead = if (shuffle) items.indices.random() else first
        val order = if (shuffle || _state.value.shuffle) listOf(items[lead]) + items.filterIndexed { i, _ -> i != lead }.shuffled() else items
        original = if (shuffle || _state.value.shuffle) items.map { it.uid } else null
        _state.update { it.copy(context = context, shuffle = original != null) }
        player.setMediaItems(order.map(::item), if (original != null) 0 else first, startPosition(items[lead].track))
        player.prepare(); play()
        scope.launch { library.remember(list) }
    }

    /** Long tracks and podcast episodes continue where they stopped. */
    private var resumePoints = emptyMap<String, Long>()
    fun setResumePoints(m: Map<String, Long>) { resumePoints = m }
    private fun startPosition(t: Track) = resumePoints[t.key] ?: 0L

    fun playNext(tracks: List<Track>) {
        val l = tracks.filter { it.videoUrl == null }; if (l.isEmpty()) return
        if (player.mediaItemCount == 0) return play(l)
        val q = l.map { wrap(it) }
        original = original?.toMutableList()?.apply { val at = indexOf(current?.uid) + 1; addAll(at.coerceIn(0, size), q.map { it.uid }) }
        player.addMediaItems(player.currentMediaItemIndex + 1, q.map(::item)); scope.launch { library.remember(l) }
        _messages.tryEmit(if (l.size == 1) "Playing next: ${l[0].title}" else "${l.size} songs play next")
    }

    fun addToQueue(tracks: List<Track>) {
        val l = tracks.filter { it.videoUrl == null }; if (l.isEmpty()) return
        if (player.mediaItemCount == 0) return play(l)
        val q = l.map { wrap(it) }
        // Songs the listener picked go ahead of autoplay suggestions.
        val at = _queue.value.withIndex().firstOrNull { it.index > player.currentMediaItemIndex && it.value.auto }?.index ?: player.mediaItemCount
        original = original?.let { it + q.map { x -> x.uid } }
        player.addMediaItems(at, q.map(::item)); scope.launch { library.remember(l) }
        _messages.tryEmit(if (l.size == 1) "Added to queue" else "${l.size} songs added to queue")
    }

    fun move(from: Int, to: Int) { if (from != to && from in 0 until player.mediaItemCount && to in 0 until player.mediaItemCount) player.moveMediaItem(from, to) }
    fun removeAt(i: Int) { if (i in 0 until player.mediaItemCount) { original = original?.minus(tag(i)?.uid ?: 0); player.removeMediaItem(i) } }
    fun insertAt(i: Int, q: QueueItem) { player.addMediaItem(i.coerceIn(0, player.mediaItemCount), item(q)); original = original?.plus(q.uid) }
    fun clearUpcoming() { val i = player.currentMediaItemIndex; if (i + 1 < player.mediaItemCount) player.removeMediaItems(i + 1, player.mediaItemCount) }
    fun jumpTo(i: Int) { if (i !in 0 until player.mediaItemCount) return; flushListening(skipped = true); endFade(); retries = 0; player.seekTo(i, tag(i)?.let { startPosition(it.track) } ?: 0); player.prepare(); play() }
    fun clear() { flushListening(); endFade(); player.stop(); player.clearMediaItems(); original = null; _state.update { it.copy(track = null, shuffle = false, context = null) } }

    /** Shuffle really reorders what comes next, and switching it off restores the original order. */
    fun setShuffle(on: Boolean) {
        val q = _queue.value; val cur = current ?: run { _state.update { it.copy(shuffle = on) }; return }
        if (on == _state.value.shuffle) return
        _state.update { it.copy(shuffle = on) }
        if (on) { original = q.map { it.uid }; around(cur, emptyList(), q.filter { it.uid != cur.uid }.shuffled()) }
        else {
            val pos = original.orEmpty().withIndex().associate { it.value to it.index }
            val sorted = q.sortedBy { pos[it.uid] ?: Int.MAX_VALUE }
            val i = sorted.indexOfFirst { it.uid == cur.uid }
            original = null; around(cur, sorted.take(i), sorted.drop(i + 1))
        }
    }

    /** Rebuilds the queue around the playing item without interrupting it. */
    private fun around(cur: QueueItem, before: List<QueueItem>, after: List<QueueItem>) {
        val i = player.currentMediaItemIndex
        if (i + 1 < player.mediaItemCount) player.removeMediaItems(i + 1, player.mediaItemCount)
        if (i > 0) player.removeMediaItems(0, i)
        if (after.isNotEmpty()) player.addMediaItems(after.map(::item))
        if (before.isNotEmpty()) player.addMediaItems(0, before.map(::item))
        check(current?.uid == cur.uid)
    }

    /** Orders upcoming songs so tempo and genre change gently, and the same artist never plays twice in a row when avoidable. */
    fun smartOrder(): Boolean {
        val cur = current ?: return false; val i = player.currentMediaItemIndex
        val rest = _queue.value.drop(i + 1).toMutableList(); if (rest.size < 3) return false
        val out = ArrayList<QueueItem>(); var last = cur.track
        while (rest.isNotEmpty()) {
            val n = rest.minBy { c -> val t = c.track
                (if (t.bpm > 0 && last.bpm > 0) kotlin.math.abs(t.bpm - last.bpm) / 8.0 else 3.0) + (if (t.genre != null && t.genre == last.genre) 0.0 else 2.0) + (if (t.mood != null && t.mood == last.mood) 0.0 else 1.0) + (if (t.artist == last.artist) 12.0 else 0.0)
            }
            rest.remove(n); out += n; last = n.track
        }
        around(cur, _queue.value.take(i), out); return true
    }

    // Transport ----------------------------------------------------------------------------------------

    fun play() {
        pauseJob?.cancel(); deck.fade = 1f; applyVolume()
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
        player.play(); sync()
    }

    fun pause() {
        resumeWhenOnline = false
        if (fadeJob?.isActive == true) endFade()
        if (!settings.now.fadeOnPause || !player.isPlaying) { player.pause(); return }
        pauseJob?.cancel()
        _state.update { it.copy(playing = false) }
        pauseJob = scope.launch { val d = deck; for (s in 9 downTo 0) { d.fade = s / 10f; applyVolume(); delay(18) }; d.player.pause(); d.fade = 1f; applyVolume() }
    }

    fun toggle() = if (_state.value.playing) pause() else play()

    fun next() {
        flushListening(skipped = true); endFade(); retries = 0
        when {
            player.hasNextMediaItem() -> { player.seekToNextMediaItem(); player.prepare() }
            _state.value.repeat == Repeat.ALL -> { player.seekTo(0, 0); player.prepare() }
            settings.now.autoplay -> scope.launch { while (fetchingMore) delay(50); if (player.hasNextMediaItem() || extend()) next() else _messages.tryEmit("That was the last song") }
            else -> _messages.tryEmit("That was the last song")
        }
    }

    fun previous() {
        endFade(); retries = 0
        if (player.currentPosition > 3500 || !player.hasPreviousMediaItem()) player.seekTo(0) else { flushListening(skipped = true); player.seekToPreviousMediaItem(); player.prepare() }
    }

    fun seek(ms: Long) { if (_state.value.track?.isLive == true) return; endFade(); player.seekTo(ms.coerceIn(0, _state.value.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)) }
    fun position(): Long = player.currentPosition.coerceAtLeast(0)
    fun buffered(): Long = player.bufferedPosition

    fun setRepeat(r: Repeat) {
        player.repeatMode = when (r) { Repeat.OFF -> Player.REPEAT_MODE_OFF; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.ONE -> Player.REPEAT_MODE_ONE }
        _state.update { it.copy(repeat = r) }; persist()
    }
    fun cycleRepeat() = setRepeat(Repeat.entries[(_state.value.repeat.ordinal + 1) % 3])

    fun setOutput(d: AudioDeviceInfo?) { _output.value = d; deck.player.setPreferredAudioDevice(d); spare?.player?.setPreferredAudioDevice(d) }

    private fun applyVolume() { val g = sleepVolume; deck.player.volume = deck.fade * g; spare?.let { it.player.volume = it.fade * g } }

    // Sleep timer --------------------------------------------------------------------------------------

    fun sleepIn(minutes: Int) { val ms = minutes * 60_000L; _sleep.value = Sleep.At(SystemClock.elapsedRealtime() + ms, ms) }
    fun sleepAtEnd() { _sleep.value = Sleep.EndOfTrack; player.pauseAtEndOfMediaItems = true }
    fun cancelSleep() { _sleep.value = null; sleepVolume = 1f; player.pauseAtEndOfMediaItems = false; applyVolume() }

    // Crossfade ----------------------------------------------------------------------------------------

    private fun maybeCrossfade(pos: Long, dur: Long) {
        val ms = settings.now.crossfadeSec * 1000L
        if (ms == 0L || fadeJob?.isActive == true || !player.isPlaying || dur < ms * 3 || dur - pos > ms || dur - pos < 400) return
        val repeat = _state.value.repeat
        if (repeat == Repeat.ONE || _sleep.value == Sleep.EndOfTrack) return
        val next = if (player.hasNextMediaItem()) player.currentMediaItemIndex + 1 else if (repeat == Repeat.ALL) 0 else return
        val a = current?.track ?: return; val b = tag(next)?.track ?: return
        // Consecutive tracks of one album stay gapless, as they were mastered.
        if (a.isLive || b.isLive || (a.albumId != null && a.albumId == b.albumId && b.trackNo == a.trackNo + 1)) return
        val out = deck; val inn = spare ?: Deck().also { spare = it; it.dsp.set(settings.now.eq) }
        val p = inn.player
        p.setMediaItems((0 until out.player.mediaItemCount).map(out.player::getMediaItemAt), next, startPosition(b))
        p.repeatMode = out.player.repeatMode; p.setPlaybackSpeed(settings.now.speed); p.skipSilenceEnabled = settings.now.skipSilence
        p.setHandleAudioBecomingNoisy(settings.now.pauseOnUnplug); p.setPreferredAudioDevice(_output.value)
        inn.fade = 0f; applyVolume(); p.prepare()
        val snapshot = _queue.value
        fadeJob = scope.launch {
            // Wait until the next song can really start; otherwise let the normal transition happen.
            while (p.playbackState != Player.STATE_READY) { if (out.player.currentPosition > dur - 300 || p.playerError != null || deck !== out || _queue.value !== snapshot) { p.stop(); p.clearMediaItems(); return@launch }; delay(40) }
            flushListening()
            focus(out, false); focus(inn, true)
            deck = inn; spare = out; p.play(); onPlayerChanged?.invoke(p); sync(transition = true); persist(); topUp()
            val span = (dur - out.player.currentPosition).coerceIn(300, ms); val t0 = SystemClock.elapsedRealtime()
            try {
                while (true) {
                    val x = ((SystemClock.elapsedRealtime() - t0).toFloat() / span).coerceIn(0f, 1f)
                    inn.fade = sin(x * PI / 2).toFloat(); out.fade = sin((1 - x) * PI / 2).toFloat(); applyVolume() // equal power
                    if (x >= 1f) break; delay(30)
                }
            } finally { inn.fade = 1f; out.fade = 1f; out.player.stop(); out.player.clearMediaItems(); applyVolume() }
        }
    }

    private fun endFade() { fadeJob?.cancel(); fadeJob = null; spare?.let { if (it.player.mediaItemCount > 0) { it.player.stop(); it.player.clearMediaItems() }; it.fade = 1f }; deck.fade = 1f; applyVolume() }

    // Events -------------------------------------------------------------------------------------------

    private inner class Events(private val d: Deck) : Player.Listener {
        private val mine get() = d === deck
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { if (mine && reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) { rebuild(); sync(); persist() } else if (mine) sync() }
        override fun onMediaItemTransition(m: MediaItem?, reason: Int) {
            if (!mine) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) flushListening()
            sync(transition = true); persist(); topUp()
        }
        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
            if (!mine) return
            if (!on && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _sleep.value == Sleep.EndOfTrack) { cancelSleep(); _messages.tryEmit("Sleep timer finished") }
            sync(); if (!on) persist()
        }
        override fun onPlaybackStateChanged(s: Int) {
            if (!mine) return
            if (s == Player.STATE_READY) { retries = 0; failedInRow = 0 }
            if (s == Player.STATE_ENDED) { flushListening(); if (settings.now.autoplay && _state.value.repeat == Repeat.OFF) scope.launch { if (extend()) { player.seekToNextMediaItem(); player.play() } else player.pause() } else player.pause() }
            sync()
        }
        override fun onTracksChanged(tracks: Tracks) { if (mine) { readTags(tracks); sync() } }
        override fun onMetadata(m: Metadata) { if (mine) for (i in 0 until m.length()) (m[i] as? IcyInfo)?.title?.takeIf { it.isNotBlank() }?.let { t -> _state.update { it.copy(onAir = t) } } }
        override fun onPlayerError(e: PlaybackException) { if (mine) failed(e) }
        override fun onRepeatModeChanged(mode: Int) { if (mine) _state.update { it.copy(repeat = when (mode) { Player.REPEAT_MODE_ONE -> Repeat.ONE; Player.REPEAT_MODE_ALL -> Repeat.ALL; else -> Repeat.OFF }) } }
    }

    private fun rebuild() { _queue.value = (0 until player.mediaItemCount).mapNotNull(::tag) }

    private fun sync(transition: Boolean = false) {
        if (transition) rebuild()
        val p = player; val q = current; val t = q?.track
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: if (t?.access == Access.PREVIEW) 30_000L else t?.durationMs ?: 0L
        val f = p.audioFormat
        _state.update { s ->
            val fresh = s.track?.key != t?.key
            s.copy(
                track = t, index = p.currentMediaItemIndex, playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && pauseJob?.isActive != true, buffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady,
                durationMs = if (t?.isLive == true) 0 else dur, fromDevice = t != null && (t.isLocal || isOffline(t.key)), onAir = if (fresh) null else s.onAir,
                format = f?.let { listOfNotNull(codec(it.sampleMimeType), it.bitrate.takeIf { b -> b > 0 }?.let { b -> "${b / 1000} kbps" }, it.sampleRate.takeIf { r -> r > 0 }?.let { r -> "%.1f kHz".format(java.util.Locale.ROOT, r / 1000f) }).joinToString("  ") } ?: if (fresh) null else s.format,
            )
        }
    }

    private fun codec(m: String?) = when (m) { "audio/mpeg" -> "MP3"; "audio/mp4a-latm" -> "AAC"; "audio/flac" -> "FLAC"; "audio/vorbis" -> "Vorbis"; "audio/opus" -> "Opus"; "audio/raw" -> "WAV"; else -> m?.substringAfter('/')?.uppercase() }

    private fun readTags(tracks: Tracks) {
        val key = current?.track?.key ?: return
        for (g in tracks.groups) for (i in 0 until g.length) {
            val m = g.getTrackFormat(i).metadata ?: continue
            for (j in 0 until m.length()) when (val e = m[j]) {
                is VorbisComment -> if (e.key.equals("LYRICS", true) || e.key.equals("UNSYNCEDLYRICS", true)) embeddedLyrics.value = key to e.value
                is BinaryFrame -> if (e.id == "USLT") uslt(e.data)?.let { embeddedLyrics.value = key to it }
            }
        }
    }

    private fun uslt(d: ByteArray): String? = runCatching {
        val cs = when (d[0].toInt()) { 0 -> Charsets.ISO_8859_1; 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; else -> Charsets.UTF_8 }
        val wide = d[0].toInt() in 1..2; var i = 4
        while (i < d.size) { if (wide) { if (d[i].toInt() == 0 && d[i + 1].toInt() == 0) { i += 2; break }; i += 2 } else { if (d[i].toInt() == 0) { i++; break }; i++ } }
        String(d, i, d.size - i, cs).trim('\u0000', '\uFEFF', ' ').takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun failed(e: PlaybackException) {
        val t = current?.track ?: return
        val blocked = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<PlaybackBlocked>().firstOrNull()
        val network = blocked == null && e.errorCode in intArrayOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        when {
            network && !net.now.online -> {
                val next = _queue.value.withIndex().firstOrNull { it.index > player.currentMediaItemIndex && (it.value.track.isLocal || isOffline(it.value.track.key)) }
                if (next != null) { _messages.tryEmit("You're offline. Skipped to a downloaded song."); player.seekTo(next.index, 0); player.prepare() }
                else { resumeWhenOnline = true; _messages.tryEmit("You're offline. Playback resumes when you reconnect.") }
            }
            network && retries < 3 -> { val wait = 700L shl retries++; scope.launch { delay(wait); if (current?.track?.key == t.key) player.prepare() } }
            else -> {
                failedInRow++
                _messages.tryEmit(blocked?.message ?: "Couldn't play ${t.title}")
                if (player.hasNextMediaItem() && failedInRow < min(5, player.mediaItemCount)) { player.seekToNextMediaItem(); player.prepare() } else player.pause()
            }
        }
        sync()
    }

    // Autoplay -----------------------------------------------------------------------------------------

    private fun topUp() { if (settings.now.autoplay && _state.value.repeat == Repeat.OFF && player.mediaItemCount - player.currentMediaItemIndex <= 2) scope.launch { extend() } }

    private suspend fun extend(): Boolean {
        val seed = _queue.value.map { it.track }.filter { it.access == Access.FULL && it.source != Source.PODCAST }
        if (fetchingMore || seed.isEmpty() || current?.track?.access != Access.FULL || current?.track?.source == Source.PODCAST) return false
        fetchingMore = true
        return try {
            val add = runCatching { more(seed.takeLast(12), _queue.value.map { it.track.key }.toSet()) }.getOrDefault(emptyList())
            if (add.isEmpty()) false else { library.remember(add); val q = add.map { wrap(it, auto = true) }; original = original?.plus(q.map { it.uid }); player.addMediaItems(q.map(::item)); true }
        } finally { fetchingMore = false }
    }

    // Listening statistics, positions and persistence ------------------------------------------------------

    private suspend fun ticker() {
        var n = 0
        while (true) {
            delay(250)
            val now = SystemClock.elapsedRealtime(); val dt = if (lastTick == 0L) 0 else (now - lastTick).coerceAtMost(1000); lastTick = now
            val t = current?.track ?: continue
            if (player.isPlaying) {
                listened += dt
                val pos = player.currentPosition; val dur = player.duration
                if (dur != C.TIME_UNSET && dur > 0) maybeCrossfade(pos, dur)
                if (!counted && listened >= if (t.isLive) 60_000 else min(30_000L, (_state.value.durationMs / 2).coerceAtLeast(5_000))) { counted = true; val l = listened; listened = 0; playRow = scope.async(Dispatchers.IO) { library.recordPlay(t, l) } }
                if (++n % 40 == 0) { persist(); savePosition(t, pos); if (counted) credit(t) }
            }
            (_sleep.value as? Sleep.At)?.let { s ->
                val left = s.endsAt - now
                if (left <= 0) { cancelSleep(); player.pause(); _messages.tryEmit("Sleep timer finished") }
                else if (left < 12_000 && player.isPlaying) { sleepVolume = left / 12_000f; applyVolume() }
            }
        }
    }

    private var playRow: Deferred<Long>? = null

    /** Adds the time heard since the last call to the history entry of [t]. */
    private fun credit(t: Track) {
        val ms = listened; val row = playRow; listened = 0
        if (ms > 0 && row != null) scope.launch(Dispatchers.IO) { library.addListened(t.key, row.await(), ms) }
    }

    /** Called whenever a song stops being current, so time listened is never credited to the wrong one. */
    private fun flushListening(skipped: Boolean = false) {
        val t = current?.track ?: return; val pos = player.currentPosition
        if (counted) credit(t) else if (skipped && listened in 1..15_000 && settings.now.saveHistory) scope.launch(Dispatchers.IO) { library.dao.countSkip(t.key) }
        listened = 0; counted = false; playRow = null
        savePosition(t, if (skipped) pos else 0)
    }

    private fun savePosition(t: Track, pos: Long) { if (t.durationMs > 480_000 && t.access == Access.FULL) scope.launch(Dispatchers.IO) { library.dao.setPosition(t.key, pos) } }

    private var saveJob: Job? = null
    private fun persist() {
        if (!restored) return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(300)
            val q = _queue.value; val at = q.withIndex().associate { it.value.uid to it.index }
            val s = SavedQueue(q.map { it.track }, q.map { it.auto }, original?.mapNotNull { at[it] }, player.currentMediaItemIndex, player.currentPosition, _state.value.repeat, _state.value.context)
            withContext(Dispatchers.IO) { runCatching { val tmp = File(file.path + ".tmp"); tmp.writeText(AppJson.encodeToString(SavedQueue.serializer(), s)); tmp.renameTo(file) } }
        }
    }

    private var restored = false
    private val restoreGate = CompletableDeferred<Unit>()
    private suspend fun restore() {
        val s = withContext(Dispatchers.IO) { runCatching { AppJson.decodeFromString(SavedQueue.serializer(), file.readText()) }.getOrNull() }
        if (s != null && s.tracks.isNotEmpty() && player.mediaItemCount == 0) {
            val q = s.tracks.mapIndexed { i, t -> wrap(t, s.auto.getOrElse(i) { false }) }
            original = s.order?.mapNotNull { q.getOrNull(it)?.uid }
            _state.update { it.copy(shuffle = original != null, context = s.context) }
            player.setMediaItems(q.map(::item), s.index.coerceIn(q.indices), s.position); setRepeat(s.repeat)
            rebuild(); sync()
        }
        restored = true; restoreGate.complete(Unit)
    }
    /** For the media button / Bluetooth "resume" request after the process was killed. */
    suspend fun awaitRestore() = restoreGate.await()

    // Last in the class on purpose: these jobs start at once and need every field above to exist.
    init {
        focus(deck, true)
        scope.launch {
            settings.flow.collect { p ->
                listOfNotNull(deck, spare).forEach { d ->
                    d.dsp.set(p.eq); d.player.setPlaybackSpeed(p.speed); d.player.skipSilenceEnabled = p.skipSilence; d.player.setHandleAudioBecomingNoisy(p.pauseOnUnplug)
                }
                sources.evictor.maxBytes = p.streamCacheMb.toLong() shl 20
                _state.update { it.copy(speed = p.speed) }
            }
        }
        scope.launch {
            net.state.map { it.online }.distinctUntilChanged().collect { online ->
                if (online && resumeWhenOnline) { resumeWhenOnline = false; retries = 0; player.prepare(); player.play(); _messages.tryEmit("Back online") }
            }
        }
        scope.launch { ticker() }
        scope.launch { restore() }
    }
}
