package com.laisadevstudio.beatdrop.data

import android.content.Context
import com.laisadevstudio.beatdrop.core.AppJson
import com.laisadevstudio.beatdrop.core.EnergyArc
import com.laisadevstudio.beatdrop.core.Quality
import com.laisadevstudio.beatdrop.core.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark"), AMOLED("AMOLED") }
@Serializable enum class Backdrop(val label: String) { ARTWORK("Current artwork"), ACCENT("Accent glow"), PLAIN("Plain"), IMAGE("Your photo") }
@Serializable enum class SortKey(val label: String) { TITLE("Title"), ARTIST("Artist"), ALBUM("Album"), ADDED("Date added"), PLAYED("Last played"), PLAYS("Play count"), DURATION("Duration"), YEAR("Year"), SIZE("File size") }

@Serializable data class SortSpec(val key: SortKey = SortKey.ADDED, val asc: Boolean = false)

@Serializable
data class EqPrefs(
    val enabled: Boolean = false,
    val preset: String = "Flat",
    val bands: List<Float> = List(10) { 0f },
    val bass: Float = 0f,
    val width: Float = 0f,
    val balance: Float = 0f,
    val loudness: Float = 0f,
    val custom: Map<String, List<Float>> = emptyMap(),
)

@Serializable
data class Prefs(
    val onboarded: Boolean = false,
    // Appearance
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accent: Long = 0xFFFF4F3A,
    val dynamicColor: Boolean = true,
    val backdrop: Backdrop = Backdrop.PLAIN,
    val backdropImage: String? = null,
    val glass: Float = 0.7f,
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false,
    val haptics: Boolean = true,
    // Playback
    val crossfadeSec: Int = 0,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val autoplay: Boolean = true,
    val pauseOnUnplug: Boolean = true,
    val fadeOnPause: Boolean = true,
    // DJ mode: these only affect playback while the DJ page is open.
    val djAutoMix: Boolean = true,
    val djBeatSync: Boolean = true,
    val djSmartQueue: Boolean = false,
    val djCrossfadeSec: Int = 8,
    val djEnergyArc: EnergyArc = EnergyArc.PEAK,
    val djMinimumPlayMs: Long = 120_000L,
    // Keep catalogue browsing, but never queue a 30 second preview when full songs are requested.
    val stripPreviews: Boolean = true,
    // Streaming
    val sources: Set<Source> = setOf(Source.AUDIUS, Source.ARCHIVE, Source.PODCAST, Source.RADIO, Source.DEEZER, Source.ITUNES),
    val wifiQuality: Quality = Quality.HIGH,
    val cellQuality: Quality = Quality.STANDARD,
    val cellStreaming: Boolean = true,
    val streamCacheMb: Int = 512,
    val country: String = "",
    // Downloads
    val downloadWifiOnly: Boolean = false,
    val downloadQuality: Quality = Quality.HIGH,
    val parallelDownloads: Int = 2,
    // Library
    val minSeconds: Int = 20,
    val excludedFolders: Set<String> = emptySet(),
    val scanOnStart: Boolean = true,
    val grid: Boolean = false,
    val sorts: Map<String, SortSpec> = emptyMap(),
    val genres: Set<String> = emptySet(),
    // Lyrics
    val lyricScale: Float = 1f,
    val lyricLang: String = "en",
    val lyricOnline: Boolean = true,
    val onlineCovers: Boolean = true,
    val lyricWords: Boolean = true,
    val keepScreenOn: Boolean = true,
    // Privacy
    val saveHistory: Boolean = true,
    val saveSearches: Boolean = true,
    val eq: EqPrefs = EqPrefs(),
)

class Settings(context: Context) {
    private val sp = context.getSharedPreferences("beatdrop", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(
        sp.getString("prefs", null)?.let { runCatching { AppJson.decodeFromString<Prefs>(it) }.getOrNull() } ?: Prefs()
    )
    val flow: StateFlow<Prefs> = _flow.asStateFlow()
    val now get() = _flow.value

    @Synchronized fun update(f: (Prefs) -> Prefs) {
        val next = f(_flow.value)
        if (next == _flow.value) return
        _flow.value = next
        sp.edit().putString("prefs", AppJson.encodeToString(Prefs.serializer(), next)).apply()
    }
}
