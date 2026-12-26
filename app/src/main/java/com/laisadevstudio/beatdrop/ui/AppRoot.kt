package com.laisadevstudio.beatdrop.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.laisadevstudio.beatdrop.Graph
import com.laisadevstudio.beatdrop.R
import com.laisadevstudio.beatdrop.core.Track
import com.laisadevstudio.beatdrop.data.Backdrop
import com.laisadevstudio.beatdrop.data.DlState
import com.laisadevstudio.beatdrop.ui.player.MiniHeight
import com.laisadevstudio.beatdrop.ui.player.PlayerSurface
import com.laisadevstudio.beatdrop.ui.screens.*
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private data class TabItem(val route: String, val label: String, val icon: Int, val on: Int)
private val tabs = listOf(TabItem("home", "Home", R.drawable.ic_house, R.drawable.ic_house_fill), TabItem("search", "Search", R.drawable.ic_magnifying_glass, R.drawable.ic_magnifying_glass_bold), TabItem("library", "Library", R.drawable.ic_books, R.drawable.ic_books_fill), TabItem("downloads", "Downloads", R.drawable.ic_arrow_circle_down, R.drawable.ic_arrow_circle_down_fill), TabItem("settings", "Settings", R.drawable.ic_gear_six, R.drawable.ic_gear_six_fill))

@Composable
fun AppRoot(g: Graph, start: String = "home", onReady: (AppState) -> Unit = {}) {
    val prefs by g.settings.flow.collectAsStateWithLifecycle(); val state by g.engine.state.collectAsStateWithLifecycle(); val colors = rememberArtColors(art(state.track))
    BeatDropTheme(prefs, if (state.track == null) null else colors) {
        val nav = rememberNavController(); val scope = rememberCoroutineScope(); val context = LocalContext.current; val app = remember(nav) { AppState(g, nav, scope, context) }; app.still = Bd.still; val c = Bd.colors; val view = LocalView.current
        LaunchedEffect(app) { onReady(app) }
        LaunchedEffect(Unit) { g.engine.messages.collect { app.say(it) } }
        val lightBars = !c.dark && app.expand.value < 0.5f && prefs.onboarded
        LaunchedEffect(lightBars, c.dark) { (view.context as? android.app.Activity)?.window?.let { w -> WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = if (prefs.onboarded) lightBars else !c.dark; isAppearanceLightNavigationBars = if (prefs.onboarded) lightBars else !c.dark } } }
        CompositionLocalProvider(LocalApp provides app) {
            Box(Modifier.fillMaxSize().background(c.bg)) {
                if (!prefs.onboarded) { Ambient(Modifier.fillMaxSize()); Onboarding(); Sheets(app); Toasts(app, 24.dp); return@Box }
                val all = rememberGlassBackdrop(); val page = rememberGlassBackdrop(); val ambient = rememberGlassBackdrop(); val route = nav.currentBackStackEntryAsState().value?.destination?.route; val full = route == "video" || route == "dj"
                val bottomInset = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding(); val bar = 66.dp; val barBottom = bottomInset.coerceAtLeast(10.dp) + bar + 8.dp; val hasMini = state.track != null
                Box(Modifier.fillMaxSize().glassSource(all)) {
                    Box(Modifier.fillMaxSize().glassSource(page)) {
                        Ambient(Modifier.fillMaxSize().glassSource(ambient), state.track)
                        CompositionLocalProvider(LocalBottom provides (if (hasMini) barBottom + MiniHeight + 8.dp else barBottom), LocalBackdrop provides null, LocalAmbient provides ambient) { Routes(nav, start) }
                    }
                    if (!full) CompositionLocalProvider(LocalBackdrop provides page) {
                        // Rows fade out under the bars; the glass itself still refracts them at full strength.
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(barBottom + if (hasMini) MiniHeight + 30.dp else 26.dp).dissolve(ambient, false))
                        TabBar(app, route, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset.coerceAtLeast(10.dp)).graphicsLayer { translationY = app.expand.value * 260f; alpha = 1f - app.expand.value.coerceIn(0f, 1f) })
                        PlayerSurface(barBottom)
                    }
                }
                CompositionLocalProvider(LocalBackdrop provides all) { Sheets(app); Toasts(app, if (full || app.expand.value > 0.5f) 40.dp else if (hasMini) barBottom + MiniHeight + 14.dp else barBottom + 6.dp) }
            }
        }
    }
}

