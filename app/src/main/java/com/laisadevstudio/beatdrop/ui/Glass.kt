package com.laisadevstudio.beatdrop.ui

import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * What a piece of glass looks through. The content behind is recorded once into a layer; each glass
 * surface redraws only its own patch of it. Nothing is captured into bitmaps.
 */
@Stable
class GlassBackdrop(val layer: GraphicsLayer, val under: GlassBackdrop? = null) {
    var origin by mutableStateOf(Offset.Zero)
    /** Bumped when the content behind moves, so glass re-samples it. */
    var tick by mutableIntStateOf(0)
    val scroll = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset { if (consumed != Offset.Zero) tick++; return Offset.Zero }
    }
}

@Composable
fun rememberGlassBackdrop(under: GlassBackdrop? = null): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    val b = remember(layer, under) { GlassBackdrop(layer, under) }
    // Images fading in behind the glass don't announce themselves; a slow heartbeat catches them.
    if (Build.VERSION.SDK_INT >= 31) LaunchedEffect(b) { while (true) { delay(280); b.tick++ } }
    return b
}

val LocalBackdrop = compositionLocalOf<GlassBackdrop?> { null }
/** The colour field behind all pages, so glass inside a page has something to look through where the page is empty. */
val LocalAmbient = compositionLocalOf<GlassBackdrop?> { null }

/** Layers exist only on the graphics chip; anything drawn in software (some screenshots, old drivers) shows the plain page. */
private val DrawScope.hardware get() = drawContext.canvas.nativeCanvas.isHardwareAccelerated

fun Modifier.glassSource(b: GlassBackdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionInRoot() }
    .nestedScroll(b.scroll)
    .graphicsLayer {}
    .drawWithContent { if (!hardware) return@drawWithContent drawContent(); b.layer.record { this@drawWithContent.drawContent() }; drawLayer(b.layer) }

/** Lets rows dissolve into the page's colour field next to floating glass, instead of running past it. */
@Composable
fun Modifier.dissolve(field: GlassBackdrop?, top: Boolean): Modifier {
    if (field == null) return this
    var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { at = it.positionInRoot() }.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawBehind {
        field.tick
        if (hardware) translate(field.origin.x - at.x, field.origin.y - at.y) { drawLayer(field.layer) }
        val stops = arrayOf(0f to Color.Black, 0.55f to Color.Black.copy(alpha = 0.82f), 1f to Color.Transparent)
        drawRect(if (top) Brush.verticalGradient(*stops) else Brush.verticalGradient(*stops, startY = size.height, endY = 0f), blendMode = BlendMode.DstIn)
    }
}

/** Lens: refraction near the rim with slight colour dispersion, plus a light that follows the edge. */
const val LENS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float depth;
uniform float bend;
uniform float light;

float box(float2 p, float2 b, float r) { float2 q = abs(p) - b + r; return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r; }

