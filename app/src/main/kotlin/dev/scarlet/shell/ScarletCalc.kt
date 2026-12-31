package dev.scarlet.shell

import kotlin.math.abs
import kotlin.math.floor

/**
 * Tiny zero-dependency recursive-descent arithmetic evaluator (`= 240*1.18`).
 * Supports +, -, *, /, %, unary +/-, parentheses, and decimals. Zero reflection / zero eval().
 */
object ScarletCalc {
    fun evaluate(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 64) return null
        // Reject strings without any digits
        if (!s.any { it.isDigit() }) return null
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

    private fun formatResult(v: Double): String {
        val rounded = if (abs(v - floor(v)) < 1e-9 && abs(v) < 1e15) {
            v.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.6f", v).trimEnd('0').trimEnd('.')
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
            var left = parseFactor()
            while (true) {
                skipWs()
                if (isAtEnd()) break
                val ch = src[pos]
                if (ch == '*' || ch == '/' || ch == '%') {
                    pos++
                    val right = parseFactor()
                    left = when (ch) {
                        '*' -> left * right
                        '/' -> if (right == 0.0) Double.NaN else left / right
                        else -> if (right == 0.0) Double.NaN else left % right
                    }
                } else break
            }
            return left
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
