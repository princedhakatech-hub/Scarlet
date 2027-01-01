package dev.scarlet.shell

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/**
 * Zero-dependency offline evaluator for `=`:
 * - Arithmetic: +, -, *, /, %, ^, unary +/-, parentheses, decimals
 * - Percentages: `18% of 4500`, `4500 + 18%`, `4500 - 10%`
 * - Bases: `0xff`, `0b1010`, `0o77`, `255 to hex`, `255 to bin`, `255 to oct`
 * - Offline units: km<->mi, m<->ft, cm<->in, kg<->lb, g<->oz, c<->f, l<->gal, gb<->mb, hr<->min, min<->sec
 */
object ScarletCalc {
    private val PCT_OF_REGEX = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*%\\s+of\\s+(-?\\d+(?:\\.\\d+)?)$", RegexOption.IGNORE_CASE)
    private val BASE_ADD_PCT_REGEX = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*([+-])\\s*(\\d+(?:\\.\\d+)?)\\s*%$")
    private val TO_BASE_REGEX = Regex("^(.+?)\\s+to\\s+(hex|bin|oct|dec)$", RegexOption.IGNORE_CASE)
    private val UNIT_REGEX = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*([a-zA-Z]+)\\s+(?:to|in)\\s+([a-zA-Z]+)$", RegexOption.IGNORE_CASE)

    fun evaluate(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 64) return null
        if (!s.any { it.isDigit() }) return null

        // 1. Percentages: `18% of 4500`
        PCT_OF_REGEX.matchEntire(s)?.let { m ->
            val pct = m.groupValues[1].toDoubleOrNull() ?: return null
            val base = m.groupValues[2].toDoubleOrNull() ?: return null
            return formatResult(base * pct / 100.0)
        }

        // 2. Percentages: `4500 + 18%` / `4500 - 10%`
        BASE_ADD_PCT_REGEX.matchEntire(s)?.let { m ->
            val base = m.groupValues[1].toDoubleOrNull() ?: return null
            val op = m.groupValues[2]
            val pct = m.groupValues[3].toDoubleOrNull() ?: return null
            val delta = base * pct / 100.0
            return formatResult(if (op == "+") base + delta else base - delta)
        }

        // 3. Base conversion: `255 to hex|bin|oct|dec` (also supports `0xff to bin`)
        TO_BASE_REGEX.matchEntire(s)?.let { m ->
            val lhs = m.groupValues[1].trim()
            val target = m.groupValues[2].lowercase(Locale.ROOT)
            val n = parseIntLiteral(lhs) ?: return null
            return when (target) {
                "hex" -> if (n < 0) "-0x${(-n).toString(16)}" else "0x${n.toString(16)}"
                "bin" -> if (n < 0) "-0b${(-n).toString(2)}" else "0b${n.toString(2)}"
                "oct" -> if (n < 0) "-0o${(-n).toString(8)}" else "0o${n.toString(8)}"
                "dec" -> n.toString()
                else -> null
            }
        }

        // 4. Bare base literals: `0xff`, `0b1010`, `0o77`
        if (s.startsWith("0x", true) || s.startsWith("0b", true) || s.startsWith("0o", true)) {
            parseIntLiteral(s)?.let { return it.toString() }
        }

        // 5. Offline unit converter: `10 km to mi`, `100 c to f`
        UNIT_REGEX.matchEntire(s)?.let { m ->
            val value = m.groupValues[1].toDoubleOrNull() ?: return null
            val from = m.groupValues[2].lowercase(Locale.ROOT)
            val to = m.groupValues[3].lowercase(Locale.ROOT)
            return convertUnit(value, from, to)?.let { (res, unit) -> "${formatResult(res)} $unit" }
        }

