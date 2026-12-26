package com.laisadevstudio.beatdrop.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.BuildConfig
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.data.*
import com.laisadevstudio.beatdrop.playback.Eq
import com.laisadevstudio.beatdrop.ui.*
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) { if (title != null) T(title, Type.sub.copy(fontWeight = Type.head.fontWeight), Bd.colors.text2, Modifier.padding(start = 6.dp, bottom = 8.dp)); Column(Modifier.fillMaxWidth().frost(), content = content) }

@Composable
fun Row1(title: String, sub: String? = null, icon: Int? = null, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Bd.colors; val fg = if (danger) c.danger else c.text
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).tap(0.985f, enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { if (icon != null) { Ic(icon, 21.dp, if (danger) c.danger else c.accent); Spacer(Modifier.width(14.dp)) }; Column(Modifier.weight(1f)) { T(title, Type.body, if (enabled) fg else c.text3); if (sub != null) T(sub, Type.sub, c.text2) }; if (!danger) Ic(R.drawable.ic_caret_right, 15.dp, c.text3) }
}

@Composable
private fun Toggle(title: String, sub: String?, on: Boolean, f: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(end = 14.dp)) { T(title); if (sub != null) T(sub, Type.sub, Bd.colors.text2) }; Switch(on, title, f) }

