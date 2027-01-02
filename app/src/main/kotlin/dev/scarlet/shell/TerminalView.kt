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
import android.widget.FrameLayout
import android.widget.ImageView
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
    private val onOpenStats: () -> Unit = {},
    private val onSessionShortcut: (String) -> Unit = {}, // "new", "next", "prev", "close", "clear <1..5>", "<1..5>"
    private val onScrollbackCleared: () -> Unit = {},
    private val onPinchFontStep: (Int) -> Unit = {},
    private val onOpenConfig: () -> Unit = {},
    private val onOpenGuide: () -> Unit = {},
    private val onLockNow: () -> Unit = {},
    private val onTapUpdate: () -> Unit = {},
    private val onTapUpdateLog: () -> Unit = {},
    private val onTapPostUpdateLog: () -> Unit = {},
    private val onDismissPostUpdate: () -> Unit = {},
    private val onTapHud: () -> Unit = {}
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
    private val promptSb = SpannableStringBuilder()
    private val previewRunnable = Runnable { computeAndApplyPreview() }
    private var cachedCompletions: List<String>? = null
    private var ghostText: String = ""
    private var ghostAcceptText: String? = null
    private var cursorIndex = 0
    private var isCodeMode = false
    private var isFallbackMode = false
    private var activeTabIdx = 0
    private var customHint: String? = null
    private var zenMode = false
    private var prismBgEnabled = true
    private var previewEnabled = true
    private var showCmdTimestamps = true
    private var promptSymbol: String = ">"
    private var welcomeMetaText: String = ""
    private var contextButtons: List<Pair<String, String>> = emptyList()

    private val topBar: LinearLayout
    private val topDivider: View
    private val telemetryLeft: TextView
    private val telemetryRight: TextView
    private val tabBarRow: LinearLayout
    private val tabChipsContainer: LinearLayout
    private val tabAddBtn: TextView
    private val tabDivider: View
    private val hudBanner: TextView
    private val updateBanner: LinearLayout
    private val updateInstallText: TextView
    private val updateLogBtn: TextView
    private val postUpdateBanner: LinearLayout
    private val postUpdateText: TextView
    private val postUpdateLogBtn: TextView
    private val postUpdateCloseBtn: TextView
    private val consoleHost: FrameLayout
    private val prismBgView: ImageView
    private val scrollView: ScrollView
    private val consoleContainer: LinearLayout
    private val welcomeCard: LinearLayout
    private val welcomeMetaView: TextView
    private val scrollbackView: TextView
    private val promptView: TextView
    private val previewScroll: android.widget.HorizontalScrollView
    private val previewLine: TextView
    private val hintDivider: View
    private val hintRow: LinearLayout
    val imeView: ScarletImeView

    private var cursorOn = true
    private var currentTime = "00:00"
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
        "note", "notes", "hud ", "hud clear", "timer ",
        "preset", "preset list", "preset normal", "preset reset", "preset comm", "preset dev", "preset night", "preset minimal",
        "setup", "stats", "diag",
        "sysinfo", "si", "lock", "locklen ", "relock ",
        "clear", "cls", "help", "commands", "cmds", "man ", "cmd", "cmd ls", "cmd cats", "cmd cat ", "cmd add ", "cmd rm ", "cmd run ",
        "cmd seed comm", "cmd seed fin", "cmd seed nav", "cmd seed dev", "cmd seed edu", "cmd seed work", "cmd seed util", "cmd seed all", "cmd --help",
        "tx ", "tx -i ", "tx status", "tx setup", "copy", "copy last", "copy cmd", "sh status", "sh setup",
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
        "wifi", "wifi on", "wifi off", "bt", "bt on", "bt off", "bluetooth", "data", "data on", "data off",
        "hotspot", "hotspot on", "hotspot off", "airplane", "location", "gps",
        "dnd", "display", "sound", "kb code", "kb shell", "kb sound ", "kb popup ", "kb status", "ime setup",
        "settings", "settings home", "exit-launcher",
        "update", "update -y", "update now", "update check", "update check --fresh", "update log", "update notes", "update changelog", "changelog",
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
            text = "scarlet:~"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setPadding(0, 0, dp(10f), 0)
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
            contentDescription = "Scarlet header. Tap to open stats."
            setOnClickListener {
                onResetInteraction()
                onOpenStats()
            }
        }
        telemetryRight = TextView(context).apply {
            text = "--% · OFF · --:--"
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

        // Real interactive per-tab strip (`[1]` `2` `3` `+`) — GONE unless >= 2 sessions open!
        tabBarRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            setBackgroundColor(ScarletPalette.KEY_BG)
            visibility = View.GONE
        }
        tabChipsContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabAddBtn = TextView(context).apply {
            text = "[+]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(dp(8f), dp(3f), dp(4f), dp(3f))
            setOnClickListener { onSessionShortcut("new") }
        }
        tabBarRow.addView(tabChipsContainer, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        tabBarRow.addView(tabAddBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(tabBarRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        tabDivider = ScarletPalette.dividerLine(context).apply { visibility = View.GONE }
        addView(tabDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Pinned single-line micro-HUD (custom goal / live timer / TMP unlock) — GONE when empty!
        hudBanner = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setPadding(dp(16f), dp(5f), dp(16f), dp(5f))
            setTextColor(ScarletPalette.AMBER_WARN)
            setBackgroundColor(ScarletPalette.KEY_BG)
            contentDescription = "Tap to clear pinned HUD"
            visibility = View.GONE
            setOnClickListener { onTapHud() }
        }
        addView(hudBanner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Split amber update bar: left installs, right [LOG] opens GitHub release changelog — GONE when up to date!
        updateBanner = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(4f), dp(12f), dp(4f))
            setBackgroundColor(ScarletPalette.KEY_BG)
            visibility = View.GONE
        }
        updateInstallText = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.AMBER_WARN)
            setPadding(0, dp(3f), dp(8f), dp(3f))
            setOnClickListener { onTapUpdate() }
        }
        updateLogBtn = TextView(context).apply {
            text = "LOG"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10f
            setTextColor(ScarletPalette.AMBER_WARN)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.AMBER_WARN,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            setOnClickListener { onTapUpdateLog() }
        }
        updateBanner.addView(updateInstallText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        updateBanner.addView(updateLogBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(updateBanner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Temporary post-update confirmation strip (auto-hides after 15s, or tap [×])
        postUpdateBanner = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(4f), dp(10f), dp(4f))
            setBackgroundColor(ScarletPalette.KEY_BG)
            visibility = View.GONE
        }
        postUpdateText = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.EMERALD_OK)
            setPadding(0, dp(3f), dp(8f), dp(3f))
        }
        postUpdateLogBtn = TextView(context).apply {
            text = "FULL LOG"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10f
            setTextColor(ScarletPalette.EMERALD_OK)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.EMERALD_OK,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            setOnClickListener { onTapPostUpdateLog() }
        }
        postUpdateCloseBtn = TextView(context).apply {
            text = "×"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 13f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(dp(10f), dp(1f), dp(4f), dp(1f))
            setOnClickListener {
                postUpdateBanner.visibility = View.GONE
                onDismissPostUpdate()
            }
        }
        postUpdateBanner.addView(postUpdateText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        postUpdateBanner.addView(postUpdateLogBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        postUpdateBanner.addView(postUpdateCloseBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(postUpdateBanner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Host FrameLayout keeps subtle Scarlet Prism behind scrollback ONLY (never behind keyboard!)
        consoleHost = FrameLayout(context).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }
        prismBgView = ImageView(context).apply {
            setImageResource(R.drawable.scarlet_prism_art)
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = 0.58f
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        consoleHost.addView(
            prismBgView,
            FrameLayout.LayoutParams(dp(248f), dp(350f), Gravity.CENTER)
        )

        // Natural full-screen CMD/PowerShell ScrollView (scrollback + flowing prompt together!)
        // Zero setTextIsSelectable(true) and FOCUS_BLOCK_DESCENDANTS eliminates Android's snap-to-top bug!
        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            isFillViewport = true
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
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
            setPadding(dp(16f), dp(14f), dp(16f), dp(16f))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnClickListener { showKeyboard() }
        }
        // Minimal empty-session welcome card (auto-hides once user runs commands!)
        welcomeCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = ScarletPalette.BORDER_DIM,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 4f)
            )
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            visibility = View.GONE
        }
        welcomeCard.addView(TextView(context).apply {
            text = "SCARLET // READY"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        })
        welcomeMetaView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(0, dp(3f), 0, dp(8f))
        }
        welcomeCard.addView(welcomeMetaView)
        val quickRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        for (cmd in listOf("apps", "msgs", "pay", "commands")) {
            quickRow.addView(TextView(context).apply {
                text = "[$cmd]"
                typeface = ScarletPalette.MONO_BOLD
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(ScarletPalette.TEXT_BODY)
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                background = ScarletPalette.boxDrawable(
                    fill = ScarletPalette.BLACK,
                    stroke = ScarletPalette.BORDER_DIM,
                    strokePx = dpMin1(1f),
                    radiusPx = ScarletPalette.dpF(context, 3f)
                )
                setOnClickListener { onSubmitCommand(cmd) }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (cmd == "commands") 0 else dp(6f)
            })
        }
        welcomeCard.addView(quickRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        consoleContainer.addView(welcomeCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12f)
        })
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
            minLines = 1
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(0, dp(2f), 0, dp(6f))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setTextColor(ScarletPalette.TEXT_MAIN)
            setTextIsSelectable(false)
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { showKeyboard() }
        }
        consoleContainer.addView(scrollbackView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        consoleContainer.addView(promptView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scrollView.addView(consoleContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        consoleHost.addView(scrollView, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(consoleHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Scrollable live inline calc / fuzzy app / ALL command hint strip — fixed 24dp height prevents layout bounce!
        previewScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            setBackgroundColor(ScarletPalette.KEY_BG)
        }
        previewLine = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 11f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(ScarletPalette.AMBER_WARN)
            setBackgroundColor(ScarletPalette.KEY_BG)
            setPadding(dp(16f), 0, dp(16f), 0)
            text = ""
            visibility = View.VISIBLE
            setOnClickListener {
                val txt = currentInput.toString().trim()
                if (txt.isEmpty()) return@setOnClickListener
                if (txt.startsWith("=")) {
                    val v = ScarletCalc.evaluate(txt.substring(1))
                    if (v != null) appendOutput("= $v")
                } else {
                    handleTabComplete()
                }
            }
        }
        previewScroll.addView(previewLine, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(previewScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(24f)))

        hintDivider = ScarletPalette.dividerLine(context)
        addView(hintDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        // Real clickable bottom action bar (zero icons — pure brutalist terminal buttons!)
        hintRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ScarletPalette.KEY_BG)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
        }
        addView(hintRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(38f)))

        // Integrated custom Scarlet Hacker Keyboard (SHELL / CODE mode) with top-right hide button
        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                currentInput.insert(cursorIndex, text)
                cursorIndex += text.length
                renderPrompt()
                schedulePreview()
                scrollToBottomIfAway()
            }

            override fun onBackspace() {
                if (cursorIndex > 0) {
                    currentInput.deleteCharAt(cursorIndex - 1)
                    cursorIndex--
                    renderPrompt()
                    schedulePreview()
                }
            }

            override fun onEnter() {
                val cmd = currentInput.toString()
                currentInput.clear()
                cursorIndex = 0
                clearPreviewImmediate()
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
                    "CTRL+d" -> onOpenConfig()
                    "TAB" -> handleTabComplete()
                }
            }
        }).apply {
            mode = ScarletImeView.Mode.SHELL
            showHideKey = true
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, ScarletPalette.recommendedKeyboardHeightPx(context)))
        rebuildBottomBar()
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
        activeTabIdx = activeIndex.coerceAtLeast(0)
        refreshTelemetryLeft()
        if (count < 2) {
            tabBarRow.visibility = View.GONE
            tabDivider.visibility = View.GONE
            return
        }
        tabChipsContainer.removeAllViews()
        for (i in 0 until count) {
            val active = (i == activeIndex)
            val chip = TextView(context).apply {
                text = if (active) "[${i + 1}]" else " ${i + 1} "
                typeface = ScarletPalette.MONO_BOLD
                textSize = 11f
                setTextColor(if (active) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_MUTED)
                background = if (active) ScarletPalette.boxDrawable(
                    fill = ScarletPalette.KEY_PRESSED,
                    stroke = ScarletPalette.CRIMSON,
                    strokePx = dpMin1(1f),
                    radiusPx = ScarletPalette.dpF(context, 3f)
                ) else null
                setPadding(dp(10f), dp(3f), dp(10f), dp(3f))
                setOnClickListener { onSessionShortcut((i + 1).toString()) }
                setOnLongClickListener {
                    onSessionShortcut("clear ${i + 1}")
                    true
                }
            }
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            }
            tabChipsContainer.addView(chip, lp)
        }
        tabAddBtn.visibility = if (count < 5) View.VISIBLE else View.GONE
        tabAddBtn.setTextColor(ScarletPalette.TEXT_MUTED)
        tabBarRow.setBackgroundColor(ScarletPalette.KEY_BG)
        tabDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        tabBarRow.visibility = View.VISIBLE
        tabDivider.visibility = View.VISIBLE
    }

    fun updateWelcomeMeta(text: String) {
        welcomeMetaText = text
        welcomeMetaView.text = text
        refreshWelcomeVisibility()
    }

    private fun refreshWelcomeVisibility() {
        val hasCmds = lines.any { it.isCmd }
        welcomeCard.visibility = if (!hasCmds && lines.size <= 3 && welcomeMetaText.isNotEmpty()) View.VISIBLE else View.GONE
    }

    fun updateUpdateBanner(version: String?, sizeLabel: String = "") {
        if (version.isNullOrBlank()) {
            updateBanner.visibility = View.GONE
        } else {
            val sz = if (sizeLabel.isNotBlank()) " · $sizeLabel" else ""
            updateInstallText.text = "UPDATE -> $version$sz  [INSTALL]"
            updateInstallText.setTextColor(ScarletPalette.AMBER_WARN)
            updateLogBtn.setTextColor(ScarletPalette.AMBER_WARN)
            updateLogBtn.background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.AMBER_WARN,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            updateBanner.setBackgroundColor(ScarletPalette.KEY_BG)
            updateBanner.visibility = View.VISIBLE
        }
    }

    fun showPostUpdateBanner(version: String?) {
        if (version.isNullOrBlank()) {
            postUpdateBanner.visibility = View.GONE
        } else {
            postUpdateText.text = "UPDATED -> $version"
            postUpdateText.setTextColor(ScarletPalette.EMERALD_OK)
            postUpdateLogBtn.setTextColor(ScarletPalette.EMERALD_OK)
            postUpdateLogBtn.background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.EMERALD_OK,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            postUpdateCloseBtn.setTextColor(ScarletPalette.TEXT_MUTED)
            postUpdateBanner.setBackgroundColor(ScarletPalette.KEY_BG)
            postUpdateBanner.visibility = View.VISIBLE
        }
    }

    fun setCmdTimestamps(enabled: Boolean) {
        if (showCmdTimestamps == enabled) return
        showCmdTimestamps = enabled
        renderScrollback(forceScrollBottom = false)
    }

    fun setContextActions(actionsList: List<Pair<String, String>>) {
        contextButtons = actionsList
        rebuildBottomBar()
    }

    private fun rebuildBottomBar() {
        hintRow.removeAllViews()
        hintRow.setBackgroundColor(ScarletPalette.KEY_BG)
        val items: List<Triple<String, Int, () -> Unit>> = if (contextButtons.isNotEmpty()) {
            contextButtons.map { (lbl, cmd) ->
                val color = when {
                    lbl == "CANCEL" || lbl == "NO" -> ScarletPalette.TEXT_ERR
                    lbl == "YES" -> ScarletPalette.EMERALD_OK
                    else -> ScarletPalette.AMBER_WARN
                }
                Triple(lbl, color) { onSubmitCommand(cmd) }
            }
        } else {
            val kbLabel = if (imeView.visibility == View.VISIBLE) "HIDE KB" else "SHOW KB"
            listOf(
                Triple("CONFIG", ScarletPalette.TEXT_BODY) { onOpenConfig() },
                Triple("GUIDE", ScarletPalette.TEXT_BODY) { onOpenGuide() },
                Triple("LOCK", ScarletPalette.SCARLET_BRIGHT) { onLockNow() },
                Triple(kbLabel, ScarletPalette.TEXT_MUTED) { toggleKeyboard() }
            )
        }
        items.forEachIndexed { idx, (label, color, action) ->
            val btn = TextView(context).apply {
                text = label
                typeface = ScarletPalette.MONO_BOLD
                textSize = 10f
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(color)
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                setOnClickListener { action() }
            }
            hintRow.addView(btn, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            if (idx < items.lastIndex) {
                hintRow.addView(View(context).apply {
                    setBackgroundColor(ScarletPalette.BORDER_DIM)
                }, LayoutParams(dpMin1(1f), dp(14f)))
            }
        }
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
        scrollView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        consoleContainer.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        promptView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        tabDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        tabBarRow.setBackgroundColor(ScarletPalette.KEY_BG)
        hudBanner.setBackgroundColor(ScarletPalette.KEY_BG)
        hudBanner.setTextColor(ScarletPalette.AMBER_WARN)
        updateBanner.setBackgroundColor(ScarletPalette.KEY_BG)
        updateInstallText.setTextColor(ScarletPalette.AMBER_WARN)
        updateLogBtn.setTextColor(ScarletPalette.AMBER_WARN)
        updateLogBtn.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.BLACK,
            stroke = ScarletPalette.AMBER_WARN,
            strokePx = dpMin1(1f),
            radiusPx = ScarletPalette.dpF(context, 3f)
        )
        postUpdateBanner.setBackgroundColor(ScarletPalette.KEY_BG)
        postUpdateText.setTextColor(ScarletPalette.EMERALD_OK)
        postUpdateLogBtn.setTextColor(ScarletPalette.EMERALD_OK)
        postUpdateLogBtn.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.BLACK,
            stroke = ScarletPalette.EMERALD_OK,
            strokePx = dpMin1(1f),
            radiusPx = ScarletPalette.dpF(context, 3f)
        )
        postUpdateCloseBtn.setTextColor(ScarletPalette.TEXT_MUTED)
        hintDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        scrollbackView.textSize = 13.5f * mult
        promptView.textSize = 14f * mult
        previewLine.setTextColor(ScarletPalette.AMBER_WARN)
        previewLine.setBackgroundColor(ScarletPalette.KEY_BG)
        previewScroll.setBackgroundColor(ScarletPalette.KEY_BG)
        welcomeCard.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.KEY_BG,
            stroke = ScarletPalette.BORDER_DIM,
            strokePx = dpMin1(1f),
            radiusPx = ScarletPalette.dpF(context, 4f)
        )
        welcomeMetaView.setTextColor(ScarletPalette.TEXT_MUTED)
        rebuildBottomBar()

        // Concept C `hud` skin adds crisp brutalist crimson framing around console & header!
        consoleHost.setBackgroundColor(ScarletPalette.BLACK)
        prismBgView.visibility = if (prismBgEnabled) View.VISIBLE else View.GONE
        if (ScarletPalette.isHudTheme) {
            topBar.background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = ScarletPalette.CRIMSON,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            scrollView.background = ScarletPalette.boxDrawable(
                fill = android.graphics.Color.TRANSPARENT,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
        } else {
            topBar.background = null
            scrollView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        imeView.refreshTheme()
        refreshTelemetryLeft()
        renderScrollback(forceScrollBottom = false)
        renderPrompt()
    }

    fun invalidateCompletionsCache() {
        cachedCompletions = null
    }

    private fun mergedCompletions(): List<String> {
        val existing = cachedCompletions
        if (existing != null) return existing
        val built = (tabBuiltins + ScarletCommandCatalog.allCommandTokens() + onExtraCompletions()).distinct()
        cachedCompletions = built
        return built
    }

    private fun isSensitiveInput(lower: String): Boolean =
        lower.startsWith("pass ") || lower.startsWith("pay ") || lower.startsWith("reply ") ||
            lower == "pass" || lower == "pay" || lower == "reply"

    private fun clearPreviewImmediate() {
        removeCallbacks(previewRunnable)
        if (previewLine.text.isNotEmpty()) previewLine.text = ""
        val hadGhost = ghostText.isNotEmpty() || ghostAcceptText != null
        ghostText = ""
        ghostAcceptText = null
        if (hadGhost) renderPrompt()
    }

    private fun schedulePreview() {
        removeCallbacks(previewRunnable)
        if (!previewEnabled || currentInput.isEmpty()) {
            clearPreviewImmediate()
            return
        }
        val lower = currentInput.toString().trim().lowercase(java.util.Locale.ROOT)
        if (isSensitiveInput(lower)) {
            clearPreviewImmediate()
            return
        }
        postDelayed(previewRunnable, 35L)
    }

    private fun updatePreview() {
        schedulePreview()
    }

    private fun computeAndApplyPreview() {
        if (!previewEnabled) {
            clearPreviewImmediate()
            return
        }
        val raw = currentInput.toString().trim()
        if (raw.isEmpty()) {
            clearPreviewImmediate()
            return
        }
        val lower = raw.lowercase(java.util.Locale.ROOT)
        if (isSensitiveInput(lower)) {
            clearPreviewImmediate()
            return
        }
        val rawExact = currentInput.toString()
        val rawLower = rawExact.lowercase(java.util.Locale.ROOT)
        val appVerb = when {
            rawLower.startsWith("open ") -> "open "
            rawLower.startsWith("info ") -> "info "
            rawLower.startsWith("gate ") -> "gate "
            rawLower.startsWith("allow ") -> "allow "
            rawLower.startsWith("allow-temp ") -> "allow-temp "
            else -> null
        }

        val helpVerb = when {
            rawLower.startsWith("help ") -> "help "
            rawLower.startsWith("commands ") -> "commands "
            rawLower.startsWith("cmds ") -> "cmds "
            rawLower.startsWith("man ") -> "man "
            else -> null
        }

        var preview: String? = null
        var newGhost = ""
        var newAccept: String? = null

        when {
            lower in setOf("help", "commands", "cmds", "?") -> {
                val catSlugs = listOf("all") + ScarletCommandCatalog.CATEGORIES.map { it.slug }
                preview = "help -> ${catSlugs.joinToString(" | ")}"
                newGhost = "  → [1-9 | all | <cmd>]"
                newAccept = null
            }
            helpVerb != null -> {
                val q = rawExact.substring(helpVerb.length).trim().lowercase(java.util.Locale.ROOT)
                val catSlugs = listOf("all") + ScarletCommandCatalog.CATEGORIES.map { it.slug }
                val pool = (catSlugs + ScarletCommandCatalog.allCommandTokens() + onExtraCompletions()).distinct()
                val matches = pool.filter { q.isEmpty() || it.lowercase(java.util.Locale.ROOT).startsWith(q) }
                if (matches.isNotEmpty()) {
                    val best = matches[0]
                    preview = "help (${matches.size}) -> ${matches.joinToString(" | ")}"
                    newAccept = "$helpVerb$best"
                    newGhost = if (q.isNotEmpty() && best.startsWith(q, ignoreCase = true) && best.length > q.length) {
                        best.substring(q.length)
                    } else if (q.isEmpty()) {
                        best
                    } else {
                        "  → $best"
                    }
                }
            }
            raw.startsWith("=") -> {
                val res = ScarletCalc.evaluate(raw.substring(1))
                if (res != null) {
                    preview = "calc -> $res"
                    newGhost = "  → $res"
                }
            }
            appVerb != null -> {
                val arg = rawExact.substring(appVerb.length).trim()
                val matches = onAppCompletions(arg)
                if (matches.isNotEmpty()) {
                    val best = matches[0]
                    preview = "match (${matches.size}) -> ${matches.joinToString(" | ")}"
                    newAccept = "$appVerb$best"
                    newGhost = if (arg.isNotEmpty() && best.startsWith(arg, ignoreCase = true) && best.length > arg.length) {
                        best.substring(arg.length)
                    } else if (arg.isEmpty()) {
                        best
                    } else {
                        "  → $best"
                    }
                }
            }
            else -> {
                val cmdMatches = mergedCompletions().filter { it.startsWith(lower) && it.trim() != lower }
                val bareWord = !lower.contains(' ') && lower.length >= 2
                if (cmdMatches.isNotEmpty()) {
                    val best = cmdMatches[0]
                    preview = "hint (${cmdMatches.size}) -> ${cmdMatches.joinToString(" | ")}"
                    newAccept = best
                    newGhost = if (best.startsWith(rawExact, ignoreCase = true) && best.length > rawExact.length) {
                        best.substring(rawExact.length)
                    } else if (best.trim() != lower) {
                        "  → ${best.trim()}"
                    } else ""
                } else if (bareWord) {
                    val appMatches = onAppCompletions(raw)
                    if (appMatches.isNotEmpty()) {
                        val bestApp = appMatches[0]
                        preview = "app (${appMatches.size}) -> ${appMatches.joinToString(" | ")}"
                        newAccept = "open $bestApp"
                        newGhost = "  → open $bestApp"
                    } else {
                        val subMatches = mergedCompletions().filter { it.contains(lower) && it.trim() != lower }
                        if (subMatches.isNotEmpty()) {
                            val bestSub = subMatches[0]
                            preview = "hint (${subMatches.size}) -> ${subMatches.joinToString(" | ")}"
                            newAccept = bestSub
                            newGhost = "  → ${bestSub.trim()}"
                        }
                    }
                }
            }
        }

        val nextText = preview.orEmpty()
        if (previewLine.text.toString() != nextText) {
            previewLine.text = nextText
            previewScroll.scrollTo(0, 0)
        }
        val ghostChanged = ghostText != newGhost || ghostAcceptText != newAccept
        ghostText = newGhost
        ghostAcceptText = newAccept
        if (ghostChanged) renderPrompt()
    }

    private fun scrollToBottomIfAway() {
        val child = scrollView.getChildAt(0) ?: return
        val dist = child.bottom - (scrollView.height + scrollView.scrollY)
        if (dist > dp(12f)) {
            scrollView.scrollTo(0, (child.bottom - scrollView.height).coerceAtLeast(0))
        }
    }

    private fun handleTabComplete() {
        val raw = currentInput.toString()
        val lower = raw.lowercase(java.util.Locale.ROOT)
        if (isSensitiveInput(lower.trim())) return

        // Accept inline Fish/PowerShell ghost suggestion directly when cursor is at end
        val accept = ghostAcceptText
        if (cursorIndex == currentInput.length && !accept.isNullOrBlank()) {
            currentInput.clear()
            currentInput.append(accept)
            cursorIndex = currentInput.length
            ghostText = ""
            ghostAcceptText = null
            renderPrompt()
            schedulePreview()
            return
        }

        val verbPrefix = when {
            lower.startsWith("open ") -> "open "
            lower.startsWith("info ") -> "info "
            lower.startsWith("gate ") -> "gate "
            lower.startsWith("allow ") -> "allow "
            lower.startsWith("allow-temp ") -> "allow-temp "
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
        val matches = mergedCompletions().filter { it.startsWith(p) && it != p }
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
        val sb = SpannableStringBuilder()
        val brand = if (ScarletPalette.isHudTheme) "PS scarlet" else "scarlet"
        val path = when {
            isCodeMode -> "~/code"
            activeTabIdx > 0 -> "~/s${activeTabIdx + 1}"
            else -> "~"
        }
        val brandColor = if (isFallbackMode) ScarletPalette.AMBER_WARN else ScarletPalette.SCARLET_BRIGHT
        val bs = sb.length
        sb.append(brand)
        sb.setSpan(ForegroundColorSpan(brandColor), bs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), bs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val cs = sb.length
        sb.append(":")
        sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), cs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val ps = sb.length
        sb.append(path)
        sb.setSpan(ForegroundColorSpan(ScarletPalette.EMERALD_OK), ps, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), ps, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        if (isFallbackMode) {
            val fs = sb.length
            sb.append(" [FB]")
            sb.setSpan(ForegroundColorSpan(ScarletPalette.AMBER_WARN), fs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), fs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        telemetryLeft.text = sb
    }

    fun updateTelemetry(
        timeText: String,
        batteryPct: Int,
        charging: Boolean,
        net: String,
        speed: String,
        audioBadge: String,
        ringerBadge: String,
        hotspotOn: Boolean = false,
        wiredOn: Boolean = false
    ) {
        currentTime = timeText
        val sb = SpannableStringBuilder()
        fun addSeg(text: String, color: Int, bold: Boolean = false) {
            if (sb.isNotEmpty()) {
                val sepS = sb.length
                sb.append(" · ")
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), sepS, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val s = sb.length
            sb.append(text)
            sb.setSpan(ForegroundColorSpan(color), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val batColor = when {
            charging -> ScarletPalette.EMERALD_OK
            batteryPct in 1..15 -> ScarletPalette.TEXT_ERR
            else -> ScarletPalette.TEXT_BODY
        }
        addSeg(if (charging) "⚡$batteryPct%" else "$batteryPct%", batColor, bold = charging || batteryPct in 1..15)
        val netColor = if (net == "OFF") ScarletPalette.TEXT_ERR else ScarletPalette.EMERALD_OK
        addSeg(if (speed.isNotEmpty()) "$net $speed" else net, netColor, bold = (net == "OFF"))
        if (hotspotOn) addSeg("AP", ScarletPalette.AMBER_WARN, bold = true)
        when (audioBadge) {
            "BT+" -> addSeg("BT+", ScarletPalette.AMBER_WARN, bold = true)
            "BT" -> addSeg("BT", ScarletPalette.TEXT_MUTED)
            "HP" -> addSeg("HP", ScarletPalette.AMBER_WARN)
        }
        if (wiredOn && audioBadge != "HP") addSeg("HP", ScarletPalette.AMBER_WARN)
        if (ringerBadge.isNotEmpty()) addSeg(ringerBadge, ScarletPalette.AMBER_WARN)
        addSeg(timeText, ScarletPalette.TEXT_MUTED)
        telemetryRight.text = sb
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
        // NEVER hide scrollView — active prompt & cursor live inside it!
        // Zen mode only trims older scrollback history inside renderScrollback().
        scrollView.visibility = View.VISIBLE
        renderScrollback(forceScrollBottom = true)
    }

    fun setPrismBgEnabled(enabled: Boolean) {
        prismBgEnabled = enabled
        prismBgView.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun refreshHintLine() {
        rebuildBottomBar()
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
    fun appendDiagnostic(richLines: List<RichLine>) {
        appendRichLines(richLines, persist = false, scrollToTopOfBlock = false)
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

    fun handleHardwareEnter() {
        val cmd = currentInput.toString()
        currentInput.clear()
        cursorIndex = 0
        clearPreviewImmediate()
        onSubmitCommand(cmd)
        renderPrompt()
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    fun handleHardwareBackspace() {
        if (cursorIndex > 0) {
            currentInput.deleteCharAt(cursorIndex - 1)
            cursorIndex--
            renderPrompt()
            schedulePreview()
        }
    }

    fun handleHardwareText(text: String) {
        if (text.isEmpty()) return
        currentInput.insert(cursorIndex, text)
        cursorIndex += text.length
        renderPrompt()
        schedulePreview()
        scrollToBottomIfAway()
    }

    fun handleHardwareSpecial(code: String) {
        when (code) {
            "LEFT" -> if (cursorIndex > 0) { cursorIndex--; renderPrompt() }
            "RIGHT" -> if (cursorIndex < currentInput.length) { cursorIndex++; renderPrompt() }
            "UP" -> onHistoryUp()?.let {
                currentInput.clear(); currentInput.append(it)
                cursorIndex = currentInput.length
                renderPrompt(); schedulePreview()
            }
            "DOWN" -> {
                val next = onHistoryDown()
                currentInput.clear()
                if (next != null) currentInput.append(next)
                cursorIndex = currentInput.length
                renderPrompt(); schedulePreview()
            }
            "ESC", "CTRL+c" -> {
                currentInput.clear(); cursorIndex = 0
                onResetInteraction(); clearPreviewImmediate(); renderPrompt()
            }
            "CTRL+l" -> { onResetInteraction(); clearLog() }
            "CTRL+t" -> onSessionShortcut("new")
            "CTRL+w" -> onSessionShortcut("close")
            "CTRL+n" -> onSessionShortcut("next")
            "CTRL+d" -> onOpenConfig()
            "TAB" -> handleTabComplete()
        }
    }

    /** Returns safe copyable text from scrollback (NEVER returns non-persistent sensitive lines!). */
    fun getCopyableOutput(mode: String): Pair<String, String>? {
        val m = mode.trim().lowercase(java.util.Locale.ROOT)
        if (m == "cmd") {
            val lastCmd = lines.lastOrNull { it.isCmd && it.persist && it.text.isNotBlank() } ?: return null
            return lastCmd.text to "last command"
        }
        val n = m.toIntOrNull()
        if (n != null && n >= 1) {
            val outputs = lines.filter { !it.isCmd && it.persist && it.text.isNotBlank() }
            val idx = outputs.size - n
            if (idx !in outputs.indices) return null
            return outputs[idx].text to "output line #$n from bottom"
        }
        // Default: "last" contiguous non-sensitive output block
        var end = lines.lastIndex
        while (end >= 0 && (lines[end].isCmd || !lines[end].persist || lines[end].text.isBlank())) {
            // Stop before walking past a sensitive block so `copy` never grabs an older secret's neighbor!
            if (!lines[end].isCmd && !lines[end].persist) return null
            end--
        }
        if (end < 0) return null
        var start = end
        while (start > 0 && !lines[start - 1].isCmd && lines[start - 1].persist) {
            start--
        }
        val block = lines.subList(start, end + 1).joinToString("\n") { it.text }.trim()
        if (block.isEmpty()) return null
        return block to "last output block"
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
        SpanRole.PICKER -> ScarletPalette.SCARLET_BRIGHT
        SpanRole.CMD -> ScarletPalette.TEXT_MAIN
        SpanRole.ARGS -> ScarletPalette.AMBER_WARN
        SpanRole.ALIAS -> ScarletPalette.TEXT_DIM
        SpanRole.SUMMARY -> ScarletPalette.TEXT_BODY
        SpanRole.EXAMPLE -> ScarletPalette.TEXT_MUTED
        SpanRole.BADGE_GATED -> ScarletPalette.TEXT_ERR
        SpanRole.BADGE_WARN -> ScarletPalette.AMBER_WARN
        SpanRole.BADGE_OK -> ScarletPalette.EMERALD_OK
    }

    private fun renderScrollback(forceScrollBottom: Boolean) {
        refreshWelcomeVisibility()
        if (lines.isEmpty()) {
            scrollbackView.text = ""
            scrollbackView.visibility = View.GONE
            return
        }
        scrollbackView.visibility = View.VISIBLE
        val promptLabel = formatPromptLabel()
        val sb = SpannableStringBuilder()
        var seenAnyLine = false
        val visibleLines = if (zenMode && lines.size > 4) {
            val zStart = sb.length
            sb.append("[zen: older history hidden]\n")
            sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), zStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            lines.takeLast(4)
        } else {
            lines
        }
        for (entry in visibleLines) {
            if (entry.isCmd) {
                if (seenAnyLine) sb.append('\n')
                val pStart = sb.length
                sb.append(promptLabel)
                sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), pStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val cStart = sb.length
                sb.append(entry.text)
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), cStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), cStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                if (showCmdTimestamps && entry.time.isNotBlank()) {
                    val tStart = sb.length
                    sb.append("   ${entry.time}")
                    sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), tStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append('\n')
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
                val txt = entry.text
                val oStart = sb.length
                val tagEnd = when {
                    txt.startsWith("[ok]") -> 4
                    txt.startsWith("[err]") -> 5
                    txt.startsWith("[warn]") -> 6
                    txt.startsWith("[update]") -> 8
                    txt.startsWith("[confirm]") -> 9
                    txt.startsWith("[?]") -> 3
                    else -> 0
                }
                if (tagEnd > 0) {
                    val tagColor = when {
                        txt.startsWith("[ok]") -> ScarletPalette.EMERALD_OK
                        txt.startsWith("[err]") -> ScarletPalette.TEXT_ERR
                        else -> ScarletPalette.AMBER_WARN
                    }
                    sb.append(txt.substring(0, tagEnd))
                    sb.setSpan(ForegroundColorSpan(tagColor), oStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(StyleSpan(Typeface.BOLD), oStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val bodyStart = sb.length
                    sb.append(txt.substring(tagEnd)).append('\n')
                    val bodyColor = if (txt.startsWith("[update]")) ScarletPalette.AMBER_WARN else ScarletPalette.TEXT_BODY
                    sb.setSpan(ForegroundColorSpan(bodyColor), bodyStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else {
                    val trimmedLead = txt.trimStart()
                    val isPicker = trimmedLead.length >= 4 && trimmedLead[0] == '[' && trimmedLead[1] in '1'..'9' && trimmedLead[2] == ']'
                    if (isPicker) {
                        val leadSpaces = txt.length - trimmedLead.length
                        sb.append(txt.substring(0, leadSpaces))
                        val bStart = sb.length
                        sb.append(trimmedLead.substring(0, 3))
                        sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), bStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(StyleSpan(Typeface.BOLD), bStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        val rStart = sb.length
                        sb.append(trimmedLead.substring(3)).append('\n')
                        sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_MAIN), rStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else {
                        sb.append(txt).append('\n')
                        sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_BODY), oStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            seenAnyLine = true
        }
        scrollbackView.text = sb
        if (forceScrollBottom) {
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun renderPrompt() {
        val promptLabel = formatPromptLabel()
        val sb = promptSb
        sb.clear()
        sb.clearSpans()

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
        } else if (previewEnabled && safeIdx == currentInput.length && ghostText.isNotEmpty() && !isSensitiveInput(currentInput.toString().trim().lowercase(java.util.Locale.ROOT))) {
            val gs = sb.length
            sb.append(ghostText)
            sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        promptView.text = sb
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
