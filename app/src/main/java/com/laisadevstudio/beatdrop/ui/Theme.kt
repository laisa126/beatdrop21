package com.laisadevstudio.beatdrop.ui

import androidx.compose.ui.platform.LocalDensity
import android.graphics.Bitmap
import android.provider.Settings.Global
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.data.Prefs
import com.laisadevstudio.beatdrop.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class BdColors(
    val dark: Boolean, val bg: Color, val raised: Color, val text: Color, val text2: Color, val text3: Color, val line: Color,
    val accent: Color, val onAccent: Color, val fill: Color, val glass: Color, val rim: Color, val danger: Color = Color(0xFFFF4B4B), val good: Color = Color(0xFF34C274),
)

/** Colours taken from the playing song's cover. */
@Immutable data class ArtColors(val a: Color, val b: Color, val c: Color, val vivid: Color)

val LocalColors = staticCompositionLocalOf { palette(true, false, Color(0xFFFF4F3A)) }
val LocalArtColors = compositionLocalOf<ArtColors?> { null }
val LocalPrefs = staticCompositionLocalOf { Prefs() }
val LocalReduceMotion = staticCompositionLocalOf { false }

object Bd {
    val colors: BdColors @Composable get() = LocalColors.current
    val still: Boolean @Composable get() = LocalReduceMotion.current
}

fun palette(dark: Boolean, amoled: Boolean, accent: Color): BdColors {
    // Accent text must stay readable on both backgrounds, whatever the cover looks like.
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(accent.toArgb(), it) }
    hsl[2] = if (dark) hsl[2].coerceIn(0.58f, 0.78f) else hsl[2].coerceIn(0.30f, 0.46f)
    val ac = Color(ColorUtils.HSLToColor(hsl)); val on = if (ac.luminance() > 0.42f) Color(0xFF111111) else Color.White
    return if (dark) BdColors(true, if (amoled) Color.Black else Color(0xFF0C0C0E), if (amoled) Color(0xFF101012) else Color(0xFF1A1A1D), Color(0xFFF7F7F8), Color(0xFFB4B4BB), Color(0xFF85858E), Color(0x1FFFFFFF), ac, on, Color(0x1AFFFFFF), Color(0x66202024), Color(0x59FFFFFF))
    else BdColors(false, Color(0xFFF6F5F3), Color.White, Color(0xFF131315), Color(0xFF56565E), Color(0xFF7C7C85), Color(0x1A000000), ac, on, Color(0x0F000000), Color(0x8CFFFFFF), Color(0xD9FFFFFF))
}

@OptIn(ExperimentalTextApi::class)
private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.opticalSizing(androidx.compose.ui.unit.TextUnit(if (w >= 700) 28f else 16f, androidx.compose.ui.unit.TextUnitType.Sp))))
val Inter = FontFamily(inter(400), inter(500), inter(600), inter(700), inter(800))

object Type {
    val hero = TextStyle(fontFamily = Inter, fontWeight = FontWeight(800), fontSize = 33.sp, lineHeight = 38.sp, letterSpacing = (-0.9).sp)
    val title = TextStyle(fontFamily = Inter, fontWeight = FontWeight(700), fontSize = 21.sp, lineHeight = 26.sp, letterSpacing = (-0.45).sp)
    val head = TextStyle(fontFamily = Inter, fontWeight = FontWeight(600), fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.2).sp)
    val body = TextStyle(fontFamily = Inter, fontWeight = FontWeight(400), fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = (-0.1).sp)
    val sub = TextStyle(fontFamily = Inter, fontWeight = FontWeight(400), fontSize = 13.5.sp, lineHeight = 18.sp, letterSpacing = (-0.05).sp)
    val cap = TextStyle(fontFamily = Inter, fontWeight = FontWeight(500), fontSize = 11.5.sp, lineHeight = 15.sp)
    val lyric = TextStyle(fontFamily = Inter, fontWeight = FontWeight(700), fontSize = 27.sp, lineHeight = 34.sp, letterSpacing = (-0.6).sp)
}

object Motion {
    fun <T> soft(still: Boolean = false): FiniteAnimationSpec<T> = if (still) snap() else spring(dampingRatio = 0.86f, stiffness = 380f)
    fun <T> bouncy(still: Boolean = false): FiniteAnimationSpec<T> = if (still) snap() else spring(dampingRatio = 0.62f, stiffness = 420f)
}

@Composable
fun BeatDropTheme(prefs: Prefs, art: ArtColors?, content: @Composable () -> Unit) {
    val dark = when (prefs.theme) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; else -> true }
    val wanted = if (prefs.dynamicColor && art != null) art.vivid else Color(prefs.accent)
    val accent by animateColorAsState(wanted, tween(700), label = "accent")
    val colors = remember(dark, prefs.theme, accent) { palette(dark, prefs.theme == ThemeMode.AMOLED, accent) }
    val context = LocalContext.current
    val still = prefs.reduceMotion || remember { runCatching { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    val scheme = if (dark) darkColorScheme(primary = colors.accent, background = colors.bg, surface = colors.raised, onSurface = colors.text, onBackground = colors.text) else lightColorScheme(primary = colors.accent, background = colors.bg, surface = colors.raised, onSurface = colors.text, onBackground = colors.text)
    // Beyond this the player's controls would push the artwork off a small screen.
    val d = LocalDensity.current; val capped = if (d.fontScale > 1.6f) androidx.compose.ui.unit.Density(d.density, 1.6f) else d
    MaterialTheme(colorScheme = scheme) { CompositionLocalProvider(LocalColors provides colors, LocalPrefs provides prefs, LocalReduceMotion provides still, LocalArtColors provides art, LocalDensity provides capped, content = content) }
}

/** Reads a small copy of the cover off the main thread and keeps the last answer while the next one loads. */
@Composable
fun rememberArtColors(model: Any?): ArtColors? {
    val context = LocalContext.current
    var out by remember { mutableStateOf<ArtColors?>(null) }
    LaunchedEffect(model) {
        if (model == null) { out = null; return@LaunchedEffect }
        val r = context.imageLoader.execute(ImageRequest.Builder(context).data(model).size(96).allowHardware(false).build())
        (r as? SuccessResult)?.drawable?.toBitmap()?.let { bmp -> out = withContext(Dispatchers.Default) { artColors(bmp) } }
    }
    return out
}

fun artColors(b: Bitmap): ArtColors {
    val p = Palette.from(b).maximumColorCount(16).generate()
    val dominant = p.dominantSwatch?.rgb ?: 0xFF444448.toInt()
    val vivid = p.vibrantSwatch?.rgb ?: p.lightVibrantSwatch?.rgb ?: p.darkVibrantSwatch?.rgb ?: p.mutedSwatch?.rgb ?: dominant
    val dark = p.darkVibrantSwatch?.rgb ?: p.darkMutedSwatch?.rgb ?: ColorUtils.blendARGB(dominant, 0xFF000000.toInt(), 0.5f)
    return ArtColors(Color(dominant), Color(vivid), Color(dark), Color(vivid))
}

enum class Buzz { TICK, TAP, SUCCESS }

/** Uses the system's own haptic pipeline, so Android's vibration settings always win. */
@Composable
fun rememberHaptics(): (Buzz) -> Unit {
    val view: View = LocalView.current; val on = LocalPrefs.current.haptics
    return remember(view, on) { { b -> if (on) view.performHapticFeedback(when (b) { Buzz.TICK -> HapticFeedbackConstants.CLOCK_TICK; Buzz.TAP -> HapticFeedbackConstants.VIRTUAL_KEY; Buzz.SUCCESS -> if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS }) } }
}