@Composable
private fun Choice(title: String, sub: String?, options: List<String>, at: Int, f: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) { T(title, modifier = Modifier.padding(horizontal = 16.dp)); if (sub != null) T(sub, Type.sub, Bd.colors.text2, Modifier.padding(horizontal = 16.dp)); FlowRow(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { options.forEachIndexed { i, o -> Chip(o, i == at) { f(i) } } } }

@Composable
private fun Range(title: String, value: Float, text: String, f: (Float) -> Unit) { var live by remember { mutableStateOf<Float?>(null) }; Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { Row { T(title, modifier = Modifier.weight(1f)); T(text, Type.sub, Bd.colors.text2) }; Slider(live ?: value, Modifier.fillMaxWidth(), title, color = Bd.colors.accent, rest = 5.dp, thumb = true, valueText = text, onDrag = { live = it; f(it) }) { f(it); live = null } } }

@Composable
fun SettingsScreen() {
    val app = LocalApp.current; val p = LocalPrefs.current
    Page("Settings", back = false) {
        item { Group { Row1("Appearance", "${p.theme.label}, ${p.backdrop.label.lowercase()}", R.drawable.ic_palette) { app.go("settings/look") }; Row1("Playback", if (p.crossfadeSec > 0) "Crossfade ${p.crossfadeSec} s" else "Gapless", R.drawable.ic_play_circle) { app.go("settings/playback") }; Row1("Equalizer", if (p.eq.enabled) p.eq.preset else "Off", R.drawable.ic_sliders_horizontal) { app.go("equalizer") }; Row1("Music sources", "${p.sources.size} of 6 on", R.drawable.ic_globe) { app.go("settings/sources") }; Row1("Streaming", "Wi-Fi ${p.wifiQuality.label.lowercase()}, mobile ${if (p.cellStreaming) p.cellQuality.label.lowercase() else "off"}", R.drawable.ic_broadcast) { app.go("settings/streaming") } } }
        item { Group { Row1("Downloads", if (p.downloadWifiOnly) "Wi-Fi only" else "Any connection", R.drawable.ic_arrow_circle_down) { app.go("settings/downloads") }; Row1("Library and folders", "Scan, exclusions", R.drawable.ic_folder) { app.go("settings/library") }; Row1("Lyrics", if (p.lyricOnline) "LRCLIB, lyrics.ovh" else "Files only", R.drawable.ic_quotes) { app.go("settings/lyrics") }; Row1("Storage", null, R.drawable.ic_hard_drive) { app.go("storage") } } }
        item { Group { Row1("Listening history", null, R.drawable.ic_clock_counter_clockwise) { app.go("history") }; Row1("Statistics", null, R.drawable.ic_chart_bar) { app.go("stats") }; Row1("Privacy", null, R.drawable.ic_shield_check) { app.go("settings/privacy") }; Row1("Backup and restore", null, R.drawable.ic_database) { app.go("settings/backup") }; Row1("About BeatDrop", "Version ${BuildConfig.VERSION_NAME}", R.drawable.ic_info) { app.go("settings/about") } } }
    }
}

val accentNames = listOf("Coral", "Orange", "Gold", "Green", "Teal", "Blue", "Pink", "Gray")
val accents = listOf(0xFFFF4F3A, 0xFFF08A24, 0xFFE2B007, 0xFF2FAE66, 0xFF14A3A8, 0xFF2F7DF0, 0xFFE8457A, 0xFF8A8F98)

@Composable
fun SettingsPage(name: String) {
    val app = LocalApp.current; val g = app.g; val p = LocalPrefs.current; val c = Bd.colors; val context = LocalContext.current
    fun set(f: (Prefs) -> Prefs) = g.settings.update(f)
    when (name) {
        "look" -> {
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) app.scope.launch { copyImage(app, uri, "backdrop")?.let { path -> set { it.copy(backdrop = Backdrop.IMAGE, backdropImage = path) } } ?: app.say("Couldn't read that picture") } }
            Page("Appearance") {
                item { Group("Theme") { Choice("Mode", null, ThemeMode.entries.map { it.label }, p.theme.ordinal) { i -> set { it.copy(theme = ThemeMode.entries[i]) } }; Toggle("Colors from artwork", "The accent follows the song that is playing", p.dynamicColor) { v -> set { it.copy(dynamicColor = v) } }
                    Column(Modifier.padding(16.dp)) { T("Accent color"); if (p.dynamicColor) T("Used when nothing is playing", Type.sub, c.text2); FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(12.dp)) { accents.forEach { x -> Box(Modifier.size(42.dp).tap(0.85f, label = "Accent color") { set { it.copy(accent = x) } }.semantics { selected = p.accent == x; contentDescription = accentNames[accents.indexOf(x)] }.clip(CircleShape).background(Color(x)).then(if (p.accent == x) Modifier.border(3.dp, c.text, CircleShape) else Modifier)) } } } } }
                item { Group("Background") { Choice("Behind every page", null, Backdrop.entries.map { it.label }, p.backdrop.ordinal) { i -> if (Backdrop.entries[i] == Backdrop.IMAGE) pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) else set { it.copy(backdrop = Backdrop.entries[i]) } } } }
                item { Group("Liquid glass") { Range("Clarity", p.glass, "${(p.glass * 100).roundToInt()}%") { v -> set { it.copy(glass = v) } }; Toggle("Reduce transparency", "Solid bars and menus", p.reduceTransparency) { v -> set { it.copy(reduceTransparency = v) } }; Toggle("Reduce motion", "Android's own animation setting is followed too", p.reduceMotion) { v -> set { it.copy(reduceMotion = v) } }; Toggle("Haptics", "Uses Android's vibration settings", p.haptics) { v -> set { it.copy(haptics = v) } } } }
            }
        }
        "playback" -> Page("Playback") {
            item { Group("Between songs") { Range("Crossfade", p.crossfadeSec / 12f, if (p.crossfadeSec == 0) "Off, gapless" else "${p.crossfadeSec} seconds") { v -> set { it.copy(crossfadeSec = (v * 12).roundToInt()) } }; T("Songs that follow each other on one album always play gapless.", Type.sub, c.text2, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)); Toggle("Autoplay", "Similar songs continue when the queue ends", p.autoplay) { v -> set { it.copy(autoplay = v) } }; Toggle("Full songs only", "Skip 30 second previews when playing or queueing", p.stripPreviews) { v -> set { it.copy(stripPreviews = v) } }; Toggle("DJ Auto Mix", "Use compatible overlaps while the DJ page is open", p.djAutoMix) { v -> set { it.copy(djAutoMix = v) } } } }
            item { Group { Choice("Speed", null, listOf("0.75x", "1x", "1.25x", "1.5x", "2x"), listOf(0.75f, 1f, 1.25f, 1.5f, 2f).indexOf(p.speed)) { i -> set { it.copy(speed = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)[i]) } }; Toggle("Skip silence", "Useful for podcasts", p.skipSilence) { v -> set { it.copy(skipSilence = v) } }; Toggle("Fade on pause", null, p.fadeOnPause) { v -> set { it.copy(fadeOnPause = v) } }; Toggle("Pause when unplugged", "Stops when headphones or Bluetooth disconnect", p.pauseOnUnplug) { v -> set { it.copy(pauseOnUnplug = v) } } } }
        }
        "sources" -> Page("Music sources") {
            item { T("BeatDrop only plays what each source openly provides. Mainstream songs are offered as previews, because full versions need a licensed subscription service.", Type.body, c.text2, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) }
            item { Group { g.catalog.providers.forEach { x -> Toggle(x.source.label + when (x.access) { Access.FULL -> ""; Access.PREVIEW -> " (previews)"; Access.LIVE -> " (live)" }, x.about, x.source in p.sources) { v -> set { it.copy(sources = if (v) it.sources + x.source else it.sources - x.source) }; app.scope.launch { g.catalog.refresh(true) } } } } }
            item { var text by remember { mutableStateOf(p.country) }; Group("Chart country") { Column(Modifier.padding(16.dp)) { T("Charts for ${Locale("", g.catalog.country.uppercase()).displayCountry}. Leave empty to follow your phone.", Type.sub, c.text2, Modifier.padding(bottom = 10.dp)); Field(text, "Two letters, for example KE") { v -> text = v.filter { it.isLetter() }.take(2).uppercase(); if (text.length != 1 && (text.isEmpty() || text in Locale.getISOCountries())) { set { it.copy(country = text) }; app.scope.launch { g.catalog.refresh(true) } } } } } }
        }
        "streaming" -> Page("Streaming") { item { Group("Quality") { val l = Quality.entries.map { it.label }; Choice("On Wi-Fi", p.wifiQuality.detail, l, p.wifiQuality.ordinal) { i -> set { it.copy(wifiQuality = Quality.entries[i]) } }; Choice("On mobile data", p.cellQuality.detail, l, p.cellQuality.ordinal) { i -> set { it.copy(cellQuality = Quality.entries[i]) } }; T("Internet Archive and SomaFM offer several qualities. Audius streams one 320 kbps version, and previews have a fixed quality.", Type.sub, c.text2, Modifier.padding(16.dp)); Toggle("Stream on mobile data", null, p.cellStreaming) { v -> set { it.copy(cellStreaming = v) } } } }; item { Group { Row1("Streaming cache", "Up to ${if (p.streamCacheMb < 1024) "${p.streamCacheMb} MB" else "${p.streamCacheMb / 1024} GB"}", R.drawable.ic_hard_drive) { app.go("storage") } } } }
        "downloads" -> Page("Download settings") { item { Group { Toggle("Wi-Fi only", "Pauses on mobile data and continues on Wi-Fi", p.downloadWifiOnly) { v -> set { it.copy(downloadWifiOnly = v) } }; Choice("Quality", p.downloadQuality.detail, Quality.entries.map { it.label }, p.downloadQuality.ordinal) { i -> set { it.copy(downloadQuality = Quality.entries[i]) } }; T("Applies to the Internet Archive. Audius provides the artist's original file, and podcasts have one version.", Type.sub, c.text2, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)); Choice("At the same time", null, listOf("1", "2", "3", "4"), p.parallelDownloads - 1) { i -> set { it.copy(parallelDownloads = i + 1) } } } } }
        "library" -> {
            val scan by g.scanner.status.collectAsStateWithLifecycle(); val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) g.scanner.scan() else app.say("Access wasn't granted") }
            Page("Library and folders") {
                item { Group("This device") { Row1(if (scan.running) "Scanning ${scan.done} of ${scan.total}" else "Scan now", scan.error ?: if (scan.at > 0) "${plural(scan.found, "song")}, ${plural(scan.duplicates, "duplicate")} hidden" else "MP3, FLAC, AAC, M4A, WAV, OGG and OPUS", R.drawable.ic_arrows_clockwise, enabled = !scan.running) { if (g.scanner.allowed) g.scanner.scan() else permit.launch(g.scanner.permission) }; Toggle("Scan automatically", "At start and when files change", p.scanOnStart) { v -> set { it.copy(scanOnStart = v) } }; Choice("Ignore clips shorter than", null, listOf("Off", "20 s", "30 s", "60 s"), listOf(0, 20, 30, 60).indexOf(p.minSeconds)) { i -> set { it.copy(minSeconds = listOf(0, 20, 30, 60)[i]) }; g.scanner.scan() }; Toggle("Find missing covers online", "Looks up artist and title on Deezer for files without a cover", p.onlineCovers) { v -> set { it.copy(onlineCovers = v) } } } }
                val all = (scan.folders.keys + p.excludedFolders).distinct().sorted()
                if (all.isNotEmpty()) item { Group("Folders to include") { all.forEach { f -> Toggle(f.substringAfterLast('/'), "${scan.folders[f] ?: 0} files in ${f.removePrefix("/storage/emulated/0/")}", f !in p.excludedFolders) { v -> set { it.copy(excludedFolders = if (v) it.excludedFolders - f else it.excludedFolders + f) }; g.scanner.scan() } } } }
            }
        }
        "lyrics" -> Page("Lyrics") { item { Group { Toggle("Find lyrics online", "Sends title, artist and length to LRCLIB and lyrics.ovh", p.lyricOnline) { v -> set { it.copy(lyricOnline = v) } }; Toggle("Highlight word by word", "When the lyrics have word timing", p.lyricWords) { v -> set { it.copy(lyricWords = v) } }; Toggle("Keep the screen on", "While lyrics are open", p.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }; Range("Text size", (p.lyricScale - 0.8f) / 0.7f, "${(p.lyricScale * 100).roundToInt()}%") { v -> set { it.copy(lyricScale = 0.8f + v * 0.7f) } } } } }
        "privacy" -> Page("Privacy") { item { T("BeatDrop has no account, no ads and no analytics. Your library, history and statistics stay on this phone. Sources only receive the searches and songs you ask for.", Type.body, c.text2, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) }
            item { Group { Toggle("Save listening history", "Powers statistics and recommendations", p.saveHistory) { v -> set { it.copy(saveHistory = v) } }; Toggle("Save searches", null, p.saveSearches) { v -> set { it.copy(saveSearches = v) } } } }
            item { Group { Row1("Clear listening history", "Also resets play counts and statistics", R.drawable.ic_trash, danger = true) { ask(app, "Clear listening history?", "Play counts, statistics and recommendations start over. Favorites and playlists stay.", "Clear") { app.scope.launch { g.library.clearHistory(); app.say("History cleared") } } }; Row1("Clear searches", null, R.drawable.ic_trash, danger = true) { app.scope.launch { g.library.dao.clearSearches(); app.say("Searches cleared") } } } } }
        "backup" -> {
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) app.scope.launch { runCatching { g.backup.export(uri) }.onSuccess { app.say("Backed up ${plural(it, "song")} and all playlists") }.onFailure { app.say(friendly(it)) } } }
            val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.scope.launch { runCatching { g.backup.restore(g.backup.read(uri)) }.onSuccess { app.say(it) }.onFailure { app.say(friendly(it)) } } }
            Page("Backup and restore") { item { T("A backup is one file with your playlists, favorites, history, follows and settings. Audio files aren't included. Keep it anywhere you like.", Type.body, c.text2, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) }; item { Group { Row1("Create a backup", null, R.drawable.ic_file_arrow_up) { save.launch("BeatDrop-${java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.json") }; Row1("Restore from a file", "Adds to what you already have", R.drawable.ic_file_arrow_down) { open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) } } } }
        }
        else -> Page("About BeatDrop") {
            item { Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFFFF4F3A)), Alignment.Center) { Ic(R.drawable.ic_mark, 52.dp, Color.White) }; T("BeatDrop", Type.title, modifier = Modifier.padding(top = 14.dp)); T("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", Type.sub, c.text2) } }
            item { Group { Row1("Open source licences", null, R.drawable.ic_file_text) { app.go("licenses") }; Row1("App permissions", "Audio files and notifications", R.drawable.ic_shield_check) { context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; Row1("Show the introduction again", null, R.drawable.ic_sparkle) { set { it.copy(onboarded = false) } } } }
            item { Group("Music and data") { g.catalog.providers.forEach { x -> Row1(x.source.label, x.about) { app.browse(when (x.source) { Source.AUDIUS -> "https://audius.co"; Source.ARCHIVE -> "https://archive.org/details/netlabels"; Source.DEEZER -> "https://www.deezer.com"; Source.RADIO -> "https://somafm.com"; else -> "https://music.apple.com" }) } }; Row1("Lyrics", "LRCLIB and lyrics.ovh") { app.browse("https://lrclib.net") }; Row1("Artist biographies", "Wikipedia, CC BY-SA") { app.browse("https://www.wikipedia.org") }; Row1("Lyric translation", "MyMemory") { app.browse("https://mymemory.translated.net") } } }
        }
    }
}

