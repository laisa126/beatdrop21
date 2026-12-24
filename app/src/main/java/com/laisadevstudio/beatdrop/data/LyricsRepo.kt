package com.laisadevstudio.beatdrop.data

import com.laisadevstudio.beatdrop.core.*
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.math.abs

object Lrc {
    private val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val word = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>([^<]*)")

    private fun ms(m: String, s: String, f: String): Long = m.toLong() * 60000 + s.toLong() * 1000 + if (f.isEmpty()) 0 else f.padEnd(3, '0').take(3).toLong()

    /** Parses LRC, including repeated stamps, [offset:] and word-level enhanced tags. Empty when nothing is timed. */
    fun parse(text: String): List<LyricLine> {
        val offset = Regex("\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val out = ArrayList<LyricLine>()
        text.lineSequence().forEach { raw ->
            val stamps = ArrayList<MatchResult>(); var at = 0; val line = raw.trim()
            while (true) { val m = stamp.matchAt(line, at) ?: break; stamps += m; at = m.range.last + 1 }
            if (stamps.isEmpty()) return@forEach
            val body = line.substring(at)
            val words = word.findAll(body).map { LyricWord(ms(it.groupValues[1], it.groupValues[2], it.groupValues[3]) - offset, it.groupValues[4]) }.filter { it.text.isNotBlank() }.toList()
            val clean = (if (words.isEmpty()) body else words.joinToString("") { it.text }).trim()
            stamps.forEach { s -> out += LyricLine((ms(s.groupValues[1], s.groupValues[2], s.groupValues[3]) - offset).coerceAtLeast(0), clean, words = if (stamps.size == 1) words else emptyList()) }
        }
        out.sortBy { it.startMs }
        return out.mapIndexed { i, l -> l.copy(endMs = out.getOrNull(i + 1)?.startMs ?: (l.startMs + 6000)) }
    }

    /** LRCLIB's "lyricsfile" YAML carries word timings. Only the fixed subset it emits is read. */
    fun parseLyricsFile(yaml: String): List<LyricLine> {
        fun unq(s: String) = s.trim(' ', '\r').let { v -> if (v.length >= 2 && v.first() == '\'' && v.last() == '\'') v.drop(1).dropLast(1).replace("''", "'") else if (v.length >= 2 && v.first() == '"' && v.last() == '"') v.drop(1).dropLast(1).replace("\\\"", "\"").replace("\\\\", "\\") else v }
        val out = ArrayList<LyricLine>(); var text: String? = null; var start = -1L; var end = 0L; var words = ArrayList<LyricWord>(); var w: String? = null
        fun flush() { text?.let { if (start >= 0) out += LyricLine(start, it.trim(), end, words) }; text = null; start = -1; end = 0; words = ArrayList(); w = null }
        var inLines = false
        for (l in yaml.lineSequence()) {
            if (l.startsWith("lines:")) { inLines = true; continue }
            if (!inLines) continue
            if (l.isNotEmpty() && l[0] != ' ' && l[0] != '-') { flush(); inLines = false; continue }
            when {
                l.startsWith("- text:") -> { flush(); text = unq(l.substringAfter("text:")) }
                l.startsWith("  start_ms:") -> start = l.substringAfter(':').trim().toLongOrNull() ?: -1
                l.startsWith("  end_ms:") -> end = l.substringAfter(':').trim().toLongOrNull() ?: 0
                l.startsWith("  - text:") -> w = unq(l.substringAfter("text:"))
                l.startsWith("    start_ms:") -> { val s = l.substringAfter(':').trim().toLongOrNull(); if (w != null && s != null) words.add(LyricWord(s, w!!)); w = null }
            }
        }
        flush()
        return out.mapIndexed { i, x -> if (x.endMs > x.startMs) x else x.copy(endMs = out.getOrNull(i + 1)?.startMs ?: (x.startMs + 6000)) }
    }

    fun format(l: Lyrics): String = if (!l.synced) l.plain else l.lines.joinToString("\n") { "[%02d:%02d.%02d]%s".format(java.util.Locale.ROOT, it.startMs / 60000, it.startMs / 1000 % 60, it.startMs % 1000 / 10, it.text) }
}

/** Keeps BeatDrop's order (own file first, then LRCLIB, then lyrics.ovh) and never labels plain text as synced. */
class LyricsRepo(private val http: Http, private val dao: Dao, private val settings: Settings) {

    /** Songs both services said they don't have, so opening the lyrics again answers at once. */
    private val missing = java.util.concurrent.ConcurrentHashMap<String, Long>()

    suspend fun cached(key: String): Lyrics? = dao.lyrics(key)?.let { runCatching { AppJson.decodeFromString(Lyrics.serializer(), it.json) }.getOrNull() }

    suspend fun save(key: String, l: Lyrics) = dao.save(LyricsRow(key, AppJson.encodeToString(Lyrics.serializer(), l), l.plain.fold(), System.currentTimeMillis()))

    suspend fun import(key: String, text: String): Lyrics {
        val timed = Lrc.parse(text)
        val l = if (timed.isNotEmpty()) Lyrics(true, timed, "Your file") else plain(text, "Your file")
        save(key, l); return l
    }

    fun plain(text: String, source: String) = Lyrics(false, text.trim().lines().map { LyricLine(0, it.trim()) }, source)

