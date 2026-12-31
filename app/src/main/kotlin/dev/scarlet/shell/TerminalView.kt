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
 *
 * Plan 1 upgrades:
 * - Separated `scrollbackView` from active `promptView`!
 *   Cursor blink (530ms) & telemetry refresh (15s) NEVER rebuild scrollback or snap scroll position!
 * - Real mid-line `cursorIndex` editing with `←` / `→` arrows & spacebar trackpad scrubbing
 * - In-line `replaceLastOutputLine()` for live updater download progress bars
 * - Severity color coding (`[ok]`, `[err]`, `[warn]`, timestamps, commands)
 * - Dynamic `telemetryLeft` (`SCARLET / shell` vs `SCARLET / code` + `[FB]` fallback tag)
 * - Hairline divider above context-aware `hintLine`
 * - Inline TAB completion preview when multiple commands share a prefix
 * - Selectable scrollback text for copying hashes/IPs/output (unlocked only!)
 */
class TerminalView(
    context: Context,
    private val onSubmitCommand: (String) -> Unit,
    private val onStatusTripleTap: () -> Unit,
    private val onHistoryUp: () -> String?,
    private val onHistoryDown: () -> String?,
    private val onAppCompletions: (String) -> List<String> = { emptyList() },
    private val onResetInteraction: () -> Unit = {}
) : LinearLayout(context) {

    private data class LogLine(val time: String, val isCmd: Boolean, val text: String)

    private val lines = mutableListOf<LogLine>()
    private val currentInput = StringBuilder()
    private var cursorIndex = 0
    private var isCodeMode = false
    private var isFallbackMode = false
    private var customHint: String? = null
    private var zenMode = false

    private val telemetryLeft: TextView
    private val telemetryRight: TextView
    private val scrollView: ScrollView
    private val scrollbackView: TextView
    private val promptView: TextView
    private val hintLine: TextView
    val imeView: ScarletImeView

    private var cursorOn = true
    private var currentTime = "00:00"
    private var lastTap = 0L
    private var tapCount = 0

    private val tabBuiltins = listOf(
        "camera", "cam", "dialer", "phone", "open ", "info ", "apps", "ls apps",
        "torch", "torch on", "torch off", "flash on", "flash off",
        "sysinfo", "si", "lock", "locklen ", "relock ", "diag",
        "clear", "cls", "help", "wifi", "bt", "bluetooth", "data",
        "dnd", "display", "sound", "kb code", "kb shell", "ime setup",
        "settings", "settings home", "exit-launcher",
        "update", "update check", "update check --fresh"
    )

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        // Single-line minimal telemetry bar (Concept B)
        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
            contentDescription = "Scarlet terminal status bar. Triple-tap to switch default launcher."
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
        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Scrollable console history ONLY (selectable for copying hashes/IPs/output!)
        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            setBackgroundColor(ScarletPalette.BLACK)
        }
        scrollbackView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 13.5f
            setLineSpacing(dp(4f).toFloat(), 1f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
            setTextColor(ScarletPalette.TEXT_MAIN)
            setTextIsSelectable(true)
            breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
        }
        scrollView.addView(scrollbackView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Pinned active prompt line directly above hint rule — ALWAYS visible & zero scroll snap!
        promptView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 14f
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(16f), dp(6f), dp(16f), dp(8f))
            setBackgroundColor(ScarletPalette.BLACK)
            setTextColor(ScarletPalette.TEXT_MAIN)
            setTextIsSelectable(false)
        }
        addView(promptView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Subtle hairline separator above hint row
        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Context-aware hint line directly above keyboard
        hintLine = TextView(context).apply {
            text = "hist: ↑↓   tab: complete   cmds: help"
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(dp(16f), dp(5f), dp(16f), dp(5f))
        }
        addView(hintLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Integrated custom Scarlet Hacker Keyboard (SHELL / CODE mode)
        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                currentInput.insert(cursorIndex, text)
                cursorIndex += text.length
                renderPrompt()
            }

            override fun onBackspace() {
                if (cursorIndex > 0) {
                    currentInput.deleteCharAt(cursorIndex - 1)
                    cursorIndex--
                    renderPrompt()
                }
            }

            override fun onEnter() {
                val cmd = currentInput.toString()
                currentInput.clear()
                cursorIndex = 0
                onSubmitCommand(cmd)
                renderPrompt()
            }

            override fun onSpecial(code: String) {
                when (code) {
                    "LEFT" -> {
                        if (cursorIndex > 0) {
                            cursorIndex--
                            renderPrompt()
                        }
                    }
                    "RIGHT" -> {
                        if (cursorIndex < currentInput.length) {
                            cursorIndex++
                            renderPrompt()
                        }
                    }
                    "UP" -> onHistoryUp()?.let {
                        currentInput.clear()
                        currentInput.append(it)
                        cursorIndex = currentInput.length
                        renderPrompt()
                    }
                    "DOWN" -> {
                        val next = onHistoryDown()
                        currentInput.clear()
                        if (next != null) currentInput.append(next)
                        cursorIndex = currentInput.length
                        renderPrompt()
                    }
                    "ESC", "CTRL+c" -> {
                        currentInput.clear()
                        cursorIndex = 0
                        onResetInteraction()
                        renderPrompt()
                    }
                    "CTRL+l" -> {
                        onResetInteraction()
                        clearLog()
                    }
                    "TAB" -> handleTabComplete()
                }
            }
        }).apply {
            mode = ScarletImeView.Mode.SHELL
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, ScarletPalette.recommendedKeyboardHeightPx(context)))
    }

    private fun handleTabComplete() {
        val raw = currentInput.toString()
        val lower = raw.lowercase(java.util.Locale.ROOT)
        // App-name completion after `open ` or `info `
        val verbPrefix = when {
            lower.startsWith("open ") -> "open "
            lower.startsWith("info ") -> "info "
            else -> null
        }
        if (verbPrefix != null) {
            val argPrefix = raw.substring(verbPrefix.length)
            val appMatches = onAppCompletions(argPrefix)
            when {
                appMatches.size == 1 -> {
                    currentInput.clear()
                    currentInput.append(verbPrefix).append(appMatches[0])
                    cursorIndex = currentInput.length
                    renderPrompt()
                }
                appMatches.size > 1 -> {
                    appendOutput("apps: ${appMatches.take(8).joinToString("  |  ")}")
                }
            }
            return
        }

        val p = raw.trim().lowercase(java.util.Locale.ROOT)
        val matches = tabBuiltins.filter { it.startsWith(p) && it != p }
        when {
            matches.size == 1 -> {
                currentInput.clear()
                currentInput.append(matches[0])
                cursorIndex = currentInput.length
                renderPrompt()
            }
            matches.size > 1 -> {
                appendOutput("matches: ${matches.take(8).joinToString("  |  ")}")
            }
        }
    }

    fun setFallbackBadge(fallback: Boolean) {
        isFallbackMode = fallback
        refreshTelemetryLeft()
    }

    private fun refreshTelemetryLeft() {
        val base = if (isCodeMode) "SCARLET / code" else "SCARLET / shell"
        telemetryLeft.text = if (isFallbackMode) "$base [FB]" else base
        telemetryLeft.setTextColor(if (isFallbackMode) ScarletPalette.TEXT_WARN else ScarletPalette.TEXT_MUTED)
    }

    fun updateTelemetry(timeText: String, batteryPct: Int, net: String, ramFree: String) {
        currentTime = timeText
        telemetryRight.text = "$batteryPct%  $net  $timeText  RAM $ramFree"
        // Only updates the single-line prompt timestamp — zero scrollback rebuild, zero scroll snap!
        renderPrompt()
    }

    fun setKeyboardMode(codeMode: Boolean) {
        isCodeMode = codeMode
        imeView.mode = if (codeMode) ScarletImeView.Mode.CODE else ScarletImeView.Mode.SHELL
        refreshTelemetryLeft()
        refreshHintLine()
    }

    fun setContextHint(hint: String?) {
        customHint = hint
        refreshHintLine()
    }

    fun setZenMode(enabled: Boolean) {
        zenMode = enabled
        scrollView.visibility = if (enabled) View.INVISIBLE else View.VISIBLE
    }

    private fun refreshHintLine() {
        hintLine.text = customHint ?: if (isCodeMode) {
            "hist: ↑↓   kb: code   switch: kb shell"
        } else {
            "hist: ↑↓   tab: complete   cmds: help"
        }
    }

    fun appendCommand(cmd: String) {
        lines.add(LogLine(currentTime, isCmd = true, text = cmd))
        trimLines()
        renderScrollback(forceScrollBottom = true)
    }

    fun appendOutput(text: String) {
        if (text.isEmpty()) return
        val shouldScroll = isNearBottom()
        for (line in text.split('\n')) {
            lines.add(LogLine("", isCmd = false, text = line))
        }
        trimLines()
        renderScrollback(forceScrollBottom = shouldScroll)
    }

    /** Updates the last output line in place (for live download progress bars). */
    fun replaceLastOutputLine(text: String) {
        val shouldScroll = isNearBottom()
        if (lines.isNotEmpty() && !lines.last().isCmd) {
            lines[lines.lastIndex] = LogLine("", isCmd = false, text = text)
        } else {
            lines.add(LogLine("", isCmd = false, text = text))
        }
        trimLines()
        renderScrollback(forceScrollBottom = shouldScroll)
    }

    fun clearLog() {
        lines.clear()
        renderScrollback(forceScrollBottom = false)
        scrollView.post { scrollView.scrollTo(0, 0) }
    }

    fun toggleCursorBlink() {
        cursorOn = !cursorOn
        // Updates ONLY the 1-line active prompt — zero scroll snap, zero scrollback rebuild!
        renderPrompt()
    }

    private fun isNearBottom(): Boolean {
        val child = scrollView.getChildAt(0) ?: return true
        val diff = child.bottom - (scrollView.height + scrollView.scrollY)
        return diff <= dp(64f)
    }

    private fun trimLines() {
        if (lines.size > 160) {
            val drop = lines.size - 160
            repeat(drop) { lines.removeAt(0) }
        }
    }

    private fun renderScrollback(forceScrollBottom: Boolean) {
        val sb = SpannableStringBuilder()
        for (entry in lines) {
            if (entry.isCmd) {
                val tsStart = sb.length
                sb.append("${entry.time}  ")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), tsStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val pStart = sb.length
                sb.append("scarlet > ")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val cStart = sb.length
                sb.append("${entry.text}\n")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), cStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                val oStart = sb.length
                sb.append("       -> ${entry.text}\n")
                val color = when {
                    entry.text.startsWith("[err]") -> ScarletPalette.TEXT_ERR
                    entry.text.startsWith("[warn]") -> ScarletPalette.TEXT_WARN
                    entry.text.startsWith("[ok]") -> ScarletPalette.TEXT_MAIN
                    else -> ScarletPalette.TEXT_OK
                }
                sb.setSpan(ForegroundColorSpan(color), oStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        scrollbackView.text = sb
        if (forceScrollBottom) {
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun renderPrompt() {
        val sb = SpannableStringBuilder()
        val tsStart = sb.length
        sb.append("$currentTime  ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), tsStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val pStart = sb.length
        sb.append("scarlet > ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val safeIdx = cursorIndex.coerceIn(0, currentInput.length)
        val before = currentInput.substring(0, safeIdx)
        val atCursor = if (safeIdx < currentInput.length) currentInput[safeIdx].toString() else " "
        val after = if (safeIdx < currentInput.length) currentInput.substring(safeIdx + 1) else ""

        if (before.isNotEmpty()) {
            val s = sb.length
            sb.append(before)
            sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        val curStart = sb.length
        sb.append(if (cursorOn) "█" else atCursor)
        sb.setSpan(
            ForegroundColorSpan(if (cursorOn) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_MAIN),
            curStart, sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        if (after.isNotEmpty()) {
            val s = sb.length
            sb.append(after)
            sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        promptView.text = sb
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
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
