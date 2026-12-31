package dev.scarlet.shell

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Concept B — Pure Cyber-Terminal Deck (Unlocked Home Screen).
 * Zero app icons, zero pill chips, pure typed commands (`camera`, `dialer`, `open <app>`, etc.)
 * with live top telemetry bar, timestamped output scrollback, glowing block cursor,
 * and integrated Scarlet Hacker Keyboard (`shell` / `code` rows).
 */
class TerminalView(
    context: Context,
    private val onSubmitCommand: (String) -> Unit,
    private val onStatusTripleTap: () -> Unit,
    private val onHistoryUp: () -> String?,
    private val onHistoryDown: () -> String?
) : LinearLayout(context) {

    private data class LogLine(val time: String, val isCmd: Boolean, val text: String)

    private val lines = mutableListOf<LogLine>()
    private val currentInput = StringBuilder()

    private val telemetryLeft: TextView
    private val telemetryRight: TextView
    private val scrollView: ScrollView
    private val consoleText: TextView
    private val hintLine: TextView
    val imeView: ScarletImeView

    private var cursorOn = true
    private var currentTime = "00:00"
    private var lastTap = 0L
    private var tapCount = 0

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        // Single-line minimal telemetry bar (Concept B)
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
            setOnClickListener { handleStatusTap() }
        }
        telemetryLeft = TextView(context).apply {
            text = "SCARLET / shell"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
        }
        telemetryRight = TextView(context).apply {
            text = "--%  OFF  --:--  RAM ?G"
            typeface = ScarletPalette.MONO
            textSize = 11f
            setTextColor(ScarletPalette.TEXT_MUTED)
            gravity = Gravity.END
        }
        topBar.addView(telemetryLeft, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        topBar.addView(telemetryRight, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Hairline crimson rule
        addView(View(context).apply {
            setBackgroundColor(ScarletPalette.BORDER_DIM)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(1f)))

        // Main scrollable console output + active prompt
        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(ScarletPalette.BLACK)
        }
        consoleText = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 14f
            setLineSpacing(dp(4f).toFloat(), 1f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(16f))
            setTextColor(ScarletPalette.TEXT_MAIN)
        }
        scrollView.addView(consoleText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Subtle dim hint line directly above the keyboard
        hintLine = TextView(context).apply {
            text = "hist: ↑↓   cmds: help   mode: strict"
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            setTextColor(ScarletPalette.EMBER)
            setPadding(dp(16f), dp(4f), dp(16f), dp(6f))
        }
        addView(hintLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Integrated custom Scarlet Hacker Keyboard (SHELL / CODE mode)
        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                currentInput.append(text)
                render()
            }

            override fun onBackspace() {
                if (currentInput.isNotEmpty()) {
                    currentInput.deleteCharAt(currentInput.length - 1)
                    render()
                }
            }

            override fun onEnter() {
                val cmd = currentInput.toString()
                currentInput.clear()
                onSubmitCommand(cmd)
                render()
            }

            override fun onSpecial(code: String) {
                when (code) {
                    "UP" -> onHistoryUp()?.let {
                        currentInput.clear()
                        currentInput.append(it)
                        render()
                    }
                    "DOWN" -> {
                        val next = onHistoryDown()
                        currentInput.clear()
                        if (next != null) currentInput.append(next)
                        render()
                    }
                    "ESC", "CTRL+c" -> {
                        currentInput.clear()
                        render()
                    }
                    "CTRL+l" -> {
                        clearLog()
                    }
                    "TAB" -> {
                        // Simple prefix autocomplete for core commands
                        val p = currentInput.toString().trim()
                        val builtins = listOf(
                            "camera", "dialer", "open ", "torch on", "torch off",
                            "apps", "sysinfo", "lock", "clear", "help", "wifi", "bt",
                            "kb code", "kb shell", "ime setup", "settings", "settings home", "update", "update check", "locklen "
                        )
                        val match = builtins.firstOrNull { it.startsWith(p) && it != p }
                        if (match != null) {
                            currentInput.clear()
                            currentInput.append(match)
                            render()
                        }
                    }
                }
            }
        }).apply {
            mode = ScarletImeView.Mode.SHELL
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, dp(268f)))
    }

    fun updateTelemetry(timeText: String, batteryPct: Int, net: String, ramFree: String) {
        currentTime = timeText
        telemetryRight.text = "$batteryPct%  $net  $timeText  RAM $ramFree"
        render()
    }

    fun setKeyboardMode(codeMode: Boolean) {
        imeView.mode = if (codeMode) ScarletImeView.Mode.CODE else ScarletImeView.Mode.SHELL
        hintLine.text = if (codeMode) {
            "hist: ↑↓   kb: code   switch: kb shell"
        } else {
            "hist: ↑↓   cmds: help   mode: strict"
        }
    }

    fun appendCommand(cmd: String) {
        lines.add(LogLine(currentTime, isCmd = true, text = cmd))
        trimLines()
        render()
    }

    fun appendOutput(text: String) {
        if (text.isEmpty()) return
        for (line in text.split('\n')) {
            lines.add(LogLine("", isCmd = false, text = line))
        }
        trimLines()
        render()
    }

    fun clearLog() {
        lines.clear()
        render()
    }

    fun toggleCursorBlink() {
        cursorOn = !cursorOn
        render()
    }

    private fun trimLines() {
        if (lines.size > 120) {
            val drop = lines.size - 120
            repeat(drop) { lines.removeAt(0) }
        }
    }

    private fun render() {
        val sb = SpannableStringBuilder()
        for (entry in lines) {
            if (entry.isCmd) {
                val tsStart = sb.length
                sb.append("${entry.time}  ")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.EMBER), tsStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val pStart = sb.length
                sb.append("scarlet > ")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val cStart = sb.length
                sb.append("${entry.text}\n")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), cStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                val oStart = sb.length
                sb.append("       -> ${entry.text}\n")
                val color = if (entry.text.startsWith("[err]")) ScarletPalette.SCARLET_BRIGHT
                else ScarletPalette.TEXT_OK
                sb.setSpan(ForegroundColorSpan(color), oStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        // Active prompt line
        val tsStart = sb.length
        sb.append("$currentTime  ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.EMBER), tsStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val pStart = sb.length
        sb.append("scarlet > ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val inStart = sb.length
        sb.append(currentInput.toString())
        sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), inStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val curStart = sb.length
        sb.append(if (cursorOn) "█" else " ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), curStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        consoleText.text = sb
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun handleStatusTap() {
        val now = System.currentTimeMillis()
        if (now - lastTap < 600L) tapCount++ else tapCount = 1
        lastTap = now
        if (tapCount >= 3) {
            tapCount = 0
            onStatusTripleTap()
        }
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
}