half4 main(float2 xy) {
    float2 c = size * 0.5;
    float2 p = xy - c;
    float d = box(p, c, radius);
    float t = clamp(1.0 + d / depth, 0.0, 1.0);
    float curve = 1.0 - sqrt(max(0.0, 1.0 - t * t));
    float2 n = float2(box(p + float2(1.0, 0.0), c, radius) - box(p - float2(1.0, 0.0), c, radius), box(p + float2(0.0, 1.0), c, radius) - box(p - float2(0.0, 1.0), c, radius));
    n = n / max(length(n), 0.001);
    float2 o = -n * curve * bend;
    half4 mid = content.eval(xy + o);
    half r = content.eval(xy + o * 1.12).r;
    half b = content.eval(xy + o * 0.88).b;
    float rim = pow(t, 7.0);
    float key = max(0.0, dot(n, normalize(float2(-0.55, -0.83)))) + 0.55 * max(0.0, dot(n, normalize(float2(0.55, 0.83))));
    float glow = rim * key * light;
    return half4(half3(r, mid.g, b) + half3(glow), 1.0);
}
"""

/** A driver that rejects the shader falls back to plain blur instead of taking the app down. */
private var lensWorks = true

@RequiresApi(31)
private fun effect(size: Size, radius: Float, density: Float, blur: Float, light: Float, amount: Float): RenderEffect {
    if (Build.VERSION.SDK_INT >= 33 && lensWorks) try { return lens(size, radius, density, blur * (0.5f + amount * 0.8f), light, amount) } catch (e: RuntimeException) { lensWorks = false; android.util.Log.w("Glass", "Lens shader unavailable, using blur", e) }
    return RenderEffect.createBlurEffect(blur * 1.4f, blur * 1.4f, Shader.TileMode.CLAMP)
}

@RequiresApi(33)
private fun lens(size: Size, radius: Float, density: Float, blur: Float, light: Float, amount: Float): RenderEffect {
    val s = RuntimeShader(LENS)
    s.setFloatUniform("size", size.width, size.height); s.setFloatUniform("radius", radius.coerceAtMost(size.minDimension / 2))
    s.setFloatUniform("depth", (18f * density).coerceAtMost(size.minDimension / 2)); s.setFloatUniform("bend", 26f * density * amount); s.setFloatUniform("light", light)
    val glass = RenderEffect.createRuntimeShaderEffect(s, "content")
    return RenderEffect.createChainEffect(glass, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
}

/**
 * Liquid glass. Android 13+ gets the refracting lens, Android 12 a blur, and older versions or
 * "reduce transparency" a solid tint, so text contrast never depends on the effect.
 */
@Composable
fun Modifier.glass(shape: RoundedCornerShape = RoundedCornerShape(50), backdrop: GlassBackdrop? = LocalBackdrop.current, tint: Color = Color.Unspecified, blur: Dp = 14.dp): Modifier {
    val c = Bd.colors; val p = LocalPrefs.current
    val real = backdrop != null && !p.reduceTransparency && Build.VERSION.SDK_INT >= 31
    val base = if (tint != Color.Unspecified) tint else c.glass
    val solid = if (c.dark) Color(0xFF242428) else Color(0xFFFDFDFC)
    val fill = when { p.reduceTransparency -> solid; real -> base.copy(alpha = (base.alpha * (1.25f - p.glass * 0.5f)).coerceIn(0f, 0.95f)); else -> solid }
    val layer = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { at = it.positionInRoot() }
        .graphicsLayer {}
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val radius = shape.radius(size, this)
            val effect = if (!real || size.minDimension < 1f || Build.VERSION.SDK_INT < 31) null else effect(size, radius, density, blur.toPx(), if (c.dark) 0.42f else 0.6f, p.glass).asComposeRenderEffect()
            val stroke = Stroke(1.dp.toPx())
            val rim = Brush.linearGradient(listOf(c.rim, c.rim.copy(alpha = c.rim.alpha * 0.12f), c.rim.copy(alpha = c.rim.alpha * 0.5f)), Offset.Zero, Offset(size.width, size.height))
            onDrawBehind {
                if (effect != null && backdrop != null) {
                    backdrop.tick
                    val shift = backdrop.origin - at
                    layer.renderEffect = effect; layer.clip = true; layer.setRoundRectOutline(Offset.Zero, size, radius)
                    layer.record(size = IntSize(size.width.toInt(), size.height.toInt())) {
                        backdrop.under?.let { u -> translate(u.origin.x - at.x, u.origin.y - at.y) { drawLayer(u.layer) } }
                        translate(shift.x, shift.y) { drawLayer(backdrop.layer) }
                    }
                    drawLayer(layer)
                }
                drawOutline(outline, fill); drawOutline(outline, rim, style = stroke)
            }
        }
        .clip(shape)
}

private fun CornerBasedShape.radius(size: Size, d: androidx.compose.ui.unit.Density) = topStart.toPx(size, d).coerceAtMost(size.minDimension / 2)

/** Cards that sit directly on the ambient background: a tint and a rim, no blur, so long lists stay smooth. */
@Composable
fun Modifier.frost(shape: Shape = RoundedCornerShape(20.dp), strong: Boolean = false): Modifier {
    val c = Bd.colors
    val fill = if (c.dark) Color.White.copy(alpha = if (strong) 0.11f else 0.065f) else Color.White.copy(alpha = if (strong) 0.85f else 0.62f)
    val edge = if (c.dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.05f)
    return this.clip(shape).drawWithCache { val o = shape.createOutline(size, layoutDirection, this); val s = Stroke(1.dp.toPx()); onDrawBehind { drawOutline(o, fill); drawOutline(o, edge, style = s) } }
}
