package com.laisadevstudio.beatdrop.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

fun Long.asTime(): String {
    val s = max(0, this / 1000)
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

fun Long.asLongDuration(): String {
    val m = this / 60000
    return when { m >= 60 -> "${m / 60} hr ${m % 60} min"; m > 0 -> "$m min"; else -> "${this / 1000} sec" }
}

fun Long.asBytes(): String = when {
    this >= 1L shl 30 -> "%.2f GB".format(Locale.ROOT, this / 1073741824.0)
    this >= 1L shl 20 -> "%.1f MB".format(Locale.ROOT, this / 1048576.0)
    this >= 1024 -> "${this / 1024} KB"
    else -> "$this B"
}

fun Long.compact(): String = when {
    this >= 1_000_000 -> "%.1fM".format(Locale.ROOT, this / 1e6)
    this >= 1_000 -> "%.1fK".format(Locale.ROOT, this / 1e3)
    else -> toString()
}

fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

private val marks = Regex("\\p{Mn}+")
private val junk = Regex("\\((?:official|lyric|audio|video|visuali[sz]er|remaster(?:ed)?)[^)]*\\)|\\[(?:official|lyric|audio|video)[^]]*]", RegexOption.IGNORE_CASE)
private val nonWord = Regex("[^\\p{L}\\p{N}]+")

fun String.fold(): String = Normalizer.normalize(this, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT)
fun String.norm(): String = replace(junk, " ").fold().replace(nonWord, " ").trim()

object Fuzzy {
    fun distance(a: String, b: String, limit: Int = Int.MAX_VALUE): Int {
        if (a == b) return 0
        if (abs(a.length - b.length) > limit) return limit + 1
        // Damerau (adjacent transposition) distance, so "bruna" is one step from "burna".
        var pp = IntArray(b.length + 1)
        var p = IntArray(b.length + 1) { it }
        var c = IntArray(b.length + 1)
        for (i in 1..a.length) {
            c[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                c[j] = min(min(c[j - 1] + 1, p[j] + 1), p[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) c[j] = min(c[j], pp[j - 2] + 1)
            }
            val t = pp; pp = p; p = c; c = t
        }
        return p[b.length]
    }

    private fun word(q: String, w: String): Double {
        if (q == w) return 1.0
        if (w.startsWith(q)) return 0.9
        if (q.length >= 3 && w.contains(q)) return 0.7
        val allowed = if (q.length <= 3) 0 else if (q.length <= 6) 1 else 2
        if (allowed == 0) return 0.0
        val d = distance(q, w, allowed)
        return if (d <= allowed) 0.75 - d * 0.1 else 0.0
    }

    /** 0..1: how well [text] answers [query]; both sides may contain typos. */
    fun score(query: String, text: String): Double {
        val q = query.norm(); val t = text.norm()
        if (q.isEmpty() || t.isEmpty()) return 0.0
        if (q == t) return 1.0
        val qs = q.split(' '); val ts = t.split(' ')
        val hit = qs.sumOf { a -> ts.maxOf { word(a, it) } } / qs.size
        val tight = min(1.0, qs.size.toDouble() / ts.size)
        // One slip in the whole phrase ("burna boi") is a stronger sign than any single word on its own.
        val slips = if (q.length >= 6) distance(q, t, if (q.length >= 10) 2 else 1) else 9
        val near = when (slips) { 1 -> 0.88; 2 -> if (q.length >= 10) 0.8 else 0.0; else -> 0.0 }
        return max(near, hit * 0.85 + tight * 0.1 + if (t.startsWith(q)) 0.04 else 0.0).coerceAtMost(0.99)
    }

    /** Best close-but-different spelling of [query] in [vocabulary], or null when the query is already fine. */
    fun correct(query: String, vocabulary: Collection<String>): String? {
        val q = query.norm()
        if (q.length < 4) return null
        var best: String? = null; var bestD = Int.MAX_VALUE
        val limit = max(1, min(3, q.length / 4))
        for (v in vocabulary) {
            val n = v.norm()
            if (n == q) return null
            val d = distance(q, n, limit)
            if (d <= limit && d < bestD) { best = v; bestD = d }
        }
        return best
    }
}