@Composable
fun EqualizerScreen() {
    val app = LocalApp.current; val g = app.g; val p = LocalPrefs.current.eq; val c = Bd.colors; val buzz = rememberHaptics()
    fun set(f: (EqPrefs) -> EqPrefs) = g.settings.update { it.copy(eq = f(it.eq)) }
    val names = Eq.presets.keys.toList() + p.custom.keys; val pct = { v: Float -> "${(v * 100).roundToInt()}%" }
    Page("Equalizer", actions = { Switch(p.enabled, "Equalizer") { v -> set { it.copy(enabled = v) } } }) {
        item { Chips(names, names.indexOf(p.preset)) { i -> buzz(Buzz.TICK); set { it.copy(preset = names[i], bands = Eq.presets[names[i]] ?: it.custom.getValue(names[i]), enabled = true) } } }
        item { Column(Modifier.padding(20.dp).fillMaxWidth().frost(RoundedCornerShape(24.dp)).padding(vertical = 16.dp, horizontal = 8.dp)) {
            Row(Modifier.fillMaxWidth().height(230.dp)) { p.bands.forEachIndexed { i, v -> Band(Eq.labels[i], v, p.enabled, Modifier.weight(1f)) { x -> set { it.copy(bands = it.bands.toMutableList().apply { this[i] = x }, preset = "Custom", enabled = true) } } } }
            T("10 bands, 12 dB each way. Processed inside BeatDrop, so it sounds the same on every phone.", Type.cap, c.text3, Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp))
        } }
        item { Group { Range("Bass boost", p.bass, pct(p.bass)) { v -> set { it.copy(bass = v, enabled = true) } }; Range("Virtualizer", p.width, pct(p.width)) { v -> set { it.copy(width = v, enabled = true) } }; Range("Balance", (p.balance + 1) / 2, if (kotlin.math.abs(p.balance) < 0.03f) "Center" else if (p.balance < 0) "Left ${pct(-p.balance)}" else "Right ${pct(p.balance)}") { v -> val b = v * 2 - 1; set { it.copy(balance = if (kotlin.math.abs(b) < 0.04f) 0f else b, enabled = true) } }; Range("Loudness", p.loudness, "+${(p.loudness * 10).roundToInt()} dB") { v -> set { it.copy(loudness = v, enabled = true) } } } }
        item { Group { Row1("Save as a preset", null, R.drawable.ic_plus_circle) { app.sheet { var n by remember { mutableStateOf("") }; SheetTitle("Save preset"); Field(n, "Preset name", Modifier.padding(horizontal = 24.dp)) { n = it.take(24) }; Btn("Save", modifier = Modifier.fillMaxWidth().padding(24.dp), enabled = n.isNotBlank() && n !in Eq.presets) { set { it.copy(custom = it.custom + (n.trim() to it.bands), preset = n.trim()) }; app.closeSheet() } } }; if (p.preset in p.custom) Row1("Delete ${p.preset}", null, R.drawable.ic_trash, danger = true) { set { it.copy(custom = it.custom - it.preset, preset = "Flat", bands = Eq.presets.getValue("Flat")) } }; Row1("Reset", "Flat, with all effects off", R.drawable.ic_arrow_counter_clockwise) { set { EqPrefs(enabled = it.enabled, custom = it.custom) }; app.say("Equalizer reset") } } }
    }
}

