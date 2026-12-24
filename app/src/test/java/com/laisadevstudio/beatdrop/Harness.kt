package com.laisadevstudio.beatdrop

import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.laisadevstudio.beatdrop.core.Track
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File

/** Drives the real activity: pumps the main looper, the Compose clock and real background threads together. */
class Harness(val rule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>, private val shots: String) {
    val app get() = ApplicationProvider.getApplicationContext<BeatDropApp>()
    val graph get() = app.graph
    fun pump(ms: Long, until: () -> Boolean = { false }): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (until()) return true; Thread.sleep(12); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(32)); rule.mainClock.advanceTimeBy(32) }; return until() }
    /** The first frame after an image loads is the start of its fade, so one frame is drawn and thrown away. */
    fun shot(name: String) { grab(); pump(500); grab(); pump(400); val b = grab(); val f = File(shots, "$name.png"); f.parentFile!!.mkdirs(); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun grab(): Bitmap { val v = rule.activity.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val done = java.util.concurrent.atomic.AtomicInteger(-1); android.view.PixelCopy.request(rule.activity.window, b, { done.set(it) }, android.os.Handler(Looper.getMainLooper())); pump(3000) { done.get() >= 0 }; return b }
    fun go(route: String) { rule.runOnUiThread { state!!.go(route) } }
    val state get() = MainActivityAccess.app(rule.activity)
    fun tap(text: String) = rule.onAllNodes(hasText(text) or hasContentDescription(text)).filter(hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    fun type(label: String, text: String) = rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(text)
    fun scroll(px: Float) = rule.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
    fun see(text: String) = rule.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    companion object { fun online(on: Boolean) { val cm = ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(ConnectivityManager::class.java); val c = ShadowNetworkCapabilities.newInstance(); if (on) { shadowOf(c).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET); shadowOf(c).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED); shadowOf(c).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED); shadowOf(c).addTransportType(NetworkCapabilities.TRANSPORT_WIFI) }; shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, c); shadowOf(cm).networkCallbacks.forEach { it.onCapabilitiesChanged(cm.activeNetwork!!, c) } } }
}

object MainActivityAccess { fun app(a: MainActivity) = a.javaClass.getDeclaredField("app").apply { isAccessible = true }.get(a) as com.laisadevstudio.beatdrop.ui.AppState? }
