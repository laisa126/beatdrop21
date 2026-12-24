package com.laisadevstudio.beatdrop.ui

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.ImageRequest
import coil.request.Options
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.Track
import com.laisadevstudio.beatdrop.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Buffer

/** A cover stored inside an audio file, with enough about the song to look up a missing one. */
data class EmbeddedArt(val uri: String, val track: Track? = null) { override fun toString() = "embedded:$uri" }

fun art(url: String?): Any? = when { url == null -> null; url.startsWith("embedded:") -> EmbeddedArt(url.removePrefix("embedded:")); else -> url }
fun art(t: Track?): Any? = when { t?.artwork?.startsWith("embedded:") == true -> EmbeddedArt(t.artwork.removePrefix("embedded:"), t); else -> t?.artwork }

class EmbeddedArtFetcher(private val data: EmbeddedArt, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        val own = runCatching { val r = MediaMetadataRetriever(); try { r.setDataSource(options.context, Uri.parse(data.uri)); r.embeddedPicture } finally { r.release() } }.getOrNull()
        val bytes = own ?: online(options.context) ?: throw NoArt()
        SourceResult(ImageSource(Buffer().write(bytes), options.context), null, DataSource.DISK)
    }

    private suspend fun online(c: Context): ByteArray? {
        val t = data.track ?: return null; val g = c.graph
        if (!g.settings.now.onlineCovers) return null
        val url = g.catalog.coverFor(t) ?: return null
        return runCatching { g.http.client.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null } }.getOrNull()
    }

    class NoArt : java.io.IOException("No cover")
    class Factory : Fetcher.Factory<EmbeddedArt> { override fun create(data: EmbeddedArt, options: Options, imageLoader: ImageLoader): Fetcher = EmbeddedArtFetcher(data, options) }
    class Key : Keyer<EmbeddedArt> { override fun key(data: EmbeddedArt, options: Options) = data.toString() }
}

/** Cover art. While loading, or when no permitted cover exists, shows a tile generated from the title. */
@Composable
fun Cover(model: Any?, title: String, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(10.dp), px: Int = 360, icon: Int = R.drawable.ic_music_note, circle: Boolean = false) {
    val context = LocalContext.current
    val request = remember(model, px) { ImageRequest.Builder(context).data(model).size(px).build() }
    val painter = rememberAsyncImagePainter(request, contentScale = ContentScale.Crop)
    val ok = painter.state is AsyncImagePainter.State.Success
    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        if (!ok) {
            val hue = ((title.hashCode() % 360) + 360) % 360f
            val dark = Bd.colors.dark
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsl(hue, 0.30f, if (dark) 0.32f else 0.74f), Color.hsl((hue + 40) % 360, 0.34f, if (dark) 0.18f else 0.60f)))), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.fillMaxSize(0.38f), tint = Color.White.copy(alpha = 0.75f))
            }
        }
        Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