@Composable
private fun Band(label: String, v: Float, on: Boolean, modifier: Modifier, f: (Float) -> Unit) {
    val c = Bd.colors; val cb by rememberUpdatedState(f); val cur by rememberUpdatedState(v); val shown by androidx.compose.animation.core.animateFloatAsState(v, Motion.soft(Bd.still), label = "band")
    Column(modifier.fillMaxHeight().semantics { contentDescriptionOf("$label hertz"); progress(v, cb) }, horizontalAlignment = Alignment.CenterHorizontally) {
        T(if (v == 0f) "0" else "%+.0f".format(Locale.ROOT, v), fixed(Type.cap, 11.dp), c.text2, lines = 1)
        androidx.compose.foundation.Canvas(Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp).bandDrag({ cur }) { cb(it) }) { val w = 6.dp.toPx(); val x = size.width / 2; val r = androidx.compose.ui.geometry.CornerRadius(w / 2); drawRoundRect(c.fill, androidx.compose.ui.geometry.Offset(x - w / 2, 0f), androidx.compose.ui.geometry.Size(w, size.height), r); val mid = size.height / 2; val y = mid - shown / 12f * mid; drawRoundRect(if (on) c.accent else c.text3, androidx.compose.ui.geometry.Offset(x - w / 2, minOf(mid, y)), androidx.compose.ui.geometry.Size(w, kotlin.math.abs(mid - y).coerceAtLeast(1f)), r); drawCircle(if (on) c.text else c.text3, 9.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y.coerceIn(9.dp.toPx(), size.height - 9.dp.toPx()))) }
        T(label, fixed(Type.cap, 11.dp), c.text2, lines = 1)
    }
}