    /** Null means "none found"; network trouble is thrown so the UI can say which one it was. */
    suspend fun find(t: Track, embedded: String? = null, refresh: Boolean = false): Lyrics? = withContext(Dispatchers.IO) {
        if (!refresh) cached(t.key)?.let { return@withContext it }
        if (t.isLive || t.source == Source.PODCAST) return@withContext null
        embedded?.takeIf { it.isNotBlank() }?.let { e -> val timed = Lrc.parse(e); return@withContext (if (timed.isNotEmpty()) Lyrics(true, timed, "Embedded in file") else plain(e, "Embedded in file")).also { save(t.key, it) } }
        if (!settings.now.lyricOnline) return@withContext null
        if (!refresh && System.currentTimeMillis() - (missing[t.key] ?: 0) < 30 * 60_000) return@withContext null
        var failure: Exception? = null
        val found = try { lrclib(t) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; if ((e as? HttpError)?.code != 404) failure = e; null }
            ?: try { withTimeoutOrNull(5000) { ovh(t) } } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
        if (found == null) { failure?.let { throw it }; missing[t.key] = System.currentTimeMillis() }
        found?.also { save(t.key, it) }
    }

    private fun title(t: Track) = t.title.replace(Regex("\\s*[(\\[](feat|ft|with|official|remaster|prod)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").let { if (it.startsWith(t.artist + " - ", true)) it.drop(t.artist.length + 3) else it }.trim()

    private suspend fun lrclib(t: Track): Lyrics? {
        val title = title(t); val secs = t.durationMs / 1000
        if (t.album != null && secs > 0) {
            val exact = try { http.json(http.url("https://lrclib.net/api/get", "track_name" to title, "artist_name" to t.artist, "album_name" to t.album, "duration" to secs), 1440) } catch (e: HttpError) { if (e.code == 404) null else throw e }
            exact?.let(::convert)?.let { return it }
        }
        val list = AppJson.parseToJsonElement(http.text(http.url("https://lrclib.net/api/search", "track_name" to title, "artist_name" to t.artist), 1440)) as? JsonArray ?: return null
        val hits = list.map { it.jsonObject }.filter { Fuzzy.score(title, it.str("trackName").orEmpty()) > 0.6 && Fuzzy.score(t.artist, it.str("artistName").orEmpty()) > 0.5 }
        // Timings only line up when the recording has the same length.
        val same = hits.filter { secs == 0L || abs(it.long("duration") - secs) <= 3 }.sortedByDescending { it.str("syncedLyrics") != null }
        same.firstOrNull()?.let(::convert)?.let { return it }
        return hits.firstOrNull { it.str("plainLyrics") != null }?.str("plainLyrics")?.let { plain(it, "LRCLIB") }
    }

    private fun convert(o: JsonObject): Lyrics? {
        if (o.bool("instrumental")) return Lyrics(false, emptyList(), "LRCLIB", instrumental = true)
        o.str("lyricsfile")?.let { Lrc.parseLyricsFile(it) }?.takeIf { it.size > 1 && it.any { l -> l.words.isNotEmpty() } }?.let { return Lyrics(true, it, "LRCLIB") }
        o.str("syncedLyrics")?.let { Lrc.parse(it) }?.takeIf { it.isNotEmpty() }?.let { return Lyrics(true, it, "LRCLIB") }
        return o.str("plainLyrics")?.let { plain(it, "LRCLIB") }
    }

    private suspend fun ovh(t: Track): Lyrics? {
        val u = "https://api.lyrics.ovh/v1".toHttpUrl().newBuilder().addPathSegment(t.artist).addPathSegment(title(t)).build().toString()
        return http.json(u, 1440).str("lyrics")?.let { plain(it.substringAfter("\r\n"), "lyrics.ovh") }
    }

    /** Line-by-line machine translation through MyMemory's public endpoint (free daily quota, no account). */
    suspend fun translate(key: String, l: Lyrics, lang: String): Lyrics {
        val unique = l.lines.map { it.text }.filter { it.any(Char::isLetter) }.distinct()
        val map = HashMap<String, String>()
        val batches = ArrayList<MutableList<String>>()
        unique.forEach { s -> val b = batches.lastOrNull(); if (b == null || b.sumOf { it.toByteArray().size + 1 } + s.toByteArray().size > 440) batches += mutableListOf(s) else b += s }
        for (b in batches) {
            val r = http.json(http.url("https://api.mymemory.translated.net/get", "q" to b.joinToString("\n"), "langpair" to "Autodetect|$lang"), 10080)
            val text = r.obj("responseData")?.str("translatedText").orEmpty()
            if (r.int("responseStatus") != 200 || text.startsWith("MYMEMORY WARNING")) throw java.io.IOException(if ("USED ALL" in text || r.int("responseStatus") == 429) "Today's free translation quota is used up. Try again tomorrow." else "The translation service could not translate these lyrics.")
            val parts = text.split("\n")
            if (parts.size == b.size) b.forEachIndexed { i, s -> map[s] = parts[i].trim() } else map[b.first()] = text.replace('\n', ' ')
        }
        return l.copy(translation = l.lines.map { map[it.text].orEmpty() }, translationLang = lang).also { save(key, it) }
    }
}
