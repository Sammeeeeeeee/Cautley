package app.cautley

import java.math.BigDecimal
import java.math.MathContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** What [typed] comes to, or null if it is no sum. One that is not finished counts as far as it goes. */
fun sum(typed: String, where: Locale = Locale.getDefault()): Double? {
    if (typed.length > 200 || DATED.containsMatchIn(typed)) return null
    val signs = signs(typed.trim().trimEnd('=', ' '), DecimalFormatSymbols.getInstance(where).decimalSeparator)?.dropLastWhile { it in LEADS } ?: return null
    return runCatching { Sum(signs).all() }.getOrNull()?.takeIf(Double::isFinite)?.let { BigDecimal(it).round(MathContext(14)).toDouble() + 0.0 }
}

/** As it is written there. It is [copied] without the marks between thousands. */
fun number(it: Double, copied: Boolean = false, where: Locale = Locale.getDefault()): String =
    if (it != 0.0 && abs(it) !in 1e-9..<1e15) DecimalFormat("0.#########E0", DecimalFormatSymbols.getInstance(where)).format(it)
    else NumberFormat.getInstance(where).apply { maximumFractionDigits = 10; isGroupingUsed = !copied }.format(it)

private val DATED = Regex("^\\s*(\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{4}[/-]\\d{1,2}[/-]\\d{1,2})\\s*$")
private val PIECE = Regex("\\s*(?:(\\d[\\d.,]*|[.,]\\d+)|(sqrt|ln|log|abs|pi|of|off|x)(?![\\p{L}])|([-+*/^()%×÷·−√π]))")
/** What needs something after it. */
private val LEADS = setOf("+", "-", "*", "/", "^", "(", "of", "off", "sqrt", "ln", "log", "abs")

private fun signs(typed: String, point: Char): List<String>? = buildList {
    var at = 0
    while (at < typed.length) {
        val it = PIECE.matchAt(typed.lowercase(), at) ?: return null
        val (number, word, sign) = it.destructured
        add(
            when {
                number.isNotEmpty() -> read(number, point) ?: return null
                word == "x" || sign == "×" || sign == "·" -> "*"
                word == "pi" || sign == "π" -> "${Math.PI}"
                sign == "÷" -> "/"
                sign == "−" -> "-"
                sign == "√" -> "sqrt"
                else -> word + sign
            },
        )
        at = it.range.last + 1
    }
}

/** With three digits after it, the mark that is not the [point] stands between thousands. No number begins with a nought, but many a telephone's does. */
private fun read(number: String, point: Char): String? {
    val other = if (point == ',') '.' else ','
    val plain = if (Regex("\\d{1,3}(\\$other\\d{3})+(\\$point\\d*)?").matches(number)) number.filter { it != other } else number.replace(other, point)
    val said = plain.replace(point, '.')
    return said.takeIf { it.count('.'::equals) <= 1 && !(it.length > 1 && it[0] == '0' && it[1] != '.') }
}

private class Sum(private val signs: List<String>) {
    private var at = 0
    private var did = false
    /** Whether what was read last is so many in a hundred, and nothing else. */
    private var share = false

    private fun next(vararg any: String) = signs.getOrNull(at)?.takeIf { it in any }?.also { at++ }

    fun all() = added().also { if (at < signs.size || !did) error("no sum") }

    private fun added(): Double {
        var all = times()
        while (true) {
            val by = next("+", "-") ?: return all
            did = true
            val more = times().let { if (share) all * it else it }
            share = false
            all = if (by == "+") all + more else all - more
        }
    }

    private fun times(): Double {
        var all = signed()
        while (true) {
            val by = next("*", "/", "of", "off") ?: if (signs.getOrNull(at) in OPENS) "*" else return all
            did = true
            val more = signed()
            share = false
            all = when (by) {
                "/" -> all / more
                "off" -> more * (1 - all)
                else -> all * more
            }
        }
    }

    private fun signed(): Double = if (next("-") != null) -signed() else if (next("+") != null) signed() else raised()

    private fun raised(): Double {
        val all = one()
        if (next("^") == null) return all
        did = true
        return all.pow(signed()).also { share = false }
    }

    private fun one(): Double {
        val it = signs[at++]
        share = false
        val all = when (it) {
            "(" -> added().also { share = false; if (at < signs.size && next(")") == null) error("no sum") }
            "sqrt" -> sqrt(one()).also { did = true }
            "ln" -> ln(one()).also { did = true }
            "log" -> log10(one()).also { did = true }
            "abs" -> abs(one()).also { did = true }
            else -> it.toDouble()
        }
        if (next("%") == null) return all
        share = true
        return all / 100
    }

    private companion object {
        val OPENS = setOf("(", "sqrt", "ln", "log", "abs")
    }
}
