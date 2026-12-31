package dev.scarlet.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Custom mechanical OLED-black & blood-red Hacker Keyboard (Scarlet IME).
 * Reused BOTH embedded inside Scarlet (so the mockup aesthetic works immediately out of the box)
 * and inside ScarletImeService (system-wide across Termux & other apps).
 */
class ScarletImeView(
    context: Context,
    private val listener: KeyListener
) : View(context) {

    enum class Mode { LOCK, SHELL, CODE }

    interface KeyListener {
        fun onText(text: String)
        fun onBackspace()
        fun onEnter()
        fun onSpecial(code: String) // "ESC", "TAB", "CTRL", "LEFT", "RIGHT", "UP", "DOWN"
    }

    private data class KeyCap(
        val label: String,
        val output: String,
        val rect: RectF,
        val isAccent: Boolean = false,
        val isSpecial: Boolean = false
    )

    var mode: Mode = Mode.SHELL
        set(value) {
            field = value
            rebuildKeys()
            invalidate()
        }

    private var shifted = false
    private var ctrlArmed = false
    private var symLayer = false
    private val keys = mutableListOf<KeyCap>()
    private var activeKeyIndex = -1

    private val bgPaint = Paint().apply { color = ScarletPalette.BLACK }
    private val topRulePaint = Paint().apply {
        color = ScarletPalette.BORDER_DIM
        strokeWidth = 2f
    }
    private val keyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val keyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ScarletPalette.dp(context, 1f).toFloat()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ScarletPalette.MONO_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildKeys()
    }

    private fun rowsForCurrentState(): List<Pair<Float, List<Triple<String, String, Float>>>> {
        val utilRow: List<Triple<String, String, Float>> = when (mode) {
            Mode.LOCK -> listOf(
                Triple("ESC", "SPECIAL:ESC", 1f),
                Triple("TAB", "SPECIAL:TAB", 1f),
                Triple("CTRL", "SPECIAL:CTRL", 1f),
                Triple("-", "-", 1f),
                Triple(if (shifted) "SHF*" else "SHFT", "SHIFT", 1f),
                Triple("DEL", "BKSP", 1f)
            )
            Mode.SHELL -> listOf(
                Triple("ESC", "SPECIAL:ESC", 1.15f),
                Triple("TAB", "SPECIAL:TAB", 1.15f),
                Triple(if (ctrlArmed) "CTL*" else "CTRL", "SPECIAL:CTRL", 1.25f),
                Triple("|", "|", 0.85f),
                Triple("/", "/", 0.85f),
                Triple(">", ">", 0.85f),
                Triple("~", "~", 0.85f),
                Triple("↑", "SPECIAL:UP", 0.85f),
                Triple("↓", "SPECIAL:DOWN", 0.85f)
            )
            Mode.CODE -> listOf(
                Triple("ESC", "SPECIAL:ESC", 1.15f),
                Triple("TAB", "SPECIAL:TAB", 1.15f),
                Triple(if (ctrlArmed) "CTL*" else "CTRL", "SPECIAL:CTRL", 1.25f),
                Triple("{", "{", 0.85f),
                Triple("}", "}", 0.85f),
                Triple("[", "[", 0.85f),
                Triple("]", "]", 0.85f),
                Triple(";", ";", 0.85f),
                Triple("=", "=", 0.85f)
            )
        }

        val numRow = "1234567890".map { ch -> Triple(ch.toString(), ch.toString(), 1f) }

        val r1 = if (symLayer) {
            listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")").map { Triple(it, it, 1f) }
        } else {
            "qwertyuiop".map { ch ->
                val s = if (shifted) ch.uppercaseChar().toString() else ch.toString()
                Triple(ch.uppercaseChar().toString(), s, 1f)
            }
        }

        val r2 = if (symLayer) {
            listOf("-", "_", "=", "+", "[", "]", "{", "}", "\\", "/").map { Triple(it, it, 1f) }
        } else {
            "asdfghjkl".map { ch ->
                val s = if (shifted) ch.uppercaseChar().toString() else ch.toString()
                Triple(ch.uppercaseChar().toString(), s, 1f)
            }
        }

        val r3Center = if (symLayer) {
            listOf(":", ";", "'", "\"", "<", ">", "?").map { Triple(it, it, 1f) }
        } else {
            "zxcvbnm".map { ch ->
                val s = if (shifted) ch.uppercaseChar().toString() else ch.toString()
                Triple(ch.uppercaseChar().toString(), s, 1f)
            }
        }
        val r3 = listOf(Triple(if (shifted) "SHF*" else "SHFT", "SHIFT", 1.45f)) +
            r3Center +
            listOf(Triple("BKSP", "BKSP", 1.45f))

        val r4 = if (mode == Mode.LOCK) {
            listOf(
                Triple("SPACE", " ", 4.2f),
                Triple("ENTER", "ENTER", 1.8f)
            )
        } else {
            listOf(
                Triple(if (symLayer) "ABC" else "SYM", "SYM", 1.25f),
                Triple(",", ",", 0.9f),
                Triple("[____]", " ", 3.7f),
                Triple(".", ".", 0.9f),
                Triple(if (mode == Mode.CODE) "EXEC" else "RET", "ENTER", 1.6f)
            )
        }

        return listOf(
            0.88f to utilRow,
            0.94f to numRow,
            1.02f to r1,
            1.02f to r2,
            1.02f to r3,
            1.05f to r4
        )
    }

    private fun rebuildKeys() {
        keys.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padX = ScarletPalette.dp(context, 4f).toFloat()
        val padTop = ScarletPalette.dp(context, 6f).toFloat()
        val padBottom = ScarletPalette.dp(context, 6f).toFloat()
        val gapX = ScarletPalette.dp(context, 3.5f).toFloat()
        val gapY = ScarletPalette.dp(context, 4.5f).toFloat()

        val rows = rowsForCurrentState()
        val totalWeightY = rows.sumOf { it.first.toDouble() }.toFloat()
        val availH = h - padTop - padBottom - gapY * (rows.size - 1)

        var y = padTop
        for ((rowWeight, items) in rows) {
            val rowH = availH * (rowWeight / totalWeightY)
            val totalWeightX = items.sumOf { it.third.toDouble() }.toFloat()
            val sideInset = if (items.size == 9) (w * 0.045f) else 0f
            val availW = w - padX * 2f - sideInset * 2f - gapX * (items.size - 1)

            var x = padX + sideInset
            for ((label, output, weight) in items) {
                val kw = availW * (weight / totalWeightX)
                val rect = RectF(x, y, x + kw, y + rowH)
                val isAccent = output == "ENTER"
                val isSpecial = output.startsWith("SPECIAL:") || output == "SHIFT" ||
                    output == "BKSP" || output == "SYM"
                keys.add(KeyCap(label, output, rect, isAccent = isAccent, isSpecial = isSpecial))
                x += kw + gapX
            }
            y += rowH + gapY
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        canvas.drawLine(0f, 1f, width.toFloat(), 1f, topRulePaint)

        val corner = ScarletPalette.dp(context, 2f).toFloat()
        val baseTextSize = ScarletPalette.dp(context, 14f).toFloat()
        val smallTextSize = ScarletPalette.dp(context, 10.5f).toFloat()

        for (i in keys.indices) {
            val k = keys[i]
            val pressed = i == activeKeyIndex

            keyFillPaint.color = when {
                k.isAccent && pressed -> ScarletPalette.SCARLET_BRIGHT
                k.isAccent -> 0xFF3A060B.toInt()
                pressed -> ScarletPalette.KEY_PRESSED
                else -> ScarletPalette.KEY_BG
            }
            keyBorderPaint.color = when {
                k.isAccent -> ScarletPalette.CRIMSON
                pressed -> ScarletPalette.SCARLET_BRIGHT
                k.isSpecial && ((k.output == "SHIFT" && shifted) || (k.output == "SPECIAL:CTRL" && ctrlArmed)) ->
                    ScarletPalette.SCARLET_BRIGHT
                else -> ScarletPalette.BORDER_KEY
            }
            canvas.drawRoundRect(k.rect, corner, corner, keyFillPaint)
            canvas.drawRoundRect(k.rect, corner, corner, keyBorderPaint)

            textPaint.color = when {
                k.isAccent -> ScarletPalette.TEXT_MAIN
                pressed -> ScarletPalette.TEXT_MAIN
                k.label.length > 1 && k.label != "[____]" -> ScarletPalette.TEXT_OK
                else -> ScarletPalette.SCARLET_BRIGHT
            }
            textPaint.textSize = if (k.label.length > 2) smallTextSize else baseTextSize
            val cy = k.rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(k.label, k.rect.centerX(), cy, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val idx = keys.indexOfFirst { it.rect.contains(event.x, event.y) }
                if (idx != activeKeyIndex) {
                    activeKeyIndex = idx
                    if (event.actionMasked == MotionEvent.ACTION_DOWN && idx >= 0) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val idx = activeKeyIndex
                activeKeyIndex = -1
                if (idx in keys.indices) {
                    dispatchKey(keys[idx])
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activeKeyIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dispatchKey(k: KeyCap) {
        when {
            k.output == "SHIFT" -> {
                shifted = !shifted
                rebuildKeys()
            }
            k.output == "SYM" -> {
                symLayer = !symLayer
                rebuildKeys()
            }
            k.output == "BKSP" -> listener.onBackspace()
            k.output == "ENTER" -> listener.onEnter()
            k.output == "SPECIAL:CTRL" -> {
                ctrlArmed = !ctrlArmed
                rebuildKeys()
            }
            k.output.startsWith("SPECIAL:") -> listener.onSpecial(k.output.removePrefix("SPECIAL:"))
            else -> {
                if (ctrlArmed && k.output.length == 1) {
                    val ch = k.output[0].lowercaseChar()
                    ctrlArmed = false
                    rebuildKeys()
                    listener.onSpecial("CTRL+$ch")
                } else {
                    listener.onText(k.output)
                    // In LOCK mode keep shift manual? Actually auto-lower after 1 char feels natural
                    if (shifted && k.output.length == 1 && k.output[0].isLetter()) {
                        shifted = false
                        rebuildKeys()
                    }
                }
            }
        }
    }
}
