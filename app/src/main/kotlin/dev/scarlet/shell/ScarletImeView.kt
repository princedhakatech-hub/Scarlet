package dev.scarlet.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.SparseIntArray
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Custom mechanical OLED-black & blood-red Hacker Keyboard (Scarlet IME).
 * Reused BOTH embedded inside Scarlet (instant mockup fidelity out of the box)
 * and inside ScarletImeService (system-wide across Termux & other apps).
 *
 * v0.0.8 upgrades:
 * - Zero duplicate keys across every mode & symbol page (LOCK, LOCK+password, SHELL, CODE, SYM1, SYM2)
 * - Clean 5-row Mode.LOCK with taller thumb-friendly keys + real visible SPACE key
 * - Password-safe `isSystemPasswordMode` toggle (swaps CLR -> SYM so system passwords support symbols)
 * - Renamed cryptic `[____]` to crisp visible `SPACE` (keeping horizontal trackpad cursor scrub)
 * - Fixed `sideInset` bug (indents ONLY `asdfghjkl`, never utility rows)
 * - Multi-touch pointerId tracking for fast rolling two-thumb typing
 * - Hold-to-repeat on BKSP & arrow keys (`←`, `→`, `↑`, `↓`)
 * - Double-tap SHFT for CAPS lock + true-case legends in LOCK mode
 * - Integer-snapped crisp 1px borders + zero-allocation `onDraw()`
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
        fun onSpecial(code: String) // "ESC", "TAB", "LEFT", "RIGHT", "UP", "DOWN", "CTRL+x", "KB_CYCLE", "HIDE"
    }

    private data class KeySpec(
        val label: String,
        val output: String,
        val weight: Float
    )

    private data class RowSpec(
        val weightY: Float,
        val items: List<KeySpec>,
        val insetHomeRow: Boolean = false
    )

    private data class KeyCap(
        val label: String,
        val output: String,
        val rect: RectF,
        val hitRect: RectF,
        val textSize: Float,
        val baselineY: Float,
        val isAccent: Boolean,
        val isSpecial: Boolean,
        val isLit: Boolean
    )

    var mode: Mode = Mode.SHELL
        set(value) {
            if (field == value) return
            field = value
            symPage = 0
            shifted = false
            capsLock = false
            ctrlArmed = false
            stopRepeat()
            dismissPopupImmediate()
            rebuildKeys()
            invalidate()
        }

    /** Dynamic Enter keycap label (used by ScarletImeService for GO/SRCH/SEND/DONE/NEXT). */
    var enterLabelOverride: String? = null
        set(value) {
            if (field == value) return
            field = value
            rebuildKeys()
            invalidate()
        }

    /** True when ScarletImeService serves a system password field (enables SYM cycling in LOCK mode). */
    var isSystemPasswordMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value && mode == Mode.LOCK) symPage = 0
            rebuildKeys()
            invalidate()
        }

    /** Shows optional keyboard-cycle hint on system-wide IME. */
    var showModeCycleKey: Boolean = false
        set(value) {
            field = value
            rebuildKeys()
            invalidate()
        }

    /** Shows top-right collapse button (`⌄`, SPECIAL:HIDE) on SHELL/CODE modes. */
    var showHideKey: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            rebuildKeys()
            invalidate()
        }

    var hapticsEnabled: Boolean = true
    var popupEnabled: Boolean = true
    var soundEngine: ScarletSoundEngine? = null

    // Zero-IPC, zero-allocation Canvas key magnification overlay (120 FPS silky!)
    private var keyPopup: PopupWindow? = null
    private var bubbleView: PopupBubbleView? = null
    private val popupW = ScarletPalette.dp(context, 48f)
    private val popupH = ScarletPalette.dp(context, 56f)
    private val popupGap = ScarletPalette.dp(context, 6f)
    private val popupEdgePad = ScarletPalette.dp(context, 4f)
    private val popupTopExtra = popupH + popupGap + ScarletPalette.dp(context, 6f)
    private val popupRadius = ScarletPalette.dpF(context, 6f)
    private val popupStrokePx = ScarletPalette.dpMin1(context, 1.5f).toFloat()
    private val popupTextSizePx = ScarletPalette.dpF(context, 26f)
    private val popupLoc = IntArray(2)
    private var popupAnchorW = 0
    private var popupAnchorH = 0
    private var popupAnchorX = -1
    private var popupAnchorY = -1
    private val popupHideRunnable = Runnable {
        bubbleView?.beginFadeOut()
    }

    private inner class PopupBubbleView(ctx: Context) : View(ctx) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = popupStrokePx
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = ScarletPalette.MONO_BOLD
            textAlign = Paint.Align.CENTER
            textSize = popupTextSizePx
        }
        private val rect = RectF()
        private var label = ""
        private var cx = 0f
        private var bottomY = 0f
        private var visible = false
        private var fading = false
        private var popStartMs = 0L
        private var fadeStartMs = 0L

        fun applyThemeColors() {
            fillPaint.color = ScarletPalette.KEY_ACCENT_BG
            borderPaint.color = ScarletPalette.SCARLET_BRIGHT
            labelPaint.color = ScarletPalette.TEXT_MAIN
            invalidate()
        }

        fun showBubble(centerX: Float, bubbleBottomY: Float, text: String) {
            label = text
            cx = centerX
            bottomY = bubbleBottomY
            visible = true
            fading = false
            popStartMs = SystemClock.uptimeMillis()
            invalidate()
        }

        fun beginFadeOut() {
            if (!visible || fading) return
            fading = true
            fadeStartMs = SystemClock.uptimeMillis()
            invalidate()
        }

        fun hideImmediate() {
            visible = false
            fading = false
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (!visible) return
            val now = SystemClock.uptimeMillis()
            val popT = ((now - popStartMs) / 48f).coerceIn(0f, 1f)
            // Subtle crisp ease-out overshoot (zero animator allocation!)
            val scale = 0.86f + 0.14f * (1f - (1f - popT) * (1f - popT)) +
                if (popT < 1f) 0.04f * kotlin.math.sin(popT * Math.PI).toFloat() else 0f

            var alpha = 1f
            if (fading) {
                val fadeT = ((now - fadeStartMs) / 58f).coerceIn(0f, 1f)
                alpha = 1f - fadeT
                if (fadeT >= 1f) {
                    visible = false
                    fading = false
                    return
                }
            }
            val aInt = (alpha * 255f).roundToInt().coerceIn(0, 255)
            val baseFill = ScarletPalette.KEY_ACCENT_BG
            val baseBorder = ScarletPalette.SCARLET_BRIGHT
            val baseText = ScarletPalette.TEXT_MAIN
            fillPaint.color = (aInt shl 24) or (baseFill and 0x00FFFFFF)
            borderPaint.color = (aInt shl 24) or (baseBorder and 0x00FFFFFF)
            labelPaint.color = (aInt shl 24) or (baseText and 0x00FFFFFF)

            val hw = (popupW * scale) / 2f
            val hh = (popupH * scale)
            val clampedCx = cx.coerceIn(popupEdgePad + hw, (width - popupEdgePad - hw).coerceAtLeast(popupEdgePad + hw))
            val top = (bottomY - hh).coerceAtLeast(2f)
            rect.set(clampedCx - hw, top, clampedCx + hw, top + hh)

            canvas.drawRoundRect(rect, popupRadius, popupRadius, fillPaint)
            canvas.drawRoundRect(rect, popupRadius, popupRadius, borderPaint)
            labelPaint.textSize = popupTextSizePx * scale
            val baseline = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(label, rect.centerX(), baseline, labelPaint)

            if (popT < 1f || fading) {
                postInvalidateOnAnimation()
            }
        }
    }

    /** Allows hardware Volume-Down key to arm CTRL modifier Termux-style. */
    fun armCtrlOneShot() {
        ctrlArmed = true
        rebuildKeys()
        invalidate()
    }

    fun refreshTheme() {
        bgPaint.color = ScarletPalette.BLACK
        topRulePaint.color = ScarletPalette.BORDER_DIM
        bubbleView?.applyThemeColors()
        rebuildKeys()
        invalidate()
    }

    private var shifted = false
    private var capsLock = false
    private var ctrlArmed = false
    private var symPage = 0 // 0 = ABC, 1 = SYM1, 2 = SYM2, 3 = EMO (SHELL/CODE)
    private var lastShiftTapMs = 0L

    private val keys = mutableListOf<KeyCap>()
    private val pointerKeys = SparseIntArray()
    private val handler = Handler(Looper.getMainLooper())
    private var repeatKeyOutput: String? = null
    private var repeatPointerId = -1
    private val repeatRunnable = object : Runnable {
        override fun run() {
            val out = repeatKeyOutput ?: return
            when (out) {
                "BKSP" -> listener.onBackspace()
                "SPECIAL:LEFT" -> listener.onSpecial("LEFT")
                "SPECIAL:RIGHT" -> listener.onSpecial("RIGHT")
                "SPECIAL:UP" -> listener.onSpecial("UP")
                "SPECIAL:DOWN" -> listener.onSpecial("DOWN")
                else -> return
            }
            val interval = if (out == "BKSP") 50L else 75L
            handler.postDelayed(this, interval)
        }
    }

    // Spacebar trackpad drag state (SHELL / CODE modes only)
    private var spaceScrubPointerId = -1
    private var spaceScrubLastX = 0f
    private var spaceScrubMoved = false
    private val scrubStepPx = ScarletPalette.dpF(context, 12f).coerceAtLeast(18f)
    private val touchSlopPx = ScarletPalette.dpF(context, 10f)
    private val nearestFallbackDistSq = ScarletPalette.dpF(context, 28f).let { it * it }

    // Precomputed drawing assets (zero allocation in onDraw)
    private val cornerPx = ScarletPalette.dpF(context, 3.5f)
    private val baseTextSizePx = ScarletPalette.dpF(context, 14f)
    private val punctTextSizePx = ScarletPalette.dpF(context, 16f)
    private val utilSymTextSizePx = ScarletPalette.dpF(context, 13.5f)
    private val arrowTextSizePx = ScarletPalette.dpF(context, 13.5f)
    private val emojiTextSizePx = ScarletPalette.dpF(context, 18f)
    private val smallTextSizePx = ScarletPalette.dpF(context, 10.2f)
    private val tinyTextSizePx = ScarletPalette.dpF(context, 9.2f)

    private val bgPaint = Paint().apply { color = ScarletPalette.BLACK }
    private val topRulePaint = Paint().apply {
        color = ScarletPalette.BORDER_DIM
        strokeWidth = ScarletPalette.dpMin1(context, 1f).toFloat()
    }
    private val keyFillPaint = Paint().apply { style = Paint.Style.FILL }
    private val keyBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = ScarletPalette.dpMin1(context, 1f).toFloat()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ScarletPalette.MONO_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val metricProbe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ScarletPalette.MONO_BOLD
    }

    fun resetTransientModifiers() {
        stopRepeat()
        dismissPopupImmediate()
        pointerKeys.clear()
        spaceScrubPointerId = -1
        spaceScrubMoved = false
        shifted = false
        capsLock = false
        ctrlArmed = false
        symPage = 0
        rebuildKeys()
        invalidate()
    }

    fun dismissPopupImmediate() {
        handler.removeCallbacks(popupHideRunnable)
        bubbleView?.hideImmediate()
        runCatching {
            if (keyPopup?.isShowing == true) keyPopup?.dismiss()
        }
        popupAnchorX = -1
        popupAnchorY = -1
    }

    private fun shouldShowPopup(k: KeyCap): Boolean {
        if (!popupEnabled) return false
        if (k.output == " " || k.output == "SHIFT" || k.output == "CAPS" ||
            k.output == "BKSP" || k.output == "ENTER" || k.output == "SYM" ||
            k.output.startsWith("SPECIAL:")
        ) return false
        return k.label.length <= 2
    }

    private fun ensurePopupMounted(): PopupBubbleView? {
        if (width <= 0 || height <= 0 || !isAttachedToWindow || windowToken == null) return null
        val totalH = height + popupTopExtra
        var bv = bubbleView
        var pw = keyPopup
        if (bv == null || pw == null) {
            bv = PopupBubbleView(context).apply { applyThemeColors() }
            pw = PopupWindow(bv, width, totalH, false).apply {
                isClippingEnabled = false
                isTouchable = false
                isFocusable = false
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            }
            bubbleView = bv
            keyPopup = pw
            popupAnchorW = width
            popupAnchorH = totalH
            popupAnchorX = -1
            popupAnchorY = -1
        } else if (popupAnchorW != width || popupAnchorH != totalH) {
            pw.width = width
            pw.height = totalH
            popupAnchorW = width
            popupAnchorH = totalH
            popupAnchorX = -1
            popupAnchorY = -1
        }

        if (!pw.isShowing || popupAnchorX < 0) {
            getLocationInWindow(popupLoc)
            val winX = popupLoc[0]
            val winY = popupLoc[1] - popupTopExtra
            runCatching {
                if (pw.isShowing) {
                    pw.update(winX, winY, width, totalH)
                } else {
                    pw.showAtLocation(this, Gravity.TOP or Gravity.START, winX, winY)
                }
                popupAnchorX = winX
                popupAnchorY = winY
            }
        }
        return bv
    }

    private fun showKeyPopup(k: KeyCap) {
        if (!shouldShowPopup(k)) return
        handler.removeCallbacks(popupHideRunnable)
        val bv = ensurePopupMounted() ?: return
        bv.showBubble(k.rect.centerX(), popupTopExtra + k.rect.top - popupGap, k.label)
    }

    private fun schedulePopupHide() {
        handler.removeCallbacks(popupHideRunnable)
        handler.postDelayed(popupHideRunnable, 55L)
    }

    private fun soundKindForOutput(out: String): Int = when (out) {
        " " -> ScarletSoundEngine.KEY_SPACE
        "ENTER" -> ScarletSoundEngine.KEY_ENTER
        "BKSP" -> ScarletSoundEngine.KEY_BACKSPACE
        else -> ScarletSoundEngine.KEY_NORMAL
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        dismissPopupImmediate()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        popupAnchorX = -1
        popupAnchorY = -1
        rebuildKeys()
    }

    private fun isUpper(): Boolean = shifted || capsLock

    private fun letterSpec(ch: Char): KeySpec {
        val out = if (isUpper()) ch.uppercaseChar().toString() else ch.toString()
        // In LOCK mode show true case on keycaps to eliminate shift mistakes!
        val lbl = if (mode == Mode.LOCK) out else ch.uppercaseChar().toString()
        return KeySpec(lbl, out, 1f)
    }

    private fun rowsForCurrentState(): List<RowSpec> {
        val shiftLabel = when {
            capsLock -> "CAP*"
            shifted -> "SHF*"
            else -> "SHFT"
        }

        val numRow = "1234567890".map { ch -> KeySpec(ch.toString(), ch.toString(), 1f) }

        val enterText = enterLabelOverride ?: when (mode) {
            Mode.LOCK -> "UNLK"
            Mode.CODE -> "EXEC"
            Mode.SHELL -> "RET"
        }

        // Clean 5-row Mode.LOCK: zero duplicate keys, taller thumb-friendly keys, real SPACE key!
        if (mode == Mode.LOCK) {
            val activeSym = if (isSystemPasswordMode) symPage else 0
            val r1 = when (activeSym) {
                1 -> listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")").map { KeySpec(it, it, 1f) }
                2 -> listOf("₹", "€", "£", "¥", "λ", "»", "«", "→", "←", "•").map { KeySpec(it, it, 1f) }
                else -> "qwertyuiop".map { letterSpec(it) }
            }
            val r2 = when (activeSym) {
                1 -> listOf("-", "_", "=", "+", "[", "]", "{", "}", "\\", "/").map { KeySpec(it, it, 1f) }
                2 -> listOf("°", "×", "÷", "±", "~", "`", "\\", "|", "^", "$").map { KeySpec(it, it, 1f) }
                else -> "asdfghjkl".map { letterSpec(it) }
            }
            val r3Center = when (activeSym) {
                1 -> listOf(":", ";", "'", "\"", ",", ".", "?").map { KeySpec(it, it, 1f) }
                2 -> listOf("#", "@", "%", "&", "*", "+", "_").map { KeySpec(it, it, 1f) }
                else -> "zxcvbnm".map { letterSpec(it) }
            }
            val r3 = listOf(KeySpec(shiftLabel, "SHIFT", 1.48f)) +
                r3Center +
                listOf(KeySpec("BKSP", "BKSP", 1.48f))

            val leftAction = if (isSystemPasswordMode) {
                val symLbl = when (activeSym) {
                    1 -> "SY2"
                    2 -> "ABC"
                    else -> "SYM"
                }
                KeySpec(symLbl, "SYM", 1.4f)
            } else {
                KeySpec("CLR", "SPECIAL:ESC", 1.4f)
            }

            val r4 = listOf(
                leftAction,
                KeySpec("SPACE", " ", 3.4f),
                KeySpec(enterText, "ENTER", 1.6f)
            )
            return listOf(
                RowSpec(0.98f, numRow, insetHomeRow = false),
                RowSpec(1.04f, r1, insetHomeRow = false),
                RowSpec(1.04f, r2, insetHomeRow = activeSym == 0),
                RowSpec(1.04f, r3, insetHomeRow = false),
                RowSpec(1.08f, r4, insetHomeRow = false)
            )
        }

        val utilRow = when (mode) {
            Mode.SHELL -> {
                val base = listOf(
                    KeySpec(if (showModeCycleKey) "KB" else "ESC", if (showModeCycleKey) "SPECIAL:KB_CYCLE" else "SPECIAL:ESC", 0.98f),
                    KeySpec("TAB", "SPECIAL:TAB", 0.98f),
                    KeySpec(if (ctrlArmed) "CTL*" else "CTRL", "SPECIAL:CTRL", 1.08f),
                    KeySpec("|", "|", 0.76f),
                    KeySpec("/", "/", 0.76f),
                    KeySpec(">", ">", 0.76f),
                    KeySpec("←", "SPECIAL:LEFT", 0.80f),
                    KeySpec("→", "SPECIAL:RIGHT", 0.80f),
                    KeySpec("↑", "SPECIAL:UP", 0.80f),
                    KeySpec("↓", "SPECIAL:DOWN", 0.80f)
                )
                if (showHideKey) base + KeySpec("⌄", "SPECIAL:HIDE", 0.82f) else base
            }
            Mode.CODE -> {
                val base = listOf(
                    KeySpec(if (showModeCycleKey) "KB" else "ESC", if (showModeCycleKey) "SPECIAL:KB_CYCLE" else "SPECIAL:ESC", 0.98f),
                    KeySpec("TAB", "SPECIAL:TAB", 0.98f),
                    KeySpec(if (ctrlArmed) "CTL*" else "CTRL", "SPECIAL:CTRL", 1.08f),
                    KeySpec("{", "{", 0.76f),
                    KeySpec("}", "}", 0.76f),
                    KeySpec("[", "[", 0.76f),
                    KeySpec("]", "]", 0.76f),
                    KeySpec("←", "SPECIAL:LEFT", 0.80f),
                    KeySpec("→", "SPECIAL:RIGHT", 0.80f),
                    KeySpec("=", "=", 0.76f)
                )
                if (showHideKey) base + KeySpec("⌄", "SPECIAL:HIDE", 0.82f) else base
            }
            Mode.LOCK -> emptyList()
        }

        val r1 = when {
            symPage == 0 -> "qwertyuiop".map { letterSpec(it) }
            symPage == 2 ->
                listOf("₹", "€", "£", "¥", "λ", "»", "«", "→", "←", "•").map { KeySpec(it, it, 1f) }
            symPage == 3 ->
                listOf("👍", "❤️", "😂", "🔥", "🙏", "👌", "✅", "⚡").map { KeySpec(it, it, 1.25f) }
            else -> listOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")").map { KeySpec(it, it, 1f) }
        }

        val r2 = when {
            symPage == 0 -> "asdfghjkl".map { letterSpec(it) }
            symPage == 3 ->
                listOf("🩸", "🎯", "📌", "🚀", "📞", "📍", "₹").map { KeySpec(it, it, 1f) }
            mode == Mode.CODE && symPage == 1 ->
                listOf("-", "_", "+", "\\", "/", "|", "~", "`").map { KeySpec(it, it, 1.25f) }
            mode == Mode.CODE && symPage == 2 ->
                listOf("°", "×", "÷", "±", "~", "`", "\\", "|").map { KeySpec(it, it, 1.25f) }
            mode == Mode.SHELL && symPage == 1 ->
                listOf("-", "_", "=", "+", "[", "]", "{", "}", "\\", "~").map { KeySpec(it, it, 1f) }
            else -> listOf("°", "×", "÷", "±", "~", "`", "\\", "^", "$", "=").map { KeySpec(it, it, 1f) }
        }

        val r3Center = when {
            symPage == 0 -> "zxcvbnm".map { letterSpec(it) }
            symPage == 3 ->
                listOf("⏰", "🔒", "📁", "💬", "✨").map { KeySpec(it, it, 1.4f) }
            mode == Mode.CODE && symPage == 1 ->
                listOf(":", ";", "'", "\"", "<", ">", "?").map { KeySpec(it, it, 1f) }
            mode == Mode.CODE && symPage == 2 ->
                listOf("^", "$", "≠", "≈", "≤", "≥", "_").map { KeySpec(it, it, 1f) }
            mode == Mode.SHELL && symPage == 1 ->
                listOf(":", ";", "'", "\"", "<", "`", "?").map { KeySpec(it, it, 1f) }
            else -> listOf("≠", "≈", "≤", "≥", "#", "@", "_").map { KeySpec(it, it, 1f) }
        }

        val r3 = listOf(KeySpec(shiftLabel, "SHIFT", 1.48f)) +
            r3Center +
            listOf(KeySpec("BKSP", "BKSP", 1.48f))

        val symLbl = when (symPage) {
            1 -> "SY2"
            2 -> "EMO"
            3 -> "ABC"
            else -> "SYM"
        }
        val r4 = listOf(
            KeySpec(symLbl, "SYM", 1.25f),
            KeySpec(",", ",", 0.88f),
            KeySpec("SPACE", " ", 3.72f),
            KeySpec(".", ".", 0.88f),
            KeySpec(enterText, "ENTER", 1.62f)
        )

        val insetHome = symPage == 0 // Only true `asdfghjkl` row gets staggered inset!
        return listOf(
            RowSpec(0.88f, utilRow, insetHomeRow = false),
            RowSpec(0.94f, numRow, insetHomeRow = false),
            RowSpec(1.02f, r1, insetHomeRow = false),
            RowSpec(1.02f, r2, insetHomeRow = insetHome),
            RowSpec(1.02f, r3, insetHomeRow = false),
            RowSpec(1.05f, r4, insetHomeRow = false)
        )
    }

    private fun rebuildKeys() {
        keys.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padX = ScarletPalette.dpF(context, 4f)
        val padTop = ScarletPalette.dpF(context, 6f)
        val padBottom = ScarletPalette.dpF(context, 6f)
        val gapX = ScarletPalette.dpF(context, 3.5f)
        val gapY = ScarletPalette.dpF(context, 4.5f)

        val rows = rowsForCurrentState()
        val totalWeightY = rows.sumOf { it.weightY.toDouble() }.toFloat()
        val availH = h - padTop - padBottom - gapY * (rows.size - 1)

        val halfGapX = gapX / 2f
        val halfGapY = gapY / 2f
        var y = padTop
        for (rowIdx in rows.indices) {
            val row = rows[rowIdx]
            val rowH = availH * (row.weightY / totalWeightY)
            val totalWeightX = row.items.sumOf { it.weight.toDouble() }.toFloat()
            val sideInset = if (row.insetHomeRow) (w * 0.045f) else 0f
            val availW = w - padX * 2f - sideInset * 2f - gapX * (row.items.size - 1)
            val hitTop = if (rowIdx == 0) 0f else (y - halfGapY)
            val hitBottom = if (rowIdx == rows.lastIndex) h else (y + rowH + halfGapY)

            var x = padX + sideInset
            for (colIdx in row.items.indices) {
                val spec = row.items[colIdx]
                val kw = availW * (spec.weight / totalWeightX)
                // Integer pixel snapping keeps 1px OLED borders razor sharp!
                val l = x.roundToInt().toFloat()
                val t = y.roundToInt().toFloat()
                val r = (x + kw).roundToInt().toFloat()
                val b = (y + rowH).roundToInt().toFloat()
                val rect = RectF(l, t, r, b)
                // Zero-dead-pixel hitRect extends across half-gaps AND edge margins (e.g. left of A / right of L)
                val hitLeft = if (colIdx == 0) 0f else (x - halfGapX)
                val hitRight = if (colIdx == row.items.lastIndex) w else (x + kw + halfGapX)
                val hitRect = RectF(hitLeft, hitTop, hitRight, hitBottom)

                val isAccent = spec.output == "ENTER"
                val isSpecial = spec.output.startsWith("SPECIAL:") ||
                    spec.output == "SHIFT" || spec.output == "CAPS" ||
                    spec.output == "BKSP" || spec.output == "SYM"
                val isLit = (spec.output == "SHIFT" && isUpper()) ||
                    (spec.output == "CAPS" && capsLock) ||
                    (spec.output == "SPECIAL:CTRL" && ctrlArmed) ||
                    (spec.output == "SYM" && symPage != 0)

                val ts = when {
                    spec.output == " " -> smallTextSizePx
                    spec.output == "," || spec.output == "." -> punctTextSizePx
                    spec.output == "|" || spec.output == "/" || spec.output == ">" -> utilSymTextSizePx
                    spec.output == "SPECIAL:LEFT" || spec.output == "SPECIAL:RIGHT" ||
                        spec.output == "SPECIAL:UP" || spec.output == "SPECIAL:DOWN" ||
                        spec.output == "SPECIAL:HIDE" -> arrowTextSizePx
                    symPage == 3 && !spec.output.startsWith("SPECIAL:") &&
                        spec.output != "SHIFT" && spec.output != "BKSP" &&
                        spec.output != "SYM" && spec.output != "ENTER" &&
                        !spec.output.all { it.isDigit() } -> emojiTextSizePx
                    spec.label.length >= 6 -> tinyTextSizePx
                    spec.label.length > 2 -> smallTextSizePx
                    else -> baseTextSizePx
                }
                metricProbe.textSize = ts
                val baseline = rect.centerY() - (metricProbe.descent() + metricProbe.ascent()) / 2f

                keys.add(KeyCap(spec.label, spec.output, rect, hitRect, ts, baseline, isAccent, isSpecial, isLit))
                x += kw + gapX
            }
            y += rowH + gapY
        }
    }

    private fun isKeyPressed(index: Int): Boolean {
        for (i in 0 until pointerKeys.size()) {
            if (pointerKeys.valueAt(i) == index) return true
        }
        return false
    }

    private fun findKeyAt(x: Float, y: Float): Int {
        for (i in keys.indices) {
            val hr = keys[i].hitRect
            if (x >= hr.left && x <= hr.right && y >= hr.top && y <= hr.bottom) {
                return i
            }
        }
        // Nearest-center fallback (squared distance, zero sqrt) eliminates rare edge dead pixels
        var bestIdx = -1
        var bestDistSq = nearestFallbackDistSq
        for (i in keys.indices) {
            val r = keys[i].rect
            val dx = x - r.centerX()
            val dy = y - r.centerY()
            val dSq = dx * dx + dy * dy
            if (dSq <= bestDistSq) {
                bestDistSq = dSq
                bestIdx = i
            }
        }
        return bestIdx
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        canvas.drawLine(0f, 0.5f, width.toFloat(), 0.5f, topRulePaint)

        for (i in keys.indices) {
            val k = keys[i]
            val pressed = isKeyPressed(i)

            keyFillPaint.color = when {
                k.isAccent && pressed -> ScarletPalette.SCARLET_BRIGHT
                k.isAccent -> ScarletPalette.KEY_ACCENT_BG
                pressed -> ScarletPalette.KEY_PRESSED
                k.isLit -> ScarletPalette.KEY_ACCENT_BG
                else -> ScarletPalette.KEY_BG
            }
            keyBorderPaint.color = when {
                k.isAccent -> if (pressed) ScarletPalette.TEXT_MAIN else ScarletPalette.CRIMSON
                pressed -> ScarletPalette.SCARLET_BRIGHT
                k.isLit -> ScarletPalette.SCARLET_BRIGHT
                else -> ScarletPalette.BORDER_KEY
            }
            canvas.drawRoundRect(k.rect, cornerPx, cornerPx, keyFillPaint)
            canvas.drawRoundRect(k.rect, cornerPx, cornerPx, keyBorderPaint)

            textPaint.color = when {
                k.isAccent || pressed || k.isLit -> ScarletPalette.TEXT_MAIN
                k.output == "," || k.output == "." -> ScarletPalette.TEXT_MAIN
                k.output == "|" || k.output == "/" || k.output == ">" -> ScarletPalette.TEXT_BODY
                k.output == "SPECIAL:LEFT" || k.output == "SPECIAL:RIGHT" ||
                    k.output == "SPECIAL:UP" || k.output == "SPECIAL:DOWN" ||
                    k.output == "SPECIAL:HIDE" -> ScarletPalette.TEXT_MAIN
                k.isSpecial && k.output != " " -> ScarletPalette.TEXT_BODY
                else -> ScarletPalette.SCARLET_BRIGHT
            }
            textPaint.textSize = k.textSize
            canvas.drawText(k.label, k.rect.centerX(), k.baselineY, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val actionIndex = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val pid = event.getPointerId(actionIndex)
                val x = event.getX(actionIndex)
                val y = event.getY(actionIndex)
                val idx = findKeyAt(x, y)
                if (idx >= 0) {
                    pointerKeys.put(pid, idx)
                    if (hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    val k = keys[idx]
                    val out = k.output
                    soundEngine?.playKey(soundKindForOutput(out))
                    if (shouldShowPopup(k)) showKeyPopup(k)
                    if (out == " " && mode != Mode.LOCK) {
                        spaceScrubPointerId = pid
                        spaceScrubLastX = x
                        spaceScrubMoved = false
                    } else if (isRepeatable(out)) {
                        startRepeat(pid, out)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                var dirty = false
                for (p in 0 until event.pointerCount) {
                    val pid = event.getPointerId(p)
                    val x = event.getX(p)
                    val y = event.getY(p)

                    // Spacebar trackpad drag (SHELL / CODE only)
                    if (pid == spaceScrubPointerId && mode != Mode.LOCK) {
                        val dx = x - spaceScrubLastX
                        if (abs(dx) >= scrubStepPx) {
                            spaceScrubMoved = true
                            val steps = (dx / scrubStepPx).toInt()
                            spaceScrubLastX += steps * scrubStepPx
                            val dir = if (steps > 0) "RIGHT" else "LEFT"
                            repeat(abs(steps)) { listener.onSpecial(dir) }
                        }
                        continue
                    }

                    val oldIdx = pointerKeys.get(pid, -1)
                    val newIdx = if (oldIdx in keys.indices) {
                        // Latch inside expanded hitRect so slight thumb roll never jumps or cancels!
                        val hr = keys[oldIdx].hitRect
                        if (x >= hr.left - touchSlopPx && x <= hr.right + touchSlopPx &&
                            y >= hr.top - touchSlopPx && y <= hr.bottom + touchSlopPx
                        ) oldIdx else findKeyAt(x, y)
                    } else {
                        findKeyAt(x, y)
                    }

                    // Never delete pid on a gap — keep oldIdx latched! Always sync popup to active key.
                    if (newIdx >= 0 && newIdx != oldIdx) {
                        if (pid == repeatPointerId) stopRepeat()
                        pointerKeys.put(pid, newIdx)
                        val newKey = keys[newIdx]
                        if (shouldShowPopup(newKey)) showKeyPopup(newKey) else schedulePopupHide()
                        dirty = true
                    }
                }
                if (dirty) invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pid = event.getPointerId(actionIndex)
                val idx = pointerKeys.get(pid, -1)
                pointerKeys.delete(pid)

                val wasSpaceScrub = pid == spaceScrubPointerId
                val scrubDidMove = spaceScrubMoved
                if (wasSpaceScrub) {
                    spaceScrubPointerId = -1
                    spaceScrubMoved = false
                }
                if (pid == repeatPointerId) stopRepeat()

                if (idx in keys.indices) {
                    val key = keys[idx]
                    if (!(wasSpaceScrub && scrubDidMove)) {
                        dispatchKey(key)
                    }
                }
                if (pointerKeys.size() == 0) schedulePopupHide()
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                stopRepeat()
                dismissPopupImmediate()
                pointerKeys.clear()
                spaceScrubPointerId = -1
                spaceScrubMoved = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isRepeatable(output: String): Boolean =
        output == "BKSP" || output == "SPECIAL:LEFT" || output == "SPECIAL:RIGHT" ||
            output == "SPECIAL:UP" || output == "SPECIAL:DOWN"

    private fun startRepeat(pid: Int, output: String) {
        stopRepeat()
        repeatPointerId = pid
        repeatKeyOutput = output
        val delay = if (output == "BKSP") 380L else 400L
        handler.postDelayed(repeatRunnable, delay)
    }

    private fun stopRepeat() {
        repeatKeyOutput = null
        repeatPointerId = -1
        handler.removeCallbacks(repeatRunnable)
    }

    private fun dispatchKey(k: KeyCap) {
        when {
            k.output == "SHIFT" -> {
                val now = System.currentTimeMillis()
                if (capsLock) {
                    capsLock = false
                    shifted = false
                } else if (shifted && now - lastShiftTapMs < 360L) {
                    capsLock = true
                    shifted = false
                } else {
                    shifted = !shifted
                }
                lastShiftTapMs = now
                rebuildKeys()
            }
            k.output == "CAPS" -> {
                capsLock = !capsLock
                shifted = false
                rebuildKeys()
            }
            k.output == "SYM" -> {
                symPage = if (mode == Mode.LOCK) (symPage + 1) % 3 else (symPage + 1) % 4
                rebuildKeys()
            }
            k.output == "BKSP" -> listener.onBackspace()
            k.output == "ENTER" -> listener.onEnter()
            k.output == "SPECIAL:CTRL" -> {
                ctrlArmed = !ctrlArmed
                rebuildKeys()
            }
            k.output == "SPECIAL:ESC" -> {
                if (ctrlArmed) {
                    ctrlArmed = false
                    rebuildKeys()
                }
                listener.onSpecial("ESC")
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
                    if (shifted && !capsLock && k.output.length == 1 && k.output[0].isLetter()) {
                        shifted = false
                        rebuildKeys()
                    }
                }
            }
        }
    }
}