/** Plain while idle; the playing cover becomes a quiet, blurred field behind every page. */
@Composable
fun Ambient(modifier: Modifier, track: Track? = null) {
    val c = Bd.colors; val p = LocalPrefs.current; val a = LocalArtColors.current
    val model = art(track)
    val artwork = p.backdrop == Backdrop.ARTWORK && model != null
    val first by animateColorAsState(if (artwork && a != null) a.b else c.accent, tween(900), label = "one")
    val second by animateColorAsState(if (artwork && a != null) a.a else c.accent, tween(900), label = "two")
    val k = when {
        p.backdrop == Backdrop.PLAIN || (p.backdrop == Backdrop.ARTWORK && !artwork) -> 0f
        c.bg == Color.Black -> 0.15f
        c.dark -> 0.3f
        else -> 0.26f
    }
    Box(modifier) {
        if (artwork) {
            coil.compose.AsyncImage(model, null, Modifier.fillMaxSize().graphicsLayer {
                alpha = 0.34f
                if (Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(28f, 28f, TileMode.Clamp)
            }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(if (artwork) c.bg.copy(alpha = 0.70f) else c.bg)
            if (k > 0f) {
                drawRect(Brush.radialGradient(listOf(first.copy(alpha = k), Color.Transparent), Offset(size.width * 0.1f, 0f), size.width * 1.15f))
                drawRect(Brush.radialGradient(listOf(second.copy(alpha = k * 0.75f), Color.Transparent), Offset(size.width, size.height * 0.16f), size.width * 0.95f))
            }
        }
        if (p.backdrop == Backdrop.IMAGE && p.backdropImage != null) {
            coil.compose.AsyncImage(java.io.File(p.backdropImage), null, Modifier.fillMaxSize().let { if (Build.VERSION.SDK_INT >= 31) it.graphicsLayer { renderEffect = BlurEffect(36f, 36f, TileMode.Clamp) } else it }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(c.bg.copy(alpha = if (c.dark) 0.68f else 0.74f)))
        }
    }
}

@Composable
private fun Routes(nav: androidx.navigation.NavHostController, start: String) {
    val still = Bd.still; val top = tabs.map { it.route }
    NavHost(nav, start, Modifier.fillMaxSize(),
        enterTransition = { if (still) EnterTransition.None else if (targetState.destination.route in top && initialState.destination.route in top) fadeIn(tween(180)) else fadeIn(tween(220)) + slideInHorizontally(Motion.soft()) { it / 5 } },
        exitTransition = { if (still) ExitTransition.None else fadeOut(tween(160)) }, popEnterTransition = { if (still) EnterTransition.None else fadeIn(tween(220)) }, popExitTransition = { if (still) ExitTransition.None else fadeOut(tween(180)) + slideOutHorizontally(Motion.soft()) { it / 5 } }) {
        composable("home") { HomeScreen() }; composable("search") { SearchScreen() }; composable("library") { LibraryScreen() }; composable("downloads") { DownloadsScreen() }; composable("settings") { SettingsScreen() }
        fun page(route: String, f: @Composable (String) -> Unit) = composable("$route/{x}", listOf(navArgument("x") { type = NavType.StringType })) { f(it.arguments?.getString("x").orEmpty()) }
        page("album") { AlbumScreen(it) }; page("artist") { ArtistScreen(it) }; page("playlist") { PlaylistScreen(it.toLongOrNull() ?: 0) }; page("shelf") { ShelfScreen(it) }; page("songs") { FeedSongs(it) }; page("mood") { MoodScreen(it) }; page("genre") { GenreScreen(it) }; page("smart") { SmartScreen(it) }; page("settings") { SettingsPage(it) }
        page("folder") { f -> LocalList(f.substringAfterLast('/'), f) { it.folder == f } }; page("libgenre") { g -> LocalList(g, null) { it.genre == g } }; page("list") { k -> val (t, l) = shelves[k] ?: ("Albums" to emptyList()); AlbumGrid(t, l) }
        composable("genres") { GenresScreen() }; composable("radio") { RadioScreen() }; composable("history") { HistoryScreen() }; composable("stats") { StatsScreen() }; composable("storage") { StorageScreen() }; composable("equalizer") { EqualizerScreen() }; composable("licenses") { LicensesScreen() }; composable("video") { VideoScreen() }; composable("dj") { DjModeScreen() }
    }
}

/** Floating glass tabs. The highlight stretches towards the new tab before it settles, like a drop of liquid. */
@Composable
private fun TabBar(app: AppState, route: String?, modifier: Modifier) {
    val c = Bd.colors; val still = Bd.still; val buzz = rememberHaptics(); val stack by app.nav.currentBackStack.collectAsStateWithLifecycle(); val at = tabs.indexOfFirst { t -> t.route == (stack.lastOrNull { e -> tabs.any { it.route == e.destination.route } }?.destination?.route ?: route) }.coerceAtLeast(0)
    val lead by animateFloatAsState(at.toFloat(), if (still) snap() else spring(0.72f, 520f), label = "lead"); val trail by animateFloatAsState(at.toFloat(), if (still) snap() else spring(0.80f, 210f), label = "trail"); val dls by app.g.downloads.all.collectAsStateWithLifecycle(); val busy = dls.values.count { it.state == DlState.RUNNING || it.state == DlState.QUEUED }
    BoxWithConstraints(modifier.padding(horizontal = 12.dp).widthIn(max = 640.dp).fillMaxWidth().height(66.dp).shadow(if (c.dark) 18.dp else 12.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.35f)).glass(CircleShape).selectableGroup()) {
        val w = (maxWidth - 10.dp) / tabs.size; val a = minOf(lead, trail); val b = maxOf(lead, trail)
        Box(Modifier.offset(x = 5.dp + w * a, y = 5.dp).size(w * (1 + b - a), 56.dp).graphicsLayer { val s = 1f - (b - a).coerceAtMost(1f) * 0.16f; scaleY = s }.clip(CircleShape).background(if (c.dark) Color.White.copy(alpha = 0.13f) else Color.Black.copy(alpha = 0.07f)))
        Row(Modifier.fillMaxSize().padding(horizontal = 5.dp)) { tabs.forEachIndexed { i, t -> val on = i == at; val tint by animateColorAsState(if (on) c.accent else c.text, label = "tab")
            Column(Modifier.weight(1f).fillMaxHeight().tap(0.9f, label = t.label, role = Role.Tab) { buzz(Buzz.TICK); if (route == t.route) return@tap; if (on) app.nav.popBackStack(t.route, false) else app.nav.navigate(t.route) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } }.semantics { selected = on }, Arrangement.Center, Alignment.CenterHorizontally) {
                Box { Ic(if (on) t.on else t.icon, 23.dp, tint); if (t.route == "downloads" && busy > 0) Box(Modifier.align(Alignment.TopEnd).offset(5.dp, (-3).dp).size(9.dp).clip(CircleShape).background(c.accent)) }; T(t.label, fixed(Type.cap, 10.5.dp), tint, Modifier.padding(top = 3.dp), 1)
            } } }
    }
}

