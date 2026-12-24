package com.laisadevstudio.beatdrop.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.*
import com.laisadevstudio.beatdrop.ui.*

/** Space the floating tab bar and mini-player need at the end of every list. */
val LocalBottom = compositionLocalOf { 0.dp }

/**
 * Standard page: large title that scrolls away, floating glass buttons, and a compact glass title that
 * appears once the large one is gone.
 */
@Composable
fun Page(title: String, back: Boolean = true, state: LazyListState = rememberLazyListState(), largeTitle: Boolean = true, titleAfter: Int = 0, refreshing: Boolean = false, onRefresh: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, content: LazyListScope.() -> Unit) {
    val app = LocalApp.current; val backdrop = rememberGlassBackdrop(LocalAmbient.current); val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val past by remember { derivedStateOf { state.firstVisibleItemIndex > titleAfter || (state.firstVisibleItemIndex == titleAfter && state.firstVisibleItemScrollOffset > if (largeTitle) 90 else 500) } }
    val moved by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 12 } }
    val a by animateFloatAsState(if (past) 1f else 0f, label = "bar")
    Box(Modifier.fillMaxSize()) {
        val list = @Composable {
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = if (largeTitle) top + 60.dp else 0.dp, bottom = LocalBottom.current + 24.dp)) {
                if (largeTitle) item("title") { T(title, Type.hero, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp).semantics { heading() }) }
                content()
            }
        }
        Box(Modifier.fillMaxSize().glassSource(backdrop)) {
            if (onRefresh != null) { val ps = rememberPullToRefreshState(); PullToRefreshBox(refreshing, onRefresh, state = ps, indicator = { PullToRefreshDefaults.Indicator(ps, refreshing, Modifier.align(Alignment.TopCenter).padding(top = top + 8.dp), containerColor = Bd.colors.raised, color = Bd.colors.accent) }) { list() } } else list()
        }
        val edge by animateFloatAsState(if (past || (largeTitle && moved)) 1f else 0f, label = "edge")
        if (edge > 0.01f) Box(Modifier.fillMaxWidth().height(top + 74.dp).graphicsLayer { alpha = edge }.dissolve(LocalAmbient.current, true))
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Row(Modifier.fillMaxWidth().padding(top = top + 8.dp, start = 14.dp, end = 14.dp).height(46.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                if (back) GlassIcon(R.drawable.ic_caret_left, "Back") { app.nav.popBackStack() }
                Box(Modifier.weight(1f), if (back) Alignment.Center else Alignment.CenterStart) { if (a > 0.01f) Box(Modifier.graphicsLayer { alpha = a; translationY = (1 - a) * 14f }.glass(RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 11.dp)) { T(title, Type.head, lines = 1) } }
                actions()
            }
        }
    }
}

/** A run of songs that plays from wherever it is tapped. */
fun LazyListScope.tracks(list: List<Track>, from: String?, prefix: String = "t", numbered: Boolean = false, detail: (Track) -> String? = { null }) = itemsIndexed(list, key = { i, t -> "$prefix-$i-${t.key}" }, contentType = { _, _ -> "track" }) { i, t -> val app = LocalApp.current; TrackRow(t, Modifier.animateItem(), if (numbered) i + 1 else null, detail(t)) { app.play(list, i, from) } }

@Composable
fun PlayBar(list: List<Track>, from: String?, modifier: Modifier = Modifier, extra: @Composable RowScope.() -> Unit = {}) {
    val app = LocalApp.current; val s by app.engine.state.collectAsStateWithLifecycle(); val here = s.playing && list.any { it.key == s.track?.key } && s.context == from
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Btn(if (here) "Pause" else "Play", if (here) R.drawable.ic_pause_fill else R.drawable.ic_play_fill, Modifier.weight(1f), enabled = list.isNotEmpty()) { if (here) app.engine.pause() else app.playAll(list, from, false) }
        Btn("Shuffle", R.drawable.ic_shuffle, Modifier.weight(1f), primary = false, enabled = list.isNotEmpty()) { app.playAll(list, from, true) }
        extra()
    }
}

@Composable
fun OfflineNote(modifier: Modifier = Modifier) {
    val app = LocalApp.current; val net by app.g.net.state.collectAsStateWithLifecycle()
    androidx.compose.animation.AnimatedVisibility(!net.online) { Row(modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().frost(RoundedCornerShape(16.dp), true).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Ic(R.drawable.ic_wifi_slash, 20.dp, Bd.colors.accent); T("You're offline. Songs on this device and downloads still play.", Type.sub, modifier = Modifier.padding(start = 12.dp)) } }
}
