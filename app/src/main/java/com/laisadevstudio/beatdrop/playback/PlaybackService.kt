package com.laisadevstudio.beatdrop.playback

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.*
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.*
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.laisadevstudio.beatdrop.MainActivity
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.graph
import com.laisadevstudio.beatdrop.ui.art
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future

/** Hosts the media session: notification, lock screen, Bluetooth, headset buttons and Android's output switcher. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null
    private val like = SessionCommand("beatdrop.LIKE", Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        val engine = graph.engine
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("open", "player").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val s = MediaSession.Builder(this, Remote(engine.player, engine)).setSessionActivity(open).setBitmapLoader(CacheBitmapLoader(Covers())).setCallback(Callback()).build()
        session = s
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
        addSession(s)
        engine.onPlayerChanged = { s.player = Remote(it, engine) }
        scope.launch {
            combine(engine.state.map { it.track?.key }, graph.library.likedKeys) { k, liked -> k != null && k in liked }.distinctUntilChanged().collect { on ->
                s.setCustomLayout(listOf(CommandButton.Builder(if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED).setDisplayName(if (on) "Remove from favorites" else "Add to favorites").setSessionCommand(like).build()))
            }
        }
    }

    /** Remote buttons go through the engine, so repeat, autoplay and statistics behave exactly as in the app. */
    private class Remote(p: Player, private val e: PlayerEngine) : ForwardingPlayer(p) {
        override fun seekToNext() = e.next()
        override fun seekToNextMediaItem() = e.next()
        override fun seekToPrevious() = e.previous()
        override fun seekToPreviousMediaItem() = e.previous()
        override fun play() = e.play()
        override fun pause() = e.pause()
        override fun setPlayWhenReady(on: Boolean) = if (on) e.play() else e.pause()
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().remove(Player.COMMAND_SET_SHUFFLE_MODE).add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_PREVIOUS).build()
        override fun isCommandAvailable(c: Int) = availableCommands.contains(c)
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(like).build()).build()

        override fun onCustomCommand(s: MediaSession, c: MediaSession.ControllerInfo, cmd: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (cmd.customAction == like.customAction) graph.engine.state.value.track?.let { graph.library.toggleLike(it) }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            graph.engine.awaitRestore(); val p = graph.engine.player
            if (p.mediaItemCount == 0) throw UnsupportedOperationException("Nothing to resume")
            MediaSession.MediaItemsWithStartPosition((0 until p.mediaItemCount).map(p::getMediaItemAt), p.currentMediaItemIndex, p.currentPosition)
        }
    }

    /** Notification artwork comes from the same loader as the app, including embedded covers and mirrors. */
    private inner class Covers : BitmapLoader {
        override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")
        override fun decodeBitmap(data: ByteArray) = load(data)
        override fun loadBitmap(uri: Uri) = load(art(uri.toString()) ?: uri)
        private fun load(model: Any): ListenableFuture<Bitmap> = scope.future {
            val r = imageLoader.execute(ImageRequest.Builder(this@PlaybackService).data(model).size(512).allowHardware(false).build())
            (r as? SuccessResult)?.drawable?.toBitmap() ?: throw java.io.IOException("No artwork")
        }
    }

    override fun onGetSession(c: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) { val p = session?.player; if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf() }

    override fun onDestroy() {
        graph.engine.onPlayerChanged = null
        scope.cancel(); session?.release(); session = null
        super.onDestroy()
    }
}
