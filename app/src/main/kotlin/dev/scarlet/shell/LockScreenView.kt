package dev.scarlet.shell

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.CycleInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Concept A — Strict Anti-Doomscroll Lock Screen.
 * Painful long random string challenge (verified by Blood's native scarlet_check_lock /
 * scarlet_lock_progress), zero paste/autocorrect/swipe, zero icons (pure command shell),
 * fused Scarlet Hacker Keyboard (`Mode.LOCK`).
 */
class LockScreenView(
    context: Context,
    private val onUnlock: () -> Unit
) : LinearLayout(context) {

    private var targetString: String = ""
    private var purposeLabel: String? = null
    private val typedBuffer = StringBuilder()

    // Cached JNI progress state so cursor blink NEVER hits JNI every 530ms!
    private var lastMatchedLen = 0
    private var lastHasError = false
    private var failedSubmitCount = 0

    private val statusLeft: TextView
    private val statusRight: TextView
    private val centerScroll: ScrollView
    private val prismBgView: ImageView
    private val headerLabel: TextView
    private val targetView: TextView
    private val progressTrack: FrameLayout
    private val progressFill: View
    private val inputView: TextView
    private val hintView: TextView
    private val imeView: ScarletImeView

    private var cursorOn = true
    private var progressAnimator: ValueAnimator? = null
    private var displayedProgressPx = 0

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        // Top single-line status header (NO unguarded launcher exit bypass!)
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
            contentDescription = "Scarlet gate status bar."
        }
        statusLeft = TextView(context).apply {
            text = "SCARLET :: LOCKED"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
        statusRight = TextView(context).apply {
            text = "[--:-- | BAT --% | NO PASTE]"
            typeface = ScarletPalette.MONO
            textSize = 11f
            setTextColor(ScarletPalette.TEXT_DIM)
            gravity = Gravity.END
        }
        topBar.addView(statusLeft, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(statusRight, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Hairline crimson rule
        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Subtle Scarlet Prism watermark faintly above challenge box (pure OLED black behind keyboard!)
        val centerHost = FrameLayout(context).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }
        prismBgView = ImageView(context).apply {
            setImageResource(R.drawable.scarlet_prism_art)
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = 0.42f
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        centerHost.addView(
            prismBgView,
            FrameLayout.LayoutParams(dp(170f), dp(240f), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(20f)
            }
        )

        // Scrollable center challenge area so `locklen 64` never clips on short screens!
        centerScroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        val centerArea = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(14f), dp(20f), dp(10f))
        }

        headerLabel = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(0, 0, 0, dp(10f))
        }
        centerArea.addView(headerLabel)

        targetView = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 18f
            letterSpacing = 0.06f
            setLineSpacing(dp(7f).toFloat(), 1f)
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
            setPadding(0, 0, 0, dp(16f))
            setTextIsSelectable(false)
            isLongClickable = false
            isClickable = false
        }
        centerArea.addView(targetView)

        // Thin crimson progress bar
        progressTrack = object : FrameLayout(context) {
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                applyProgressWidthImmediate(w)
            }
        }.apply {
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.TRACK_BG,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
        }
        progressFill = View(context).apply {
            setBackgroundColor(ScarletPalette.SCARLET_BRIGHT)
        }
        progressTrack.addView(progressFill, FrameLayout.LayoutParams(0, LayoutParams.MATCH_PARENT))
        centerArea.addView(progressTrack, LayoutParams(LayoutParams.MATCH_PARENT, dp(8f)))

        // Typed input box (non-selectable, zero paste/copy menu)
        inputView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 15.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dpMin1(1.2f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            setTextIsSelectable(false)
            isLongClickable = false
            isFocusable = false
        }
        val inputLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14f)
        }
        centerArea.addView(inputView, inputLp)

        hintView = TextView(context).apply {
            text = "[clipboard disabled  •  autocorrect off]"
            typeface = ScarletPalette.MONO
            textSize = 11f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(10f), 0, 0)
        }
        centerArea.addView(hintView)

        centerScroll.addView(centerArea, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        centerHost.addView(centerScroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        addView(centerHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Built-in Scarlet Hacker Keyboard in LOCK mode (5-row zero-duplicate layout with real SPACE)
        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                if (text == " " && !targetString.contains(' ')) {
                    hintView.text = "[no spaces in string]"
                    hintView.setTextColor(ScarletPalette.TEXT_DIM)
                    return
                }
                if (typedBuffer.length >= targetString.length) {
                    triggerErrorShake()
                    return
                }
                val prevError = lastHasError
                typedBuffer.append(text)
                renderChallenge()
                if (!prevError && lastHasError) {
                    triggerErrorShake()
                }
                checkUnlock()
            }

            override fun onBackspace() {
                if (typedBuffer.isNotEmpty()) {
                    typedBuffer.deleteCharAt(typedBuffer.length - 1)
                    renderChallenge()
                }
            }

            override fun onEnter() {
                checkUnlock(explicitSubmit = true)
            }

            override fun onSpecial(code: String) {
                if (code == "ESC") {
                    typedBuffer.clear()
                    renderChallenge()
                }
            }
        }).apply {
            isSystemPasswordMode = false
            mode = ScarletImeView.Mode.LOCK
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, ScarletPalette.recommendedKeyboardHeightPx(context)))
    }

    fun setChallenge(
        challenge: String,
        title: String = "SCARLET :: LOCKED",
        purpose: String? = null
    ) {
        targetString = challenge
        purposeLabel = purpose?.takeIf { it.isNotBlank() }
        statusLeft.text = title
        typedBuffer.clear()
        failedSubmitCount = 0
        // Auto-scale target font size cleanly for locklen 12..64
        targetView.textSize = when {
            challenge.length <= 24 -> 21f
            challenge.length <= 36 -> 18f
            challenge.length <= 48 -> 16f
            else -> 14.5f
        }
        renderChallenge()
    }

    fun handleHardwareText(text: String) {
        if (text == " " && !targetString.contains(' ')) return
        if (typedBuffer.length >= targetString.length) {
            triggerErrorShake()
            return
        }
        val prevError = lastHasError
        typedBuffer.append(text)
        renderChallenge()
        if (!prevError && lastHasError) triggerErrorShake()
        checkUnlock()
    }

    fun handleHardwareBackspace() {
        if (typedBuffer.isNotEmpty()) {
            typedBuffer.deleteCharAt(typedBuffer.length - 1)
            renderChallenge()
        }
    }

    fun handleHardwareEnter() = checkUnlock(explicitSubmit = true)

    fun handleHardwareEscape() {
        typedBuffer.clear()
        renderChallenge()
    }

    fun setPrismBgEnabled(enabled: Boolean) {
        prismBgView.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    fun updateStatus(
        timeText: String,
        batteryPct: Int,
        charging: Boolean = false,
        net: String = "",
        audioBadge: String = ""
    ) {
        val batStr = if (charging) "⚡$batteryPct%" else "$batteryPct%"
        val parts = mutableListOf(timeText, batStr)
        if (net.isNotEmpty()) parts.add(net)
        if (audioBadge.isNotEmpty()) parts.add(audioBadge)
        parts.add("NO PASTE")
        statusRight.text = "[${parts.joinToString(" | ")}]"
    }

    fun applyTheme() {
        setBackgroundColor(ScarletPalette.BLACK)
        centerScroll.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        statusLeft.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        statusRight.setTextColor(ScarletPalette.TEXT_DIM)
        imeView.refreshTheme()
        renderChallenge()
    }

    fun setHapticsEnabled(enabled: Boolean) {
        imeView.hapticsEnabled = enabled
    }

    fun setSoundAndPopup(engine: ScarletSoundEngine?, popupEnabled: Boolean) {
        imeView.soundEngine = engine
        imeView.popupEnabled = popupEnabled
    }

    fun dismissPopup() {
        imeView.dismissPopupImmediate()
    }

    fun toggleCursorBlink() {
        cursorOn = !cursorOn
        // Uses cached error state — zero JNI calls on cursor blink!
        renderInputLine(lastHasError, lastMatchedLen)
    }

    /**
     * Renders balanced 4-char groups (4 groups per line = 16 chars/line) with wide spacing
     * (NO hyphens, matching the real target string) and per-char color coding:
     *   - matched prefix: dim ember
     *   - first mismatch char: amber-orange
     *   - remaining: vivid crimson
     */
    private fun renderTargetStyled(matchedLen: Int, hasError: Boolean) {
        val sb = SpannableStringBuilder()
        for (i in targetString.indices) {
            if (i > 0 && i % 16 == 0) sb.append('\n')
            else if (i > 0 && i % 4 == 0) sb.append("  ")

            val start = sb.length
            sb.append(targetString[i])
            val color = when {
                hasError && i == matchedLen -> ScarletPalette.TEXT_WARN
                i < matchedLen -> ScarletPalette.EMBER
                else -> ScarletPalette.SCARLET_BRIGHT
            }
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        targetView.text = sb
    }

    private fun renderChallenge() {
        val typed = typedBuffer.toString()
        val progress = ScarletNative.lockProgress(targetString, typed)
        lastMatchedLen = progress.matchedLen
        lastHasError = progress.hasError

        val remaining = (targetString.length - progress.matchedLen).coerceAtLeast(0)
        val prefix = purposeLabel ?: "TYPE TO UNLOCK"
        headerLabel.text = if (progress.hasError) {
            "// ERROR @ CHAR ${progress.matchedLen + 1}  (${progress.matchedLen} / ${targetString.length})"
        } else {
            "// $prefix (${progress.matchedLen} / ${targetString.length})  •  REM $remaining"
        }
        headerLabel.setTextColor(if (progress.hasError) ScarletPalette.TEXT_WARN else ScarletPalette.TEXT_MUTED)

        renderTargetStyled(progress.matchedLen, progress.hasError)
        animateProgressTo(progress.matchedLen, progress.hasError)
        renderInputLine(progress.hasError, progress.matchedLen)
    }

    private fun applyProgressWidthImmediate(trackWidth: Int) {
        if (trackWidth <= 0 || targetString.isEmpty()) return
        val ratio = (lastMatchedLen.toFloat() / targetString.length.toFloat()).coerceIn(0f, 1f)
        val targetW = (trackWidth * ratio).toInt()
        displayedProgressPx = targetW
        val lp = progressFill.layoutParams
        lp.width = targetW
        progressFill.layoutParams = lp
    }

    private fun animateProgressTo(matchedLen: Int, hasError: Boolean) {
        progressFill.setBackgroundColor(
            if (hasError) ScarletPalette.TEXT_WARN else ScarletPalette.SCARLET_BRIGHT
        )
        val trackW = progressTrack.width
        if (trackW <= 0 || targetString.isEmpty()) return

        val ratio = (matchedLen.toFloat() / targetString.length.toFloat()).coerceIn(0f, 1f)
        val targetW = (trackW * ratio).toInt()
        progressAnimator?.cancel()

        if (!ScarletPalette.animationsEnabled(context)) {
            displayedProgressPx = targetW
            val lp = progressFill.layoutParams
            lp.width = targetW
            progressFill.layoutParams = lp
            return
        }

        progressAnimator = ValueAnimator.ofInt(displayedProgressPx, targetW).apply {
            duration = 80L
            addUpdateListener { anim ->
                val v = anim.animatedValue as Int
                displayedProgressPx = v
                val lp = progressFill.layoutParams
                lp.width = v
                progressFill.layoutParams = lp
            }
            start()
        }
    }

    private fun renderInputLine(hasError: Boolean, matchedLen: Int) {
        val sb = SpannableStringBuilder("> ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.CRIMSON), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val start = sb.length
        sb.append(typedBuffer)
        if (typedBuffer.isNotEmpty()) {
            sb.setSpan(
                ForegroundColorSpan(if (hasError) ScarletPalette.TEXT_WARN else ScarletPalette.TEXT_MAIN),
                start, sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        val cursorStart = sb.length
        sb.append(if (cursorOn) "█" else " ")
        sb.setSpan(
            ForegroundColorSpan(if (hasError) ScarletPalette.TEXT_WARN else ScarletPalette.SCARLET_BRIGHT),
            cursorStart, sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        inputView.text = sb

        inputView.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.BLACK,
            stroke = if (hasError) ScarletPalette.TEXT_WARN else ScarletPalette.BORDER_KEY,
            strokePx = dpMin1(1.2f),
            radiusPx = ScarletPalette.dpF(context, 2f)
        )

        hintView.text = when {
            hasError -> "[mismatch at char ${matchedLen + 1} — BKSP or CLR]"
            failedSubmitCount >= 3 -> "[keep typing exact chars — case-sensitive]"
            else -> "[clipboard disabled  •  autocorrect off]"
        }
        hintView.setTextColor(if (hasError) ScarletPalette.TEXT_WARN else ScarletPalette.TEXT_DIM)
    }

    private fun triggerErrorShake() {
        val haptic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        performHapticFeedback(haptic)
        if (!ScarletPalette.animationsEnabled(context)) return
        inputView.animate()
            .translationX(ScarletPalette.dpF(context, 5f))
            .setDuration(140L)
            .setInterpolator(CycleInterpolator(2f))
            .withEndAction { inputView.translationX = 0f }
            .start()
    }

    private fun checkUnlock(explicitSubmit: Boolean = false) {
        val typed = typedBuffer.toString()
        if (ScarletNative.checkLock(targetString, typed)) {
            typedBuffer.clear()
            failedSubmitCount = 0
            // Subtle crisp glow pulse before transition
            inputView.background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_ACCENT_BG,
                stroke = ScarletPalette.SCARLET_BRIGHT,
                strokePx = dpMin1(1.6f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            if (ScarletPalette.animationsEnabled(context)) {
                postDelayed({ onUnlock() }, 90L)
            } else {
                onUnlock()
            }
        } else if (explicitSubmit) {
            failedSubmitCount++
            triggerErrorShake()
            hintView.text = if (failedSubmitCount >= 3) {
                "[invalid — keep typing exact chars (case-sensitive)]"
            } else {
                "[invalid string — keep typing exact chars]"
            }
            hintView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
    }

    override fun onDetachedFromWindow() {
        progressAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
