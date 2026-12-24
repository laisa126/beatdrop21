package com.laisadevstudio.beatdrop.data

import android.content.Context
import com.laisadevstudio.beatdrop.BuildConfig
import com.laisadevstudio.beatdrop.core.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resumeWithException
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Runs the call without holding a thread hostage: cancelling the coroutine closes the connection at once. */
suspend fun <T> Call.read(f: (Response) -> T): T = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (c.isActive) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { val r = runCatching { response.use(f) }; if (c.isActive) r.fold({ c.resumeWith(Result.success(it)) }) { c.resumeWithException(it) } }
    })
}

class HttpError(val code: Int, url: String) : IOException("HTTP $code from ${url.toHttpUrl().host}")

class Http(context: Context) {
    val userAgent = "BeatDrop/${BuildConfig.VERSION_NAME} (Android)"
    private val dir = File(context.cacheDir, "http")

    val client: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(dir, 40L shl 20))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", userAgent).build()) }
        .build()

    /** Media connections: no response cache (Media3 owns that) and a longer read timeout. */
    val media: OkHttpClient = client.newBuilder().cache(null).readTimeout(30, TimeUnit.SECONDS).build()

    fun url(base: String, vararg q: Pair<String, Any?>): String = base.toHttpUrl().newBuilder().apply {
        q.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) }
    }.build().toString()

    /** GET with a freshness window; on failure falls back to a stale cached copy when one exists. */
    suspend fun text(url: String, maxAgeMin: Int = 10, retries: Int = 1): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
        var last: IOException? = null
        repeat(retries + 1) { attempt ->
            try {
                client.newBuilder().addNetworkInterceptor { c ->
                    c.proceed(c.request()).newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=${maxAgeMin * 60}").build()
                }.build().newCall(req.build()).read { r ->
                    if (!r.isSuccessful) throw HttpError(r.code, url)
                    r.body!!.string()
                }.let { return@withContext it }
            } catch (e: IOException) {
                last = e
                if (e is HttpError && e.code in 400..499 && e.code != 429) throw e
                if (attempt < retries) delay(600L * (attempt + 1))
            }
        }
        val stale = CacheControl.Builder().onlyIfCached().maxStale(14, TimeUnit.DAYS).build()
        runCatching { client.newCall(req.cacheControl(stale).build()).execute() }.getOrNull()?.use { if (it.isSuccessful) return@withContext it.body!!.string() }
        throw last!!
    }

    suspend fun json(url: String, maxAgeMin: Int = 10): JsonObject = AppJson.parseToJsonElement(text(url, maxAgeMin)).jsonObject

    fun cacheSize() = client.cache?.size() ?: 0
    fun clearCache() { client.cache?.evictAll() }
}

// Tolerant accessors: provider payloads change shape, and a missing field must never crash a screen.
fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
fun JsonObject.long(k: String): Long = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0
fun JsonObject.int(k: String): Int = long(k).toInt()
fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
fun JsonObject.arr(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
/** Archive metadata returns either one string or a list of them. */
fun JsonObject.strs(k: String): List<String> = when (val v = this[k]) {
    is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    is JsonPrimitive -> listOfNotNull(v.contentOrNull)
    else -> emptyList()
}