@Composable
fun HistoryScreen() {
    val app = LocalApp.current; val g = app.g; val c = Bd.colors; val l by remember { g.library.dao.history(400) }.collectAsStateWithLifecycle(emptyList()); val day = remember { DateFormat.getDateInstance(DateFormat.FULL) }; val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }; val today = day.format(Date()); val yesterday = day.format(Date(System.currentTimeMillis() - 86_400_000))
    Page("History", actions = { if (l.isNotEmpty()) GlassIcon(R.drawable.ic_trash, "Clear history") { ask(app, "Clear listening history?", "Play counts and statistics start over too.", "Clear") { app.scope.launch { g.library.clearHistory() } } } }) {
        if (l.isEmpty()) item { Empty(R.drawable.ic_clock_counter_clockwise, "No history yet", if (LocalPrefs.current.saveHistory) "Songs appear here after about 30 seconds of listening." else "Listening history is switched off in Privacy.") }
        l.groupBy { day.format(Date(it.at)) }.forEach { (d, plays) -> item("h$d") { Section(when (d) { today -> "Today"; yesterday -> "Yesterday"; else -> d }) }; items(plays, { it.playId }) { e -> SwipeAway({ app.scope.launch { g.library.dao.deletePlay(e.playId) } }) { TrackRow(e.row.track, Modifier.animateItem(), detail = "${e.row.artist}, ${time.format(Date(e.at))}") { app.play(listOf(e.row.track), 0, "History") } } } }
    }
}