        // 6. Standard recursive-descent arithmetic (+ - * / % ^)
        val p = Parser(s)
        return try {
            val value = p.parseExpr()
            p.skipWs()
            if (!p.isAtEnd() || value.isNaN() || value.isInfinite()) return null
            formatResult(value)
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseIntLiteral(raw: String): Long? {
        val s = raw.trim().lowercase(Locale.ROOT)
        val neg = s.startsWith("-")
        val body = s.removePrefix("-").removePrefix("+")
        val value = when {
            body.startsWith("0x") -> body.substring(2).toLongOrNull(16)
            body.startsWith("0b") -> body.substring(2).toLongOrNull(2)
            body.startsWith("0o") -> body.substring(2).toLongOrNull(8)
            else -> body.toLongOrNull(10)
        } ?: return null
        return if (neg) -value else value
    }

    private fun normUnit(u: String): String = when (u) {
        "km", "kms", "kilometer", "kilometers" -> "km"
        "mi", "mile", "miles" -> "mi"
        "m", "meter", "meters" -> "m"
        "ft", "foot", "feet" -> "ft"
        "cm", "cms" -> "cm"
        "in", "inch", "inches" -> "in"
        "kg", "kgs", "kilo", "kilos" -> "kg"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "g", "gm", "gram", "grams" -> "g"
        "oz", "ounce", "ounces" -> "oz"
        "c", "celsius" -> "c"
        "f", "fahrenheit" -> "f"
        "l", "ltr", "liter", "liters", "litre", "litres" -> "l"
        "gal", "gallon", "gallons" -> "gal"
        "gb" -> "gb"
        "mb" -> "mb"
        "hr", "hrs", "h", "hour", "hours" -> "hr"
        "min", "mins", "minute", "minutes" -> "min"
        "s", "sec", "secs", "second", "seconds" -> "sec"
        else -> u
    }

    private fun convertUnit(v: Double, rawFrom: String, rawTo: String): Pair<Double, String>? {
        val f = normUnit(rawFrom)
        val t = normUnit(rawTo)
        if (f == t) return v to t
        val res = when ("$f->$t") {
            "km->mi" -> v * 0.621371192
            "mi->km" -> v * 1.609344
            "m->ft" -> v * 3.280839895
            "ft->m" -> v / 3.280839895
            "cm->in" -> v / 2.54
            "in->cm" -> v * 2.54
            "kg->lb" -> v * 2.204622622
            "lb->kg" -> v / 2.204622622
            "g->oz" -> v / 28.349523125
            "oz->g" -> v * 28.349523125
            "c->f" -> v * 9.0 / 5.0 + 32.0
            "f->c" -> (v - 32.0) * 5.0 / 9.0
            "l->gal" -> v * 0.264172052
            "gal->l" -> v / 0.264172052
            "gb->mb" -> v * 1024.0
            "mb->gb" -> v / 1024.0
            "hr->min" -> v * 60.0
            "min->hr" -> v / 60.0
            "min->sec" -> v * 60.0
            "sec->min" -> v / 60.0
            else -> return null
        }
        return res to t
    }

    private fun formatResult(v: Double): String {
        val rounded = if (abs(v - floor(v)) < 1e-9 && abs(v) < 1e15) {
            v.toLong().toString()
        } else {
            String.format(Locale.US, "%.6f", v).trimEnd('0').trimEnd('.')
        }
        return if (rounded == "-0") "0" else rounded
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun parseExpr(): Double {
            var left = parseTerm()
            while (true) {
                skipWs()
                if (isAtEnd()) break
                val ch = src[pos]
                if (ch == '+' || ch == '-') {
                    pos++
                    val right = parseTerm()
                    left = if (ch == '+') left + right else left - right
                } else break
            }
            return left
        }

        private fun parseTerm(): Double {
            var left = parsePower()
            while (true) {
                skipWs()
                if (isAtEnd()) break
                val ch = src[pos]
                if (ch == '*' || ch == '/' || ch == '%') {
                    pos++
                    val right = parsePower()
                    left = when (ch) {
                        '*' -> left * right
                        '/' -> if (right == 0.0) Double.NaN else left / right
                        else -> if (right == 0.0) Double.NaN else left % right
                    }
                } else break
            }
            return left
        }

        private fun parsePower(): Double {
            val base = parseFactor()
            skipWs()
            if (!isAtEnd() && src[pos] == '^') {
                pos++
                val exp = parsePower()
                return base.pow(exp)
            }
            return base
        }

        private fun parseFactor(): Double {
            skipWs()
            if (isAtEnd()) throw IllegalArgumentException("eof")
            val ch = src[pos]
            if (ch == '+') {
                pos++
                return parseFactor()
            }
            if (ch == '-') {
                pos++
                return -parseFactor()
            }
            if (ch == '(') {
                pos++
                val v = parseExpr()
                skipWs()
                if (isAtEnd() || src[pos] != ')') throw IllegalArgumentException("unclosed")
                pos++
                return v
            }
            val start = pos
            var seenDot = false
            while (pos < src.length) {
                val c = src[pos]
                if (c.isDigit()) pos++
                else if (c == '.' && !seenDot) {
                    seenDot = true
                    pos++
                } else break
            }
            if (pos == start) throw IllegalArgumentException("bad token")
            return src.substring(start, pos).toDouble()
        }
    }
}
