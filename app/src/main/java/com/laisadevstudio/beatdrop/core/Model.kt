package com.laisadevstudio.beatdrop.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false; isLenient = true }

@Serializable
enum class Source(val label: String) {
    LOCAL("On this device"), AUDIUS("Audius"), ARCHIVE("Internet Archive"), PODCAST("Podcasts"),
    RADIO("SomaFM"), DEEZER("Deezer"), ITUNES("Apple Music charts"),
}

/** What the source actually allows us to play. */
@Serializable
enum class Access { FULL, PREVIEW, LIVE }

@Serializable
enum class Quality(val label: String, val detail: String, val maxKbps: Int) {
    LOW("Data saver", "Up to 96 kbps", 96),
    STANDARD("Standard", "Up to 192 kbps", 192),
    HIGH("High", "Best lossy version", 9999),
    LOSSLESS("Lossless", "FLAC or WAV where offered", 99999),
}

@Serializable
data class StreamVariant(val url: String, val format: String, val kbps: Int = 0, val size: Long = 0, val lossless: Boolean = false)

@Serializable
data class Track(
    val key: String,
    val title: String,
    val artist: String,
    val source: Source,
    val artistId: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val artwork: String? = null,
    val durationMs: Long = 0,
    val access: Access = Access.FULL,
    val genre: String? = null,
    val mood: String? = null,
    val bpm: Int = 0,
    val musicalKey: String? = null,
    val isrc: String? = null,
    val year: Int = 0,
    val trackNo: Int = 0,
    val explicit: Boolean = false,
    val license: String? = null,
    val webUrl: String? = null,
    val streams: List<StreamVariant> = emptyList(),
    val downloadUrl: String? = null,
    val popularity: Long = 0,
    val localUri: String? = null,
    val folder: String? = null,
    val sizeBytes: Long = 0,
    val videoUrl: String? = null,
    val description: String? = null,
) {
    val id get() = key.substringAfter(':')
    val isLocal get() = source == Source.LOCAL
    val isPreview get() = access == Access.PREVIEW
    val isLive get() = access == Access.LIVE
    /** The rights holder or the licence allows an offline copy. */
    val canDownload get() = !isLocal && access == Access.FULL && downloadUrl != null
}

@Serializable
enum class CollectionKind(val label: String) { ALBUM("Album"), SINGLE("Single"), PLAYLIST("Playlist"), PODCAST("Podcast"), MIX("Mix") }

/** The direction of the DJ energy curve. Unknown tempo metadata is never invented. */
@Serializable
enum class EnergyArc(val label: String) { WARM_UP("Warm up"), PEAK("Peak"), CHILL("Chill") }

@Serializable
data class Album(
    val id: String,
    val title: String,
    val artist: String,
    val source: Source,
    val artistId: String? = null,
    val artwork: String? = null,
    val year: Int = 0,
    val releaseDate: String? = null,
    val trackCount: Int = 0,
    val kind: CollectionKind = CollectionKind.ALBUM,
    val description: String? = null,
    val genre: String? = null,
    val license: String? = null,
    val webUrl: String? = null,
    val popularity: Long = 0,
    val tracks: List<Track> = emptyList(),
) {
    val isPreview get() = source == Source.DEEZER || source == Source.ITUNES
}

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val source: Source,
    val artwork: String? = null,
    val cover: String? = null,
    val bio: String? = null,
    val bioSource: String? = null,
    val fans: Long = 0,
    val webUrl: String? = null,
)

data class ArtistPage(
    val artist: Artist,
    val top: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val singles: List<Album> = emptyList(),
    val playlists: List<Album> = emptyList(),
    val related: List<Artist> = emptyList(),
)

@Serializable
data class LyricWord(val startMs: Long, val text: String)

@Serializable
data class LyricLine(val startMs: Long, val text: String, val endMs: Long = 0, val words: List<LyricWord> = emptyList())

@Serializable
data class Lyrics(
    val synced: Boolean,
    val lines: List<LyricLine>,
    val source: String,
    val instrumental: Boolean = false,
    val offsetMs: Long = 0,
    val translation: List<String> = emptyList(),
    val translationLang: String? = null,
) {
    val plain get() = lines.joinToString("\n") { it.text }
    val wordTimed get() = lines.any { it.words.isNotEmpty() }
}

/** Rules that build a smart playlist from library statistics. */
@Serializable
data class SmartRule(
    val kind: Kind,
    val value: String = "",
    val limit: Int = 100,
) {
    @Serializable enum class Kind(val label: String, val needsValue: Boolean = false) {
        FAVORITES("Favorites"), MOST_PLAYED("Most played"), RECENTLY_PLAYED("Recently played"), RECENTLY_ADDED("Recently added"),
        NEVER_PLAYED("Never played"), DOWNLOADED("Available offline"), GENRE("Genre contains", true), ARTIST("Artist contains", true),
        BPM_ABOVE("BPM at least", true), SHORT("Under 3 minutes"), LOSSLESS("Lossless files"),
    }
}

object Genres {
    val all = listOf(
        "Electronic", "Hip-Hop/Rap", "R&B/Soul", "Pop", "House", "Deep House", "Tech House", "Techno", "Lo-Fi", "Ambient",
        "Drum & Bass", "Dubstep", "Trap", "Rock", "Alternative", "Metal", "Punk", "Jazz", "Funk", "Reggae", "World", "Latin",
        "Classical", "Acoustic", "Folk", "Country", "Blues", "Soundtrack", "Experimental", "Trance", "Downtempo", "Disco",
    )
}

data class Mood(val name: String, val audius: String, val icon: String, val from: Long, val to: Long)

object Moods {
    val all = listOf(
        Mood("Energize", "Energizing", "lightning", 0xFFFF7A1A, 0xFFE0342B),
        Mood("Chill", "Peaceful", "leaf", 0xFF2FA58B, 0xFF17607A),
        Mood("Feel good", "Upbeat", "sun", 0xFFF4B52C, 0xFFE4672E),
        Mood("Focus", "Cool", "eye", 0xFF3D7BE0, 0xFF1F4596),
        Mood("Romance", "Romantic", "heart", 0xFFEB5C7B, 0xFF9C2550),
        Mood("Workout", "Aggressive", "barbell", 0xFFE2453C, 0xFF7A1E2B),
        Mood("Heartbreak", "Melancholy", "cloud-rain", 0xFF5E7C99, 0xFF2D4058),
        Mood("Late night", "Brooding", "moon", 0xFF37507A, 0xFF1A2440),
        Mood("Party", "Excited", "confetti", 0xFFEF5DA8, 0xFFE8542F),
        Mood("Confidence", "Empowering", "fire", 0xFFF08A24, 0xFFB23A1E),
    )
}
