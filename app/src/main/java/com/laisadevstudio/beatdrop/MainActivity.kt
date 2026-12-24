package com.laisadevstudio.beatdrop

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.laisadevstudio.beatdrop.playback.PlaybackService
import com.laisadevstudio.beatdrop.ui.AppRoot
import com.laisadevstudio.beatdrop.ui.AppState

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null
    private var app: AppState? = null
    private var pending: Intent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen(); super.onCreate(savedInstanceState); enableEdgeToEdge()
        if (savedInstanceState == null) pending = intent
        setContent { AppRoot(graph) { app = it; pending?.let(::handle); pending = null } }
    }

    /** Holding a controller keeps the playback service bound while the app is on screen. */
    override fun onStart() { super.onStart(); controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync() }
    override fun onStop() { controller?.let(MediaController::releaseFuture); controller = null; super.onStop() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (app != null) handle(intent) else pending = intent }

    private fun handle(i: Intent) {
        val a = app ?: return; if (!graph.settings.now.onboarded) return
        when (i.getStringExtra("open")) { "player" -> if (graph.engine.current != null) a.openPlayer(); "downloads" -> a.go("downloads") }
        if (i.action == Intent.ACTION_VIEW) i.data?.let { openFile(it) }
    }

    /** Plays an audio file opened from a file manager. */
    private fun openFile(uri: Uri) { val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Audio file"; graph.engine.play(listOf(com.laisadevstudio.beatdrop.core.Track("local:$uri", name, "Unknown artist", com.laisadevstudio.beatdrop.core.Source.LOCAL, localUri = uri.toString(), artwork = "embedded:$uri")), 0, "Opened file"); app?.openPlayer() }
}
