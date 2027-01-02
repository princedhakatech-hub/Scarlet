package dev.scarlet.shell

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Concept B (and optional Concept C `hud` skin!) — Pure Cyber-Terminal Deck.
 * Zero app icons, zero pill chips.
 *
 * v0.0.3 Big UI Upgrades integrated cleanly:
 * - #2 Multi-session `[1][2]` micro-tab strip (VISIBLE ONLY when >= 2 sessions open!)
 * - #3 Live theme switching (`blood`/`crimson`/`ember`/`sunlight`/`hud`) + font scale
 * - #4 Left-edge swipe trigger for Termux-style drawer
 * - #5 Opt-in live inline preview bar (`= 240*1.18 -> 283.2` / fuzzy app / command match)
 * - #7 Pinned single-line micro-HUD (custom note or live countdown timer)
 * - #8 Hardware `CTRL+T` new session / `CTRL+W` close session hooks
 */
class TerminalView(
    context: Context,
    private val onSubmitCommand: (String) -> Unit,
    private val onHistoryUp: () -> String?,
    private val onHistoryDown: () -> String?,
    private val onAppCompletions: (String) -> List<String> = { emptyList() },
    private val onExtraCompletions: () -> List<String> = { emptyList() },
    private val onResetInteraction: () -> Unit = {},
    private val onOpenDrawer: () -> Unit = {},
    private val onSessionShortcut: (String) -> Unit = {}, // "new", "next", "prev", "close"
    private val onScrollbackCleared: () -> Unit = {},
    private val onPinchFontStep: (Int) -> Unit = {}
) : LinearLayout(context) {

    enum class SpanRole {
        HEADER, PICKER, CMD, ARGS, ALIAS, SUMMARY, EXAMPLE, BADGE_GATED, BADGE_WARN, BADGE_OK
    }

    data class RichSpan(val text: String, val role: SpanRole, val bold: Boolean = false)
    data class RichLine(val text: String, val spans: List<RichSpan>)

    data class LogLine(
        val time: String,
        val isCmd: Boolean,
        val text: String,
        val spans: List<RichSpan>? = null,
        val persist: Boolean = true
    )

    data class SessionState(
        val lines: MutableList<LogLine> = mutableListOf(),
        var input: String = "",
        var cursorIndex: Int = 0
    )

    private val lines = mutableListOf<LogLine>()
    private val currentInput = StringBuilder()
    private var cursorIndex = 0
    private var isCodeMode = false
    private var isFallbackMode = false
    private var customHint: String? = null
    private var zenMode = false
    private var previewEnabled = true
    private var promptSymbol: String = ">"

    private val topBar: LinearLayout
    private val topDivider: View
    private val tabStrip: TextView
    private val hudBanner: TextView
    private val telemetryLeft: TextView
    private val telemetryRight: TextView
    private val scrollView: ScrollView
    private val consoleContainer: LinearLayout
    private val scrollbackView: TextView
    private val promptView: TextView
    private val previewLine: TextView
    private val hintDivider: View
    private val hintRow: LinearLayout
    private val hintLine: TextView
    val imeView: ScarletImeView

    private var cursorOn = true
    private var currentTime = "00:00"
    private var edgeStartX = -1f
    private var edgeTriggered = false
    private var swipeStartX = -1f
    private var swipeStartY = -1f
    private var swipeMultiTouch = false
    private var pinchAccum = 1f
    private var isPinching = false

    private val scaleDetector = android.view.ScaleGestureDetector(
        context,
        object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
                isPinching = true
                pinchAccum = 1f
                return true
            }

            override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                pinchAccum *= detector.scaleFactor
                if (pinchAccum >= 1.18f) {
                    pinchAccum = 1f
                    onPinchFontStep(1)
                } else if (pinchAccum <= 0.84f) {
                    pinchAccum = 1f
                    onPinchFontStep(-1)
                }
                return true
            }

            override fun onScaleEnd(detector: android.view.ScaleGestureDetector) {
                isPinching = false
                pinchAccum = 1f
            }
        }
    )

    private val tapDetector = android.view.GestureDetector(
        context,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                toggleKeyboard()
                return true
            }
        }
    )

    private val tabBuiltins = listOf(
        "camera", "cam", "dialer", "phone", "open ", "info ", "apps", "ls apps",
        "torch", "torch on", "torch off", "flash on", "flash off",
        "config", "tab new", "tab next", "tab prev", "tab close", "tab clear", "tab clear ", "tab list",
        "theme blood", "theme crimson", "theme ember", "theme sunlight", "theme hud",
        "note", "notes", "code ", "hud ", "hud clear", "timer ",
        "drawer", "setup", "stats", "diag",
        "sysinfo", "si", "lock", "locklen ", "relock ",
        "clear", "cls", "help", "commands", "cmds", "man ", "cmd", "cmd ls", "cmd cats", "cmd cat ", "cmd add ", "cmd rm ", "cmd run ",
        "cmd seed comm", "cmd seed fin", "cmd seed nav", "cmd seed dev", "cmd seed edu", "cmd seed work", "cmd seed util", "cmd seed all", "cmd --help",
        "tx ", "tx status", "tx setup",
        "vol ", "vol up", "vol down", "mute", "unmute", "play", "pause", "next", "prev",
        "alarm ", "remind ",
        "usage", "usage list", "usage setup",
        "clip", "clip list", "clip use ", "clip qr ", "clip note ", "clip clear",
        "files", "files ls", "files open ", "files pick", "files dl", "files docs",
        "history", "hist", "history list", "history rm ", "history clear",
        "allow-temp ", "allow-temp list", "allow-temp cancel ",
        "net", "ip", "dns ", "ping ",
        "pass", "pass ", "hash ", "b64 ", "epoch", "tz ",
        "df", "storage", "storage clean",
        "wifi", "bt", "bluetooth", "data",
        "dnd", "display", "sound", "kb code", "kb shell", "kb sound ", "kb popup ", "kb status", "ime setup",
        "settings", "settings home", "exit-launcher",
        "update", "update -y", "update now", "update check", "update check --fresh",
        "alias ", "aliases", "unalias ", "macro ", "macros", "unmacro ",
        "g ", "yt ", "map ", "url ", "qr ", "export", "import",
        "script new ", "script list", "script edit ", "script run ", "script rm ",
        "call ", "contact ", "contact list", "contact set ", "contact rm ", "sms ", "wa ", "notif", "notif setup", "notif clear",
        "msgs", "reply ", "pay", "pay list", "pay status", "pay set ", "gpay", "phonepe", "bharatpe", "paytm", "bhim",
        "scan", "scan gpay", "scan phonepe", "scan paytm", "scan bhim", "scan bharatpe", "qr scan",
        "normal", "home", "gate ", "gate games on", "gate games off",
        "gate cat social on", "gate cat social off", "gate cat entertainment on", "gate cat entertainment off", "gate cat games on", "gate cat games off", "gate cat all on", "gate cat all off",
        "allow ", "gates",
        "prompt", "prompt ", "prompt reset",
        "relock gate", "relock screen-strict", "relock screen", "relock 5m", "relock 15m", "relock 30m", "relock off",
        "voice", "sh ", "sos", "sos set "
    )

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        // Single-line minimal telemetry bar (NO unguarded launcher exit bypass!)
        topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
            contentDescription = "Scarlet terminal status bar."
        }
        telemetryLeft = TextView(context).apply {
            text = "SCARLET / shell"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
        }
        telemetryRight = TextView(context).apply {
            text = "--%  OFF  --:--"
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.START
            setTextColor(ScarletPalette.TEXT_MUTED)
            gravity = Gravity.END
        }
        topBar.addView(telemetryLeft, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        topBar.addView(telemetryRight, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        topDivider = ScarletPalette.dividerLine(context)
        addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Micro `[1][2]` session tab strip — GONE unless >= 2 sessions are open!
        tabStrip = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setPadding(dp(16f), dp(4f), dp(16f), dp(4f))
            visibility = View.GONE
            setOnClickListener { onSessionShortcut("next") }
        }
        addView(tabStrip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Pinned single-line micro-HUD (custom goal / live timer) — GONE when empty!
        hudBanner = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setPadding(dp(16f), dp(4f), dp(16f), dp(4f))
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
            visibility = View.GONE
        }
        addView(hudBanner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Natural full-screen CMD/PowerShell ScrollView (scrollback + flowing prompt together!)
        // Zero setTextIsSelectable(true) and FOCUS_BLOCK_DESCENDANTS eliminates Android's snap-to-top bug!
        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            isFillViewport = true
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setBackgroundColor(ScarletPalette.BLACK)
            setOnTouchListener { _, ev ->
                scaleDetector.onTouchEvent(ev)
                tapDetector.onTouchEvent(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        swipeStartX = ev.x
                        swipeStartY = ev.y
                        swipeMultiTouch = false
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        swipeMultiTouch = true
                    }
                    MotionEvent.ACTION_UP -> {
                        val sx = swipeStartX
                        val sy = swipeStartY
                        swipeStartX = -1f
                        if (!swipeMultiTouch && !isPinching && sx > dp(28f)) {
                            val dx = ev.x - sx
                            val dy = ev.y - sy
                            val absDx = kotlin.math.abs(dx)
                            val absDy = kotlin.math.abs(dy)
                            if (absDx > dp(72f) && absDx > 2.2f * absDy) {
                                onSessionShortcut(if (dx < 0f) "next" else "prev")
                                return@setOnTouchListener true
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        swipeStartX = -1f
                        swipeMultiTouch = false
                    }
                }
                isPinching || swipeMultiTouch
            }
        }
        consoleContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(16f))
            setBackgroundColor(ScarletPalette.BLACK)
            setOnClickListener { showKeyboard() }
        }
        scrollbackView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 13.5f
            setLineSpacing(dp(4f).toFloat(), 1f)
            setTextColor(ScarletPalette.TEXT_MAIN)
            setTextIsSelectable(false)
            isFocusable = false
            isFocusableInTouchMode = false
            isLongClickable = false
            breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
            visibility = View.GONE
        }
        // Flowing active prompt line directly under output (starts at top on clear, flows down naturally!)
        promptView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 14f
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(6f))
            setBackgroundColor(ScarletPalette.BLACK)
            setTextColor(ScarletPalette.TEXT_MAIN)
            setTextIsSelectable(false)
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { showKeyboard() }
        }
        consoleContainer.addView(scrollbackView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        consoleContainer.addView(promptView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scrollView.addView(consoleContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Live inline calc / fuzzy app / command preview strip (GONE when input empty or disabled)
        previewLine = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 11f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(dp(16f), dp(2f), dp(16f), dp(4f))
            visibility = View.GONE
        }
        addView(previewLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        hintDivider = ScarletPalette.dividerLine(context)
        addView(hintDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Clean full-width bottom hint row directly above keyboard (zero icons — pure command shell)
        hintRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
        }
        hintLine = TextView(context).apply {
            text = "hist: ↑↓   tab: complete   cmds: commands"
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
            setOnClickListener { showKeyboard() }
        }
        hintRow.addView(hintLine, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(hintRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Integrated custom Scarlet Hacker Keyboard (SHELL / CODE mode) with top-right hide button
        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                currentInput.insert(cursorIndex, text)
                cursorIndex += text.length
                renderPrompt()
                updatePreview()
                scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
            }

            override fun onBackspace() {
                if (cursorIndex > 0) {
                    currentInput.deleteCharAt(cursorIndex - 1)
                    cursorIndex--
                    renderPrompt()
                    updatePreview()
                }
            }

            override fun onEnter() {
                val cmd = currentInput.toString()
                currentInput.clear()
                cursorIndex = 0
                updatePreview()
                onSubmitCommand(cmd)
                renderPrompt()
                scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
            }

            override fun onSpecial(code: String) {
                when (code) {
                    "HIDE" -> hideKeyboard()
                    "LEFT" -> if (cursorIndex > 0) { cursorIndex--; renderPrompt() }
                    "RIGHT" -> if (cursorIndex < currentInput.length) { cursorIndex++; renderPrompt() }
                    "UP" -> onHistoryUp()?.let {
                        currentInput.clear(); currentInput.append(it)
                        cursorIndex = currentInput.length
                        renderPrompt(); updatePreview()
                    }
                    "DOWN" -> {
                        val next = onHistoryDown()
                        currentInput.clear()
                        if (next != null) currentInput.append(next)
                        cursorIndex = currentInput.length
                        renderPrompt(); updatePreview()
                    }
                    "ESC", "CTRL+c" -> {
                        currentInput.clear(); cursorIndex = 0
                        onResetInteraction(); updatePreview(); renderPrompt()
                    }
                    "CTRL+l" -> { onResetInteraction(); clearLog() }
                    "CTRL+t" -> onSessionShortcut("new")
                    "CTRL+w" -> onSessionShortcut("close")
                    "CTRL+n" -> onSessionShortcut("next")
                    "CTRL+d" -> onOpenDrawer()
                    "TAB" -> handleTabComplete()
                }
            }
        }).apply {
            mode = ScarletImeView.Mode.SHELL
            showHideKey = true
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, ScarletPalette.recommendedKeyboardHeightPx(context)))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        val edgeZone = dp(24f).toFloat()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (ev.x <= edgeZone && ev.y < height - imeView.height) {
                    edgeStartX = ev.x
                    edgeTriggered = false
                } else {
                    edgeStartX = -1f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (edgeStartX >= 0f && !edgeTriggered && (ev.x - edgeStartX) > dp(42f)) {
                    edgeTriggered = true
                    onOpenDrawer()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                edgeStartX = -1f
                edgeTriggered = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // Reserve upper-left edge strip so Termux drawer swipe coexists with Android gesture back!
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val stripW = dp(24f)
            val stripH = (height * 0.45f).toInt().coerceAtLeast(dp(160f))
            val stripTop = (height * 0.15f).toInt()
            systemGestureExclusionRects = listOf(android.graphics.Rect(0, stripTop, stripW, stripTop + stripH))
        }
    }

    fun exportSession(): SessionState = SessionState(
        lines = lines.toMutableList(),
        input = currentInput.toString(),
        cursorIndex = cursorIndex
    )

    fun loadSession(state: SessionState) {
        lines.clear()
        lines.addAll(state.lines)
        currentInput.clear()
        currentInput.append(state.input)
        cursorIndex = state.cursorIndex.coerceIn(0, currentInput.length)
        renderScrollback(forceScrollBottom = true)
        renderPrompt()
        updatePreview()
    }

    fun updateTabStrip(count: Int, activeIndex: Int) {
        if (count < 2) {
            tabStrip.visibility = View.GONE
            return
        }
        val sb = SpannableStringBuilder("sessions  ")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        for (i in 0 until count) {
            val start = sb.length
            val label = if (i == activeIndex) "[${i + 1}]" else " ${i + 1} "
            sb.append(label).append(" ")
            sb.setSpan(
                ForegroundColorSpan(if (i == activeIndex) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_DIM),
                start, start + label.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        tabStrip.text = sb
        tabStrip.visibility = View.VISIBLE
    }

    fun updateHudBanner(text: String?) {
        if (text.isNullOrBlank()) {
            hudBanner.visibility = View.GONE
        } else {
            hudBanner.text = "HUD :: $text"
            hudBanner.setTextColor(ScarletPalette.SCARLET_BRIGHT)
            hudBanner.visibility = View.VISIBLE
        }
    }

    fun setPreviewEnabled(enabled: Boolean) {
        previewEnabled = enabled
        updatePreview()
    }

    fun setPromptSymbol(symbol: String) {
        val clean = ScarletPrefs.sanitizePromptSymbol(symbol)
        if (promptSymbol == clean) return
        promptSymbol = clean
        renderScrollback(forceScrollBottom = false)
        renderPrompt()
    }

    fun exportScrollbackJson(maxLines: Int = 120): String {
        val arr = org.json.JSONArray()
        for (entry in lines.filter { it.persist }.takeLast(maxLines)) {
            val obj = org.json.JSONObject()
            obj.put("t", entry.time)
            obj.put("c", entry.isCmd)
            obj.put("x", entry.text)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun importScrollbackJson(rawJson: String) {
        if (rawJson.isBlank()) return
        val loaded = runCatching {
            val arr = org.json.JSONArray(rawJson)
            val out = mutableListOf<LogLine>()
            val start = (arr.length() - 120).coerceAtLeast(0)
            for (i in start until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("x", "")
                if (text.length > 1000) continue
                out.add(
                    LogLine(
                        time = obj.optString("t", ""),
                        isCmd = obj.optBoolean("c", false),
                        text = text
                    )
                )
            }
            out
        }.getOrNull() ?: return
        if (loaded.isEmpty()) return
        lines.clear()
        lines.addAll(loaded)
        renderScrollback(forceScrollBottom = true)
    }

    private fun formatPromptLabel(): String = if (ScarletPalette.isHudTheme) {
        "PS $promptSymbol "
    } else {
        "$promptSymbol "
    }

    fun applyThemeAndFont(fontScale: String) {
        val mult = ScarletPalette.fontMultiplier(fontScale)
        setBackgroundColor(ScarletPalette.BLACK)
        scrollView.setBackgroundColor(ScarletPalette.BLACK)
        consoleContainer.setBackgroundColor(ScarletPalette.BLACK)
        promptView.setBackgroundColor(ScarletPalette.BLACK)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        hintDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        scrollbackView.textSize = 13.5f * mult
        promptView.textSize = 14f * mult
        hintLine.setTextColor(ScarletPalette.TEXT_DIM)
        previewLine.setTextColor(ScarletPalette.TEXT_DIM)
        telemetryRight.setTextColor(ScarletPalette.TEXT_MUTED)

        // Concept C `hud` skin adds crisp brutalist crimson framing around console & header!
        if (ScarletPalette.isHudTheme) {
            topBar.background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = ScarletPalette.CRIMSON,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            scrollView.background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
        } else {
            topBar.background = null
            scrollView.setBackgroundColor(ScarletPalette.BLACK)
        }
        imeView.refreshTheme()
        refreshTelemetryLeft()
        renderScrollback(forceScrollBottom = false)
        renderPrompt()
    }

    private fun updatePreview() {
        if (!previewEnabled) {
            previewLine.visibility = View.GONE
            return
        }
        val raw = currentInput.toString().trim()
        if (raw.isEmpty()) {
            previewLine.visibility = View.GONE
            return
        }
        val lower = raw.lowercase(java.util.Locale.ROOT)
        val preview = when {
            raw.startsWith("=") -> {
                val res = ScarletCalc.evaluate(raw.substring(1))
                if (res != null) "calc -> $res" else null
            }
            lower.startsWith("open ") || lower.startsWith("info ") -> {
                val arg = raw.substring(5).trim()
                val matches = onAppCompletions(arg)
                if (matches.isNotEmpty()) "match -> ${matches.take(4).joinToString(" | ")}" else null
            }
            else -> {
                val allBuiltins = tabBuiltins + onExtraCompletions()
                val matches = allBuiltins.distinct().filter { it.startsWith(lower) && it != lower }
                if (matches.isNotEmpty()) "hint -> ${matches.take(4).joinToString(" | ")}" else null
            }
        }
        if (preview == null) {
            previewLine.visibility = View.GONE
        } else {
            previewLine.text = preview
            previewLine.visibility = View.VISIBLE
        }
    }

    private fun handleTabComplete() {
        val raw = currentInput.toString()
        val lower = raw.lowercase(java.util.Locale.ROOT)
        val verbPrefix = when {
            lower.startsWith("open ") -> "open "
            lower.startsWith("info ") -> "info "
            lower.startsWith("gate ") -> "gate "
            lower.startsWith("allow ") -> "allow "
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
                    renderPrompt(); updatePreview()
                }
                appMatches.size > 1 -> appendOutput("apps: ${appMatches.take(8).joinToString("  |  ")}")
            }
            return
        }

        val p = raw.trim().lowercase(java.util.Locale.ROOT)
        val matches = (tabBuiltins + onExtraCompletions()).distinct().filter { it.startsWith(p) && it != p }
        when {
            matches.size == 1 -> {
                currentInput.clear()
                currentInput.append(matches[0])
                cursorIndex = currentInput.length
                renderPrompt(); updatePreview()
            }
            matches.size > 1 -> appendOutput("matches: ${matches.take(8).joinToString("  |  ")}")
        }
    }

    fun setFallbackBadge(fallback: Boolean) {
        isFallbackMode = fallback
        refreshTelemetryLeft()
    }

    private fun refreshTelemetryLeft() {
        val modeTag = if (isCodeMode) "code" else "shell"
        val prefix = if (ScarletPalette.isHudTheme) "PS scarlet" else "SCARLET / $modeTag"
        telemetryLeft.text = if (isFallbackMode) "$prefix [FB]" else prefix
        telemetryLeft.setTextColor(if (isFallbackMode) ScarletPalette.TEXT_WARN else ScarletPalette.TEXT_MUTED)
    }

    fun updateTelemetry(
        timeText: String,
        batteryPct: Int,
        charging: Boolean,
        net: String,
        speed: String,
        audioBadge: String,
        ringerBadge: String
    ) {
        currentTime = timeText
        val batStr = if (charging) "⚡$batteryPct%" else "$batteryPct%"
        val netStr = if (speed.isNotEmpty()) "$net $speed" else net
        val parts = mutableListOf(batStr, netStr)
        if (audioBadge.isNotEmpty()) parts.add(audioBadge)
        if (ringerBadge.isNotEmpty()) parts.add(ringerBadge)
        parts.add(timeText)
        telemetryRight.text = parts.joinToString("  ")
    }

    fun hideKeyboard() {
        if (imeView.visibility != View.GONE) {
            imeView.visibility = View.GONE
            refreshHintLine()
        }
    }

    fun showKeyboard() {
        if (imeView.visibility != View.VISIBLE) {
            imeView.visibility = View.VISIBLE
            refreshHintLine()
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    fun toggleKeyboard() {
        if (imeView.visibility == View.VISIBLE) hideKeyboard() else showKeyboard()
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
        if (imeView.visibility != View.VISIBLE) {
            hintLine.text = "tap to type  •  [SHOW KB]"
            return
        }
        hintLine.text = customHint ?: if (isCodeMode) {
            "hist: ↑↓   kb: code   swipe left-edge: drawer"
        } else {
            "hist: ↑↓   tab: complete   config  |  cmds: help"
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

    /** Appends output marked non-persistent so secrets (e.g. `pass`) never touch scrollback.json. */
    fun appendSensitiveOutput(text: String) {
        if (text.isEmpty()) return
        val shouldScroll = isNearBottom()
        for (line in text.split('\n')) {
            lines.add(LogLine("", isCmd = false, text = line, persist = false))
        }
        trimLines()
        renderScrollback(forceScrollBottom = shouldScroll)
    }

    /** Appends semantic colorized lines (re-tinted live across all 5 themes!). */
    fun appendRichLines(
        richLines: List<RichLine>,
        persist: Boolean = false,
        scrollToTopOfBlock: Boolean = true
    ) {
        if (richLines.isEmpty()) return
        for (rl in richLines) {
            lines.add(LogLine("", isCmd = false, text = rl.text, spans = rl.spans, persist = persist))
        }
        trimLines()
        val targetStartLogical = (lines.size - richLines.size).coerceAtLeast(0)
        renderScrollback(forceScrollBottom = !scrollToTopOfBlock)
        if (scrollToTopOfBlock) {
            scrollbackView.post {
                val layout = scrollbackView.layout
                val fullText = scrollbackView.text
                if (layout != null && fullText != null) {
                    var charOff = 0
                    var nlSeen = 0
                    while (nlSeen < targetStartLogical && charOff < fullText.length) {
                        if (fullText[charOff] == '\n') nlSeen++
                        charOff++
                    }
                    val visualLine = layout.getLineForOffset(charOff.coerceIn(0, fullText.length))
                    scrollView.smoothScrollTo(0, layout.getLineTop(visualLine))
                } else {
                    scrollView.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }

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
        onScrollbackCleared()
    }

    fun toggleCursorBlink() {
        cursorOn = !cursorOn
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

    private fun roleColor(role: SpanRole): Int = when (role) {
        SpanRole.HEADER -> ScarletPalette.SCARLET_BRIGHT
        SpanRole.PICKER -> ScarletPalette.CRIMSON
        SpanRole.CMD -> ScarletPalette.TEXT_MAIN
        SpanRole.ARGS -> ScarletPalette.TEXT_WARN
        SpanRole.ALIAS -> ScarletPalette.TEXT_DIM
        SpanRole.SUMMARY -> ScarletPalette.TEXT_OK
        SpanRole.EXAMPLE -> ScarletPalette.TEXT_MUTED
        SpanRole.BADGE_GATED -> ScarletPalette.TEXT_ERR
        SpanRole.BADGE_WARN -> ScarletPalette.TEXT_WARN
        SpanRole.BADGE_OK -> ScarletPalette.TEXT_OK
    }

    private fun renderScrollback(forceScrollBottom: Boolean) {
        if (lines.isEmpty()) {
            scrollbackView.text = ""
            scrollbackView.visibility = View.GONE
            return
        }
        scrollbackView.visibility = View.VISIBLE
        val promptLabel = formatPromptLabel()
        val sb = SpannableStringBuilder()
        for (entry in lines) {
            if (entry.isCmd) {
                val pStart = sb.length
                sb.append(promptLabel)
                sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val cStart = sb.length
                sb.append("${entry.text}\n")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), cStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (entry.spans != null) {
                for (sp in entry.spans) {
                    if (sp.text.isEmpty()) continue
                    val s = sb.length
                    sb.append(sp.text)
                    sb.setSpan(ForegroundColorSpan(roleColor(sp.role)), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (sp.bold) {
                        sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                sb.append('\n')
            } else {
                val oStart = sb.length
                sb.append("${entry.text}\n")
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
        val promptLabel = formatPromptLabel()
        val sb = SpannableStringBuilder()

        val pStart = sb.length
        sb.append(promptLabel)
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

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