@Composable
fun StatsScreen() {
    val app = LocalApp.current; val c = Bd.colors; var days by remember { mutableIntStateOf(7) }; val total by remember { app.library.dao.playTotal() }.collectAsStateWithLifecycle(0); val s by produceState<Library.Stats?>(null, days, total) { value = app.library.stats(days) }; val x = s
    Page("Statistics") {
        item { Chips(listOf("7 days", "30 days", "Year", "All time"), listOf(7, 30, 365, 0).indexOf(days), Modifier.padding(bottom = 14.dp)) { days = listOf(7, 30, 365, 0)[it] } }
        if (x != null && x.plays == 0) { item { Empty(R.drawable.ic_chart_bar, "Nothing to count yet", "Play a few songs and your listening shows up here.") }; return@Page }
        if (x == null) return@Page
        item { Row(Modifier.padding(horizontal = 20.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) { listOf((if (x.minutes >= 60) "%.1f".format(Locale.ROOT, x.minutes / 60f) else "${x.minutes}") to (if (x.minutes >= 60) "hours" else "minutes"), "${x.plays}" to "plays", "${x.streak}" to "day streak").forEach { (n, l) -> Column(Modifier.weight(1f).fillMaxHeight().frost().padding(horizontal = 12.dp, vertical = 14.dp)) { T(n, Type.hero.copy(fontSize = Type.title.fontSize * 1.25f), lines = 1); T(l, fixed(Type.sub, 13.dp), c.text2, lines = 1) } } } }
        item { Section("This week", "Minutes per day"); Bars(x.byDay.map { it.first }, x.byDay.map { it.second.toFloat() }) }
        item { Section("When you listen"); Bars(x.byHour.indices.map { if (it % 6 == 0) "$it:00" else "" }, x.byHour.map { it.toFloat() }) }
        if (x.artists.isNotEmpty()) { item { Section("Top artists") }; items(x.artists) { a -> Meter(a.name, a.n, x.artists[0].n) } }
        if (x.genres.isNotEmpty()) { item { Section("Top genres") }; items(x.genres) { a -> Meter(a.name, a.n, x.genres[0].n) } }
        if (x.tracks.isNotEmpty()) { item { Section("Top songs") }; val l = x.tracks.map { it.first }; items(x.tracks.size) { i -> TrackRow(l[i], detail = "${l[i].artist}, ${plural(x.tracks[i].second.toInt(), "play")}") { app.play(l, i, "Top songs") } } }
    }
}

@Composable private fun Meter(n: String, v: Long, max: Long) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { T(n, lines = 1); Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(Bd.colors.line)) { Box(Modifier.fillMaxHeight().fillMaxWidth(v.toFloat() / max.coerceAtLeast(1)).clip(CircleShape).background(Bd.colors.accent)) } }; T("$v", Type.head, Bd.colors.text2, Modifier.padding(start = 16.dp)) }

