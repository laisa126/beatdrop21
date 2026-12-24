package com.laisadevstudio.beatdrop

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.laisadevstudio.beatdrop.core.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

/** Walks through the real app against the real services. Needs a network, so it only runs when SHOTS is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], shadows = [SteadyAudioTrack::class], qualifiers = "en-rKE-w411dp-h891dp-night-420dpi")
class LiveTour {
    @get:Rule(order = 0) val setup = object : org.junit.rules.ExternalResource() { override fun before() { Harness.online(true); org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()).declareActionUnbindable("androidx.media3.session.MediaSessionService") } }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule(order = 2) val codecs = androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig.forAllSupportedMimeTypes()
    private val shots = System.getenv("SHOTS")
    private val h by lazy { Harness(rule, shots!!) }
    @Before fun before() { Assume.assumeNotNull(shots); rule.mainClock.autoAdvance = false  }

    private fun skip() = h.graph.settings.update { it.copy(onboarded = true, genres = setOf("Electronic", "Hip-Hop")) }

    @Test fun a_onboarding() {
        h.pump(1500); h.shot("01-welcome"); h.tap("Get started"); h.pump(700); h.shot("02-sources"); h.tap("Continue"); h.pump(700); h.tap("Electronic"); h.pump(300); h.shot("03-genres"); h.tap("Continue"); h.pump(700); h.shot("04-permissions"); h.tap("Not now"); h.pump(500)
        Assert.assertTrue(h.graph.settings.now.onboarded); Assert.assertTrue("Electronic" in h.graph.settings.now.genres)
    }

    private fun step(n: String, f: () -> Unit) = try { f(); println("STEP ok $n") } catch (e: Throwable) { println("STEP FAIL $n: ${e.javaClass.simpleName} ${e.message?.take(300)}"); e.stackTrace.filter { "beatdrop" in it.className }.take(6).forEach { println("STEP   at $it") } }

    @Test fun b_tour() {
        skip(); h.pump(30000) { h.graph.catalog.feed.value.let { it.weekly != null && it.albums.isNotEmpty() && it.artists.isNotEmpty() } }; h.pump(7000); h.shot("06-home")
        val g = h.graph; val f = g.catalog.feed.value
        println("FEED trending=${f.trending.size} albums=${f.albums.size} fresh=${f.fresh.size} artists=${f.artists.size} playlists=${f.playlists.size} mixes=${f.mixes.map { it.title + ":" + it.tracks.size }} weekly=${f.weekly?.tracks?.size} err=${g.catalog.feedError.value}")
        step("home2") { h.scroll(1500f); h.pump(3000); h.shot("07-home2"); h.scroll(1600f); h.pump(3000); h.shot("08-home3"); h.scroll(1600f); h.pump(3000); h.shot("09-home4") }
        step("search") { h.tap("Search"); h.pump(2500); h.shot("10-search"); h.type("", "burna boi"); h.pump(9000); h.shot("11-results") }
        step("album") { h.state!!.open(f.fresh.first()); h.pump(8000); h.shot("12-album") }
        step("artist") { h.state!!.open(f.artists.first()); h.pump(8000); h.shot("13-artist") }
        step("play") { h.state!!.nav.popBackStack(); h.state!!.play(f.trending, 0, "Trending"); h.pump(9000); val s = g.engine.state.value; println("STATE $s pos=${g.engine.position()} queue=${g.engine.queue.value.size}"); h.shot("14-mini"); h.state!!.openPlayer(); h.pump(2500); h.shot("15-player") }
        step("lyrics") { h.state!!.openPlayer(com.laisadevstudio.beatdrop.ui.Pane.LYRICS); h.pump(4000); h.shot("16-lyrics") }
        step("queue") { h.state!!.openPlayer(com.laisadevstudio.beatdrop.ui.Pane.QUEUE); h.pump(2000); h.shot("17-queue") }
        step("menu") { h.state!!.closePlayer(); h.pump(900); com.laisadevstudio.beatdrop.ui.screens.trackMenu(h.state!!, f.trending[1]); h.pump(1500); h.shot("18-menu"); h.state!!.closeSheet(); h.pump(900) }
    }

    private fun rooms(from: Int, vararg r: Pair<String, Long>) = r.forEachIndexed { i, (n, ms) -> step(n) { h.go(n); h.pump(ms); h.shot("${from + i}-" + n.replace('/', '-').replace(' ', '_')) } }
    @Test fun c_settings() { skip(); h.pump(1500); rooms(21, "settings" to 1500, "settings/look" to 1500, "settings/sources" to 1500, "settings/playback" to 1500, "settings/lyrics" to 1500, "settings/backup" to 1500, "settings/about" to 1500, "equalizer" to 1500, "storage" to 1500) }
    @Test fun d_browse() { skip(); h.pump(1500); rooms(31, "mood/Chill" to 8000, "genre/House" to 8000, "genres" to 2500, "radio" to 6000) }

    /** Generated songs, playlists and lyrics of our own, so the filled library and synced lyrics can be seen. */
    private fun fill(): List<Track> {
        val names = listOf("Paper Lanterns" to "Mara Vale", "Slow Tide" to "Mara Vale", "Copper Sky" to "Otis Lune", "Northbound" to "Kesi Arden", "Second Sunrise" to "Kesi Arden", "Glass Garden" to "Otis Lune", "Low Lights" to "Neon Harbor", "Matatu Dreams" to "Kesi Arden")
        val n = 44100 * 40; val b = java.nio.ByteBuffer.allocate(44 + n * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN); b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44100).putInt(176400).putShort(4).putShort(16).put("data".toByteArray()).putInt(n * 4)
        val f = java.io.File(h.app.cacheDir, "song.wav").apply { writeBytes(b.array()) }
        val t = names.mapIndexed { i, (title, artist) -> Track("local:$i", title, artist, Source.LOCAL, album = listOf("Harbor Nights", "Open Road")[i % 2], localUri = "file://${f.path}", durationMs = 40_000, genre = listOf("Afrobeats", "House", "Soul")[i % 3], bpm = 96 + i * 4, trackNo = i + 1, year = 2024) }
        kotlinx.coroutines.runBlocking { val l = h.graph.library; l.addToLibrary(t); l.setLiked(t[0], true); l.setLiked(t[3], true); l.createPlaylist("Evening drive", t.take(5)); l.createPlaylist("Morning run", t.drop(3)); l.createPlaylist("My favorites", smart = SmartRule(SmartRule.Kind.FAVORITES)); t.forEachIndexed { i, x -> repeat(i % 4 + 1) { l.recordPlay(x, 38_000) } }
            h.graph.lyrics.import(t[0].key, listOf("Paper lanterns over the bay", "Every one a word I could not say", "Hold the light a little while", "Let it carry us for miles", "", "Morning comes in gold and grey", "And the paper drifts away", "Hold the light a little while").mapIndexed { i, s -> "[00:%02d.00]".format(i * 4 + 1) + s.split(' ').filter { it.isNotEmpty() }.mapIndexed { j, w -> "<00:%02d.%02d>%s ".format(i * 4 + 1 + j / 2, j % 2 * 50, w) }.joinToString("") }.joinToString("\n")) }
        return t
    }
    private fun library(tag: String) { rooms(41, "library" to 2500, "list/playlists" to 1500, "stats" to 2000, "history" to 1500); (41..44).forEach { i -> java.io.File(shots!!).listFiles()!!.filter { it.name.startsWith("$i-") }.forEach { it.renameTo(java.io.File(shots, tag + it.name)) } } }

    @Test fun e_library() {
        skip(); h.pump(800); val t = fill(); h.pump(1500); library("")
        step("lyrics") { h.state!!.play(t, 0, "Evening drive"); h.pump(5000) { h.graph.engine.position() > 9500 }; println("STATE pos=${h.graph.engine.position()}"); h.state!!.openPlayer(); h.pump(1500); h.shot("45-player"); h.state!!.openPlayer(com.laisadevstudio.beatdrop.ui.Pane.LYRICS); h.pump(1500); h.shot("46-lyrics"); println("STATE pos=${h.graph.engine.position()}"); h.state!!.closePlayer(); h.pump(700) }
        step("offline") { Harness.online(false); h.go("home"); h.pump(2000); h.shot("47-offline-home"); h.go("search"); h.pump(800); h.type("", "coper sky"); h.pump(2500); h.shot("48-offline-search"); Harness.online(true) }
    }
    @Test fun f_light() { skip(); h.graph.settings.update { it.copy(theme = com.laisadevstudio.beatdrop.data.ThemeMode.LIGHT) }; h.pump(800); val t = fill(); h.pump(1500); step("light") { library("light-"); h.state!!.play(t, 2, "Library"); h.pump(2500); h.go("settings/look"); h.pump(1200); h.shot("light-look"); h.go("home"); h.pump(8000); h.shot("light-home"); h.state!!.openPlayer(); h.pump(1500); h.shot("light-player") } }
    @Test @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi", fontScale = 1.3f) fun g_small() { skip(); h.graph.settings.update { it.copy(theme = com.laisadevstudio.beatdrop.data.ThemeMode.AMOLED) }; h.pump(800); val t = fill(); h.pump(1500); step("small") { library("small-"); h.state!!.play(t, 0, "Library"); h.pump(2500); h.state!!.openPlayer(); h.pump(1500); h.shot("small-player"); h.state!!.closePlayer(); h.go("equalizer"); h.pump(1500); h.shot("small-eq") } }
    @Test @Config(sdk = [35], qualifiers = "w800dp-h360dp-land-night-xhdpi") fun h_landscape() { skip(); h.pump(800); val t = fill(); h.pump(1500); step("land") { h.go("library"); h.pump(1500); h.state!!.play(t, 0, "Library"); h.pump(2500); h.shot("land-library"); h.state!!.openPlayer(); h.pump(1500); h.shot("land-player") } }
    @Test @Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi") fun i_medium() { skip(); h.pump(800); val t = fill(); h.pump(1500); step("medium") { h.state!!.play(t, 0, "Library"); h.pump(2500); h.state!!.openPlayer(); h.pump(1500); h.shot("medium-player") } }

    /** Presses every control on a page. A press must change something: the picture of the page, the route, a sheet, a toast, the player or a started activity. */
    private fun press(route: String, sheet: (() -> Unit)? = null) {
        val a = h.state!!; val seen = HashSet<String>(); val dead = ArrayList<String>(); var n = 0
        fun open() { while (a.sheets.isNotEmpty()) { rule.runOnUiThread { a.closeSheet() }; h.pump(120) }; rule.runOnUiThread { a.expand.let { if (route != "player") a.closePlayer() }; if (route != "player" && a.nav.currentDestination?.route?.substringBefore('/') != route.substringBefore('/') || a.nav.currentBackStackEntry?.arguments?.getString("x") != route.substringAfter('/', "").ifEmpty { null }) if (route != "player") a.go(route) }; h.pump(450); sheet?.let { rule.runOnUiThread { it() }; h.pump(500) } }
        fun nodes() = rule.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().filter { it.boundsInRoot.let { b -> b.width > 0 && b.height > 0 } }
        fun name(x: androidx.compose.ui.semantics.SemanticsNode) = (x.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() } + x.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text }).joinToString("|").take(60)
        fun <T> androidx.compose.ui.semantics.SemanticsConfiguration.getOrElse(k: androidx.compose.ui.semantics.SemanticsPropertyKey<T>, d: () -> T): T = if (k in this) this[k] else d()
        fun view() = rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString { r -> val sb = StringBuilder(); fun go(x: androidx.compose.ui.semantics.SemanticsNode) { sb.append(name(x)); listOf(androidx.compose.ui.semantics.SemanticsProperties.Selected, androidx.compose.ui.semantics.SemanticsProperties.ToggleableState).forEach { k -> if (k in x.config) sb.append(x.config[k as androidx.compose.ui.semantics.SemanticsPropertyKey<Any>]) }; x.children.forEach(::go) }; go(r); sb.toString() }
        fun mark() = listOf(view(), a.nav.currentBackStackEntry?.id, a.sheets.size, a.pane, a.expand.targetValue, h.graph.engine.state.value.let { listOf(it.playing, it.track?.key, it.shuffle, it.repeat) }, h.graph.settings.now, h.graph.engine.queue.value.map { it.uid }).toString()
        open(); val shadow = org.robolectric.Shadows.shadowOf(rule.activity)
        while (n < 60) {
            val x = nodes().firstOrNull { name(it) !in seen && name(it) !in setOf("Home", "Search", "Library", "Downloads", "Settings", "Back") } ?: break
            val l = name(x); seen += l; n++; if (l.isBlank()) println("PRESS UNNAMED $route '${x.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].label}' ${x.boundsInRoot}"); while (shadow.nextStartedActivity != null) Unit; var before = mark(); for (i in 0 until 12) { h.pump(260); val m = mark(); if (m == before) break; before = m }; val asked = shadow.lastRequestedPermission
            try { rule.runOnUiThread { x.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!() }; h.pump(500); if (mark() == before && shadow.nextStartedActivity == null && shadow.lastRequestedPermission === asked) dead += l } catch (e: Throwable) { println("PRESS CRASH $route '$l' ${e.javaClass.simpleName} ${e.message?.take(200)}"); e.stackTrace.filter { "beatdrop" in it.className }.take(4).forEach { println("PRESS   at $it") } }
            open()
        }
        println("PRESS $route: $n controls${if (dead.isEmpty()) "" else "; no visible change: $dead"}")
    }
    private fun pressAll(vararg r: String) { skip(); h.pump(800); val t = fill(); h.pump(1200); h.state!!.play(t, 0, "Library"); h.pump(1000); r.forEach { x -> try { press(x) } catch (e: Throwable) { println("PRESS FAIL $x ${e.javaClass.simpleName} ${e.message?.take(300)}"); e.stackTrace.filter { "beatdrop" in it.className }.take(4).forEach { println("PRESS   at $it") } } } }
    @Test fun p_press1() = pressAll("library", "downloads", "settings", "settings/look", "settings/playback", "settings/lyrics")
    @Test fun p_press2() = pressAll("settings/sources", "settings/streaming", "settings/downloads", "settings/library", "settings/privacy", "settings/backup", "settings/about", "storage", "equalizer", "stats", "history")
    @Test fun p_press3() { skip(); h.pump(800); val t = fill(); h.pump(1200); val a = h.state!!; a.play(t, 0, "Library"); h.pump(1000)
        press("home") ; press("playlist/1"); press("playlist/3"); press("album/local:Harbor Nights"); press("artist/local:Kesi Arden"); press("libgenre/House")
    }
    @Test fun p_press4() { skip(); h.pump(800); val t = fill(); h.pump(1200); val a = h.state!!; a.play(t, 0, "Library"); h.pump(1000)
        press("library") { com.laisadevstudio.beatdrop.ui.screens.trackMenu(a, t[1]) }
        press("player") { a.openPlayer() }; press("player") { a.openPlayer(com.laisadevstudio.beatdrop.ui.Pane.QUEUE) }; press("player") { a.openPlayer(com.laisadevstudio.beatdrop.ui.Pane.LYRICS) } }
    /** The oldest supported Android and the first one with blur but no shaders. */
    private fun old(tag: String) { skip(); h.pump(1500); val t = fill(); h.pump(1500); step(tag) { h.go("library"); h.pump(1200); h.shot("$tag-library"); h.state!!.play(t, 0, "Library"); h.pump(2500); println("STATE $tag pos=${h.graph.engine.position()}"); h.state!!.openPlayer(); h.pump(1500); h.shot("$tag-player"); h.state!!.closePlayer(); h.go("home"); h.pump(6000); h.shot("$tag-home"); com.laisadevstudio.beatdrop.ui.screens.trackMenu(h.state!!, t[1]); h.pump(1200); h.shot("$tag-menu") } }
    @Test @Config(sdk = [26]) fun q_android8() = old("a8")
    @Test @Config(sdk = [31]) fun r_android12() = old("a12")
}