/** Menus and pickers: glass panels that can be dragged away at any point of their animation. */
@Composable
private fun Sheets(app: AppState) {
    val scope = rememberCoroutineScope(); val still = Bd.still; val c = Bd.colors
    app.sheets.forEachIndexed { i, s -> key(s.id) {
        val y = remember { Animatable(1f) }; var h by remember { mutableIntStateOf(1200) }; LaunchedEffect(s.closing) { if (s.closing) { y.animateTo(1f, if (still) snap() else tween(190)); app.sheets.remove(s) } else y.animateTo(0f, Motion.soft(still)) }
        val close = { s.closing = true }
        BackHandler(!s.closing) { close() }
        BoxWithConstraints(Modifier.fillMaxSize().zIndex(20f + i)) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1 - y.value).coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = if (i == 0) 0.42f else 0.1f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close") { close() })
            Column(Modifier.align(Alignment.BottomCenter).imePadding().padding(start = 8.dp, end = 8.dp, bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(8.dp)).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight * if (s.tall) 0.82f else 0.72f).onSizeChanged { h = it.height.coerceAtLeast(1) }.graphicsLayer { translationY = (y.value * h * 1.15f).coerceAtLeast(-24f) }
                .glass(RoundedCornerShape(34.dp), tint = if (c.dark) Color(0xD91B1B1F) else Color(0xDEFAF9F7), blur = 24.dp).draggable(rememberDraggableState { d -> scope.launch { y.snapTo((y.value + d / h).coerceAtLeast(-0.02f)) } }, Orientation.Vertical, onDragStopped = { v -> if (y.value > 0.28f || v > 1500) close() else y.animateTo(0f, Motion.soft(still)) }).pointerInput(Unit) { detectTapGestures { } }.semantics { isTraversalGroup = true }.padding(bottom = 12.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 14.dp).size(38.dp, 5.dp).clip(CircleShape).background(c.text3.copy(alpha = 0.6f)))
                s.content(this)
            }
        }
    } }
}

@Composable
private fun Toasts(app: AppState, bottom: Dp) {
    val still = Bd.still; val c = Bd.colors; var last by remember { mutableStateOf<Toast?>(null) }; app.toast?.let { last = it }
    Box(Modifier.fillMaxSize().zIndex(60f).padding(bottom = bottom, start = 16.dp, end = 16.dp), Alignment.BottomCenter) {
        AnimatedVisibility(app.toast != null, enter = slideInVertically(Motion.bouncy(still)) { it } + fadeIn(), exit = fadeOut() + slideOutVertically { it / 2 }) {
            last?.let { t -> Row(Modifier.widthIn(max = 520.dp).glass(RoundedCornerShape(24.dp), tint = if (c.dark) Color(0xE0262629) else Color(0xEBFFFFFF)).semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 18.dp, end = if (t.action != null) 6.dp else 18.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) { T(t.text, Type.sub.copy(fontWeight = Type.head.fontWeight), modifier = Modifier.weight(1f, false).padding(vertical = 5.dp), lines = 3); if (t.action != null) Box(Modifier.heightIn(min = 44.dp).tap { t.run?.invoke(); app.hideToast() }.padding(horizontal = 14.dp), Alignment.Center) { T(t.action, Type.head, c.accent) } } }
        }
    }
}
