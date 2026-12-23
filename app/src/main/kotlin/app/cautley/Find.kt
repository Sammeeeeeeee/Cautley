package app.cautley

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim()

/** "YouTube Music" is you, tube, music. */
fun words(name: String) = name.replace(HUMP, " ").split(BREAK).map(::plain).filter(String::isNotEmpty)

/** Worse than this is a guess, not a match. */
const val SURE = 2f

/** How well a name answers what was typed: 0 is best, [SURE] and up are likely slips of the thumb, null is no match. */
fun match(name: String, words: List<String>, query: String) = sure(name, words, query) ?: guess(name, words, query)

fun sure(name: String, words: List<String>, query: String): Float? = when {
    name == query -> 0f
    name.startsWith(query) || words.any { it.startsWith(query) } -> 1f
    words.joinToString("") { it.take(1) }.startsWith(query) || query in name -> 1.5f
    else -> null
}

fun guess(name: String, words: List<String>, query: String): Float? {
    if (query.length < 3) return null
    val slip = (words + words.joinToString("") + name).minOf { slips(query, it) }
    val most = if (query.length < 6) 1f else 2f
    return when {
        slip <= most -> SURE + slip
        skips(query, words.joinToString("")) -> SURE + most
        else -> null
    }
}

/** Best matches first, and among equals whatever is opened most. Guesses only when nothing fits. */
fun search(apps: List<App>, typed: String): List<App> {
    val query = plain(typed)
    if (query.isEmpty()) return apps
    fun by(how: (String, List<String>, String) -> Float?) = apps.mapNotNull { app -> how(app.key, app.words, query)?.let { it to app } }
    return by(::sure).ifEmpty { by(::guess) }.sortedBy { it.first }.map { it.second }
}

fun isSure(app: App, typed: String) = sure(app.key, app.words, plain(typed)) != null

/** The fewest wrong, missing, extra or swapped letters between [typed] and the start of [word]. */
private fun slips(typed: String, word: String): Float {
    var older = FloatArray(0)
    var last = FloatArray(word.length + 1) { it.toFloat() }
    for (i in 1..typed.length) {
        val row = FloatArray(word.length + 1)
        row[0] = i.toFloat()
        for (j in 1..word.length) {
            row[j] = min(min(last[j], row[j - 1]) + 1, last[j - 1] + apart(typed[i - 1], word[j - 1]))
            if (i > 1 && j > 1 && typed[i - 1] == word[j - 2] && typed[i - 2] == word[j - 1]) row[j] = min(row[j], older[j - 2] + .7f)
        }
        older = last
        last = row
    }
    return last.min()
}

/** A neighbouring key is an easier slip than a distant one. */
private fun apart(a: Char, b: Char): Float {
    if (a == b) return 0f
    val (ax, ay) = key(a) ?: return 1f
    val (bx, by) = key(b) ?: return 1f
    return if (hypot(ax - bx, ay - by) < 1.3f) .6f else 1f
}

private fun key(letter: Char): Pair<Float, Float>? {
    KEYS.forEachIndexed { y, row -> row.indexOf(letter).let { if (it >= 0) return it + y * .5f to y.toFloat() } }
    return null
}

/** "wtsp" for WhatsApp: the right letters in order, with some left out. */
private fun skips(typed: String, name: String): Boolean {
    if (typed.first() != name.firstOrNull() || abs(typed.length - name.length) > typed.length) return false
    var at = 0
    return typed.all { letter -> name.indexOf(letter, at).also { at = it + 1 } >= 0 }
}

private val KEYS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val MARKS = Regex("\\p{Mn}+")
private val HUMP = Regex("(?<=\\p{Ll})(?=\\p{Lu})")
private val BREAK = Regex("[^\\p{L}\\p{M}\\p{N}]+")