@Composable
private fun Bars(labels: List<String>, v: List<Float>) { val c = Bd.colors; val max = v.maxOrNull()?.coerceAtLeast(1f) ?: 1f; Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().frost().padding(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 12.dp).height(130.dp), Arrangement.spacedBy(if (v.size > 10) 3.dp else 10.dp), Alignment.Bottom) { v.forEachIndexed { i, x -> Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Bottom, Alignment.CenterHorizontally) { if (v.size <= 10) T("${x.roundToInt()}", Type.cap, c.text2); Spacer(Modifier.height(4.dp)); Box(Modifier.fillMaxWidth().fillMaxHeight(0.02f + 0.72f * x / max).clip(RoundedCornerShape(5.dp)).background(if (x == max && x > 0) c.accent else c.text3.copy(alpha = 0.45f))); Box(Modifier.height(22.dp), Alignment.BottomCenter) { if (labels[i].isNotEmpty()) androidx.compose.material3.Text(labels[i], color = c.text2, style = Type.cap, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible) } } } } }

@Composable
fun LicensesScreen() {
    val app = LocalApp.current; val apache = "Apache License 2.0"
    Page("Licences") { items(listOf("BeatDrop (original project)" to "MIT License, Copyright laisadevstudios", "Jetpack Compose, Room, Lifecycle, Navigation, Palette" to "$apache, The Android Open Source Project", "Media3 ExoPlayer" to "$apache, The Android Open Source Project", "Kotlin, coroutines, serialization" to "$apache, JetBrains", "OkHttp, Okio" to "$apache, Square", "Coil" to "$apache, Coil Contributors", "Guava" to "$apache, Google", "Phosphor Icons" to "MIT License, Copyright Phosphor Icons", "Inter typeface" to "SIL Open Font License 1.1, The Inter Project Authors")) { (n, l) -> Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) { T(n, Type.head); T(l, Type.sub, Bd.colors.text2) } }; item { Group { Row1("Apache License 2.0") { app.browse("https://www.apache.org/licenses/LICENSE-2.0") }; Row1("MIT License") { app.browse("https://opensource.org/license/mit") }; Row1("SIL Open Font License") { app.browse("https://openfontlicense.org") } } } }
}
