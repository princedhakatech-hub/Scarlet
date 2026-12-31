package dev.scarlet.shell

import android.content.Context
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Concept A — Strict Anti-Doomscroll Lock Screen.
 * Painful long random string challenge (verified by Blood's native scarlet_check_lock /
 * scarlet_lock_progress), clipboard paste disabled, autocorrect disabled, swipe disabled,
 * bottom-left PHONE icon, bottom-right CAM icon, fused Scarlet Hacker Keyboard.
 */
class LockScreenView(
    context: Context,
    private val onUnlock: () -> Unit,
    private val onQuickPhone: () -> Unit,
    private val onQuickCamera: () -> Unit,
    private val onStatusTripleTap: () -> Unit
) : LinearLayout(context) {

    private var targetString: String = ""
    private val typedBuffer = StringBuilder()

    private val statusLeft: TextView
    private val statusRight: TextView
    private val headerLabel: TextView
    private val targetView: TextView
    private val progressTrack: FrameLayout
    private val progressFill: View
    private val inputView: TextView
    private val hintView: TextView
    private val imeView: ScarletImeView

    private var cursorOn = true
    private var lastStatusTap = 0L
    private var statusTapCount = 0

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        // Top single-line status header
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
            setOnClickListener { handleStatusTap() }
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
            setTextColor(ScarletPalette.TEXT_MUTED)
            gravity = Gravity.END
        }
        topBar.addView(statusLeft, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(statusRight, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Hairline crimson rule
        addView(View(context).apply {
            setBackgroundColor(ScarletPalette.BORDER_DIM)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(1f)))

        // Center hero challenge area
        val centerArea = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(16f), dp(20f), dp(10f))
        }

        headerLabel = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 12f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(0, 0, 0, dp(10f))
        }
        centerArea.addView(headerLabel)

        targetView = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 20f
            letterSpacing = 0.08f
            setLineSpacing(dp(6f).toFloat(), 1f)
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
            setPadding(0, 0, 0, dp(16f))
        }
        centerArea.addView(targetView)

        // Thin crimson progress bar
        progressTrack = FrameLayout(context).apply {
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.TRACK_BG,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dp(1f),
                radiusPx = 2f
            )
        }
        progressFill = View(context).apply {
            setBackgroundColor(ScarletPalette.SCARLET_BRIGHT)
        }
        progressTrack.addView(progressFill, FrameLayout.LayoutParams(0, LayoutParams.MATCH_PARENT))
        centerArea.addView(progressTrack, LayoutParams(LayoutParams.MATCH_PARENT, dp(8f)))

        // Typed input box
        inputView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 16f
            setTextColor(ScarletPalette.TEXT_MAIN)
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dp(1.2f),
                radiusPx = 2f
            )
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }
        val inputLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16f)
        }
        centerArea.addView(inputView, inputLp)

        hintView = TextView(context).apply {
            text = "[clipboard disabled  •  autocorrect off]"
            typeface = ScarletPalette.MONO
            textSize = 11f
            setTextColor(ScarletPalette.EMBER)
            setPadding(0, dp(10f), 0, 0)
        }
        centerArea.addView(hintView)

        addView(centerArea, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Emergency fast-access row (STRICTLY ONLY left PHONE and right CAM on lock screen!)
        val iconRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(8f), dp(20f), dp(12f))
        }
        val phoneBtn = buildEmergencyIcon(ScarletIconView.Kind.PHONE, "PHONE", onQuickPhone)
        val camBtn = buildEmergencyIcon(ScarletIconView.Kind.CAMERA, "CAM", onQuickCamera)
        iconRow.addView(phoneBtn)
        iconRow.addView(View(context), LayoutParams(0, 1, 1f))
        iconRow.addView(camBtn)
        addView(iconRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Built-in Scarlet Hacker Keyboard in LOCK mode (zero paste, zero autocorrect)
        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                if (typedBuffer.length >= targetString.length) return
                typedBuffer.append(text)
                renderChallenge()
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
            mode = ScarletImeView.Mode.LOCK
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, dp(268f)))
    }

    private fun buildEmergencyIcon(
        kind: ScarletIconView.Kind,
        label: String,
        action: () -> Unit
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { action() }
            val box = FrameLayout(context).apply {
                background = ScarletPalette.chamferIconDrawable(context, ScarletPalette.CRIMSON, Color.BLACK, 7f)
            }
            box.addView(
                ScarletIconView(context, kind, ScarletPalette.SCARLET_BRIGHT),
                FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )
            addView(box, LayoutParams(dp(48f), dp(48f)))
            addView(TextView(context).apply {
                text = label
                typeface = ScarletPalette.MONO_BOLD
                textSize = 10f
                setTextColor(ScarletPalette.TEXT_MUTED)
                gravity = Gravity.CENTER
                setPadding(0, dp(4f), 0, 0)
            })
        }
    }

    fun setChallenge(challenge: String) {
        targetString = challenge
        typedBuffer.clear()
        renderChallenge()
    }

    fun updateStatus(timeText: String, batteryPct: Int) {
        statusRight.text = "[$timeText | BAT $batteryPct% | NO PASTE]"
    }

    fun toggleCursorBlink() {
        cursorOn = !cursorOn
        renderInputLine(ScarletNative.lockProgress(targetString, typedBuffer.toString()).hasError)
    }

    private fun formatGrouped(s: String): String {
        val sb = StringBuilder()
        for (i in s.indices) {
            if (i > 0 && i % 16 == 0) sb.append('\n')
            else if (i > 0 && i % 4 == 0) sb.append(" - ")
            sb.append(s[i])
        }
        return sb.toString()
    }

    private fun renderChallenge() {
        val typed = typedBuffer.toString()
        val progress = ScarletNative.lockProgress(targetString, typed)

        headerLabel.text = "// TYPE TO UNLOCK (${progress.matchedLen} / ${targetString.length})"
        targetView.text = formatGrouped(targetString)

        // Update progress bar
        progressTrack.post {
            val ratio = if (targetString.isEmpty()) 0f
            else (progress.matchedLen.toFloat() / targetString.length.toFloat()).coerceIn(0f, 1f)
            val lp = progressFill.layoutParams
            lp.width = (progressTrack.width * ratio).toInt()
            progressFill.layoutParams = lp
            progressFill.setBackgroundColor(
                if (progress.hasError) 0xFFFF6B00.toInt() else ScarletPalette.SCARLET_BRIGHT
            )
        }

        renderInputLine(progress.hasError)
    }

    private fun renderInputLine(hasError: Boolean) {
        val sb = SpannableStringBuilder("> ")
        sb.setSpan(
            ForegroundColorSpan(ScarletPalette.CRIMSON),
            0, 2,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        val shown = typedBuffer.toString()
        val start = sb.length
        sb.append(shown)
        if (shown.isNotEmpty()) {
            sb.setSpan(
                ForegroundColorSpan(if (hasError) 0xFFFF5533.toInt() else ScarletPalette.TEXT_MAIN),
                start, sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        val cursorStart = sb.length
        sb.append(if (cursorOn) "█" else " ")
        sb.setSpan(
            ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT),
            cursorStart, sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        inputView.text = sb

        inputView.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.BLACK,
            stroke = if (hasError) 0xFFFF4500.toInt() else ScarletPalette.BORDER_KEY,
            strokePx = dp(1.2f),
            radiusPx = 2f
        )

        hintView.text = if (hasError) {
            "[mismatch at char ${ScarletNative.lockProgress(targetString, shown).matchedLen + 1} — ESC clears]"
        } else {
            "[clipboard disabled  •  autocorrect off]"
        }
        hintView.setTextColor(if (hasError) 0xFFFF6B6B.toInt() else ScarletPalette.EMBER)
    }

    private fun checkUnlock(explicitSubmit: Boolean = false) {
        val typed = typedBuffer.toString()
        if (ScarletNative.checkLock(targetString, typed)) {
            typedBuffer.clear()
            onUnlock()
        } else if (explicitSubmit) {
            hintView.text = "[invalid string — keep typing exact chars]"
            hintView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
    }

    private fun handleStatusTap() {
        val now = System.currentTimeMillis()
        if (now - lastStatusTap < 600L) {
            statusTapCount++
        } else {
            statusTapCount = 1
        }
        lastStatusTap = now
        if (statusTapCount >= 3) {
            statusTapCount = 0
            onStatusTripleTap()
        }
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
}
