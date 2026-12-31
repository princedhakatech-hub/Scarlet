package dev.scarlet.shell

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var prefs: ScarletPrefs
    private lateinit var actions: SystemActions
    private lateinit var notes: ScarletNotes
    private lateinit var root: FrameLayout
    private lateinit var lockView: LockScreenView
    private lateinit var terminalView: TerminalView
    private lateinit var configView: ScarletConfigView
    private lateinit var editorView: ScarletEditorView
    private lateinit var onboardingView: ScarletOnboardingView
    private lateinit var dashboardView: ScarletDashboardView
    private lateinit var drawerView: ScarletDrawerView

    private val handler = Handler(Looper.getMainLooper())
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)

    private var history = mutableListOf<String>()
    private var historyCursor = -1
    private var pendingMatches: List<InstalledApp> = emptyList()
    private var pendingMode: String = "open"
    private val sessions = mutableListOf(TerminalView.SessionState())
    private var activeSessionIdx = 0

    @Volatile private var updateRunning = false
    @Volatile private var destroyedFlag = false
    private var backCallback: OnBackInvokedCallback? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && prefs.relockPolicy == "screen") {
                prefs.isLocked = true
            }
        }
    }

    private val blinkTask = object : Runnable {
        override fun run() {
            if (prefs.isLocked) lockView.toggleCursorBlink()
            else if (terminalView.visibility == View.VISIBLE) terminalView.toggleCursorBlink()
            handler.postDelayed(this, 530L)
        }
    }

    private val telemetryTask = object : Runnable {
        override fun run() {
            refreshTelemetry()
            handler.postDelayed(this, 15_000L)
        }
    }

    private val hudTicker = object : Runnable {
        override fun run() {
            refreshHudBanner()
            if (prefs.timerEndEpochMs > System.currentTimeMillis()) {
                handler.postDelayed(this, 1_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        @Suppress("DEPRECATION")
        window.statusBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.BLACK
        window.decorView.setBackgroundColor(Color.BLACK)

        prefs = ScarletPrefs(this)
        ScarletPalette.applyTheme(prefs.themeId)
        actions = SystemActions(this)
        notes = ScarletNotes(this)
        ScarletUpdater.cleanupUpdateCache(this, prefs)
        history = prefs.loadHistory()
        historyCursor = history.size

        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenOffReceiver, filter)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback { handleOverlayBack() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
        }

        root = FrameLayout(this).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }

        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
                @Suppress("DEPRECATION")
                insets.consumeSystemWindowInsets()
            }
        }

        lockView = LockScreenView(
            context = this,
            onUnlock = { unlockToShell() },
            onQuickPhone = { actions.launchDialer() },
            onQuickCamera = { actions.launchCamera() },
            onStatusTripleTap = { actions.openHomeSettings() }
        )

        terminalView = TerminalView(
            context = this,
            onSubmitCommand = { raw -> executeCommand(raw) },
            onStatusTripleTap = {
                if (!actions.openHomeSettings()) {
                    terminalView.appendOutput("[err] home picker unavailable")
                }
            },
            onHistoryUp = { stepHistoryUp() },
            onHistoryDown = { stepHistoryDown() },
            onAppCompletions = { prefix -> actions.findAppCompletions(prefix) },
            onResetInteraction = {
                clearPendingMatches()
                historyCursor = history.size
            },
            onOpenDrawer = { openDrawer() },
            onSessionShortcut = { action -> handleTabCommand(action) }
        )

        configView = ScarletConfigView(
            context = this,
            prefs = prefs,
            actions = actions,
            onSettingsChanged = { applyPreferences() },
            onExportJson = { json -> terminalView.appendOutput("config export:\n$json") },
            onOpenSetup = { showOnboarding() },
            onClose = { closeOverlays() }
        ).apply { visibility = View.GONE }

        editorView = ScarletEditorView(
            context = this,
            notes = notes,
            onSaved = { name -> terminalView.appendOutput("[ok] saved note: $name") },
            onClose = { closeOverlays() }
        ).apply { visibility = View.GONE }

        onboardingView = ScarletOnboardingView(
            context = this,
            prefs = prefs,
            actions = actions,
            onFinish = { closeOverlays() }
        ).apply { visibility = View.GONE }

        dashboardView = ScarletDashboardView(
            context = this,
            prefs = prefs,
            actions = actions,
            notes = notes,
            sessionCountProvider = { sessions.size },
            onClose = { closeOverlays() }
        ).apply { visibility = View.GONE }

        drawerView = ScarletDrawerView(
            context = this,
            actions = actions,
            notes = notes,
            onSelectSession = { idx -> switchToSession(idx) },
            onNewSession = { handleTabCommand("new") },
            onOpenNote = { name -> openEditor(name) },
            onOpenConfig = { openConfig() },
            onOpenStats = { openDashboard() },
            onOpenSetup = { showOnboarding() },
            onLockNow = { engageLock() },
            onDismiss = { drawerView.visibility = View.GONE }
        ).apply { visibility = View.GONE }

        val full = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        )
        root.addView(terminalView, full)
        root.addView(configView, full)
        root.addView(editorView, full)
        root.addView(onboardingView, full)
        root.addView(dashboardView, full)
        root.addView(drawerView, full)
        root.addView(lockView, full)

        setContentView(root)
        applyPreferences()

        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.3"
        val coreInfo = if (ScarletNative.isNativeReady) {
            "${ScarletNative.coreVersion} (native)"
        } else {
            "fallback (${ScarletNative.loadError ?: "unavailable"})"
        }
        terminalView.appendOutput("SCARLET v$verName ready  [$coreInfo]")
        if (!ScarletNative.isNativeReady) {
            terminalView.appendOutput("[warn] blood core inactive — running safe kotlin fallback")
        }
        val prevVer = prefs.lastInstalledVersion
        if (prevVer.isNotEmpty() && prevVer != verName) {
            terminalView.appendOutput("[ok] updated v$prevVer -> v$verName")
        }
        prefs.lastInstalledVersion = verName
        terminalView.appendOutput("type `help` or `config` • swipe left-edge for drawer")

        if (prefs.isLocked) {
            showLockScreen()
        } else {
            lockView.visibility = View.GONE
            terminalView.visibility = View.VISIBLE
            if (!prefs.onboardingDone) showOnboarding()
        }

        refreshTelemetry()
        refreshHudBanner()
    }

    private fun applyPreferences() {
        ScarletPalette.applyTheme(prefs.themeId)
        terminalView.setKeyboardMode(prefs.keyboardMode == "code")
        terminalView.setFallbackBadge(!ScarletNative.isNativeReady)
        terminalView.setPreviewEnabled(prefs.previewBarEnabled)
        terminalView.setZenMode(prefs.zenMode)
        terminalView.imeView.hapticsEnabled = prefs.hapticsEnabled
        terminalView.applyThemeAndFont(prefs.fontScale)
        lockView.setHapticsEnabled(prefs.hapticsEnabled)
        lockView.applyTheme()
        editorView.applyTheme()
        terminalView.updateTabStrip(sessions.size, activeSessionIdx)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        clearPendingMatches()
        if (prefs.isLocked) {
            showLockScreen()
        } else {
            closeOverlays()
        }
        refreshTelemetry()
    }

    override fun onResume() {
        super.onResume()
        actions.registerCallbacks()
        actions.refreshApps()
        maybeAutoRelockByTimeout()
        if (onboardingView.visibility == View.VISIBLE) onboardingView.refresh()
        if (dashboardView.visibility == View.VISIBLE) dashboardView.refresh()
        if (prefs.isLocked && lockView.visibility != View.VISIBLE) {
            showLockScreen()
        }
        refreshTelemetry()
        refreshHudBanner()
        handler.post(blinkTask)
        handler.post(telemetryTask)
        if (prefs.timerEndEpochMs > System.currentTimeMillis()) handler.post(hudTicker)
    }

    override fun onPause() {
        actions.unregisterCallbacks()
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        handler.removeCallbacks(hudTicker)
        super.onPause()
    }

    override fun onDestroy() {
        destroyedFlag = true
        actions.unregisterCallbacks()
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        handler.removeCallbacks(hudTicker)
        runCatching { unregisterReceiver(screenOffReceiver) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
        }
        super.onDestroy()
    }

    /** Termux-style hardware Volume Down = one-shot CTRL (yields to media volume when playing audio!). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!prefs.isLocked && prefs.volCtrlEnabled && keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am?.isMusicActive != true && terminalView.visibility == View.VISIBLE) {
                terminalView.imeView.armCtrlOneShot()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleOverlayBack() {
        if (!prefs.isLocked && hasOpenOverlay()) {
            closeOverlays()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleOverlayBack()
    }

    private fun hasOpenOverlay(): Boolean =
        drawerView.visibility == View.VISIBLE ||
            configView.visibility == View.VISIBLE ||
            editorView.visibility == View.VISIBLE ||
            onboardingView.visibility == View.VISIBLE ||
            dashboardView.visibility == View.VISIBLE

    private fun closeOverlays() {
        drawerView.visibility = View.GONE
        configView.visibility = View.GONE
        editorView.visibility = View.GONE
        onboardingView.visibility = View.GONE
        dashboardView.visibility = View.GONE
        if (!prefs.isLocked) terminalView.visibility = View.VISIBLE
    }

    private fun openConfig() {
        closeOverlays()
        configView.rebuild()
        configView.visibility = View.VISIBLE
    }

    private fun openEditor(name: String) {
        closeOverlays()
        editorView.openFile(name)
        editorView.visibility = View.VISIBLE
    }

    private fun showOnboarding() {
        closeOverlays()
        onboardingView.refresh()
        onboardingView.visibility = View.VISIBLE
    }

    private fun openDashboard() {
        closeOverlays()
        dashboardView.refresh()
        dashboardView.visibility = View.VISIBLE
    }

    private fun openDrawer() {
        if (prefs.isLocked) return
        drawerView.populate(sessions.size, activeSessionIdx)
        drawerView.visibility = View.VISIBLE
    }

    private fun maybeAutoRelockByTimeout() {
        if (prefs.isLocked) return
        val timeoutMs = when (prefs.relockPolicy) {
            "5m" -> 5L * 60_000L
            "15m" -> 15L * 60_000L
            "30m" -> 30L * 60_000L
            else -> return
        }
        val last = prefs.lastUnlockEpochMs
        if (last > 0L && (System.currentTimeMillis() - last) >= timeoutMs) {
            engageLock()
        }
    }

    private fun showLockScreen() {
        closeOverlays()
        clearPendingMatches()
        lockView.setChallenge(prefs.getOrCreateChallenge())
        lockView.visibility = View.VISIBLE
        terminalView.visibility = View.GONE
    }

    private fun refreshTelemetry() {
        val t = clockFmt.format(Date())
        val bat = actions.batteryPercent()
        val net = actions.networkLabel()
        val ram = actions.freeRamGb()
        lockView.updateStatus(t, bat)
        terminalView.updateTelemetry(t, bat, net, ram)
    }

    private fun refreshHudBanner() {
        val timerEnd = prefs.timerEndEpochMs
        val now = System.currentTimeMillis()
        val parts = mutableListOf<String>()
        if (timerEnd > now) {
            val remSec = (timerEnd - now) / 1000L
            parts.add(String.format(Locale.US, "TIMER %02d:%02d", remSec / 60L, remSec % 60L))
        } else if (timerEnd > 0L) {
            prefs.timerEndEpochMs = 0L
            terminalView.appendOutput("[ok] timer complete!")
        }
        val note = prefs.pinnedHudText
        if (note.isNotBlank()) parts.add(note)
        terminalView.updateHudBanner(if (parts.isEmpty()) null else parts.joinToString("  |  "))
    }

    private fun unlockToShell() {
        prefs.isLocked = false
        prefs.lastUnlockEpochMs = System.currentTimeMillis()
        prefs.unlockCount = prefs.unlockCount + 1
        prefs.regenerateChallenge()
        terminalView.alpha = if (ScarletPalette.animationsEnabled(this)) 0f else 1f
        lockView.visibility = View.GONE
        terminalView.visibility = View.VISIBLE
        if (ScarletPalette.animationsEnabled(this)) {
            terminalView.animate().alpha(1f).setDuration(120L).start()
        }
        terminalView.appendOutput("[ok] unlocked (#${prefs.unlockCount})")
        if (!prefs.onboardingDone) showOnboarding()
    }

    private fun engageLock() {
        closeOverlays()
        clearPendingMatches()
        prefs.isLocked = true
        lockView.setChallenge(prefs.getOrCreateChallenge())
        lockView.alpha = if (ScarletPalette.animationsEnabled(this)) 0f else 1f
        terminalView.visibility = View.GONE
        lockView.visibility = View.VISIBLE
        if (ScarletPalette.animationsEnabled(this)) {
            lockView.animate().alpha(1f).setDuration(120L).start()
        }
    }

    private fun switchToSession(targetIdx: Int) {
        if (targetIdx !in sessions.indices || targetIdx == activeSessionIdx) return
        sessions[activeSessionIdx] = terminalView.exportSession()
        activeSessionIdx = targetIdx
        terminalView.loadSession(sessions[activeSessionIdx])
        terminalView.updateTabStrip(sessions.size, activeSessionIdx)
    }

    private fun handleTabCommand(arg: String) {
        when (arg) {
            "new" -> {
                if (sessions.size >= 5) {
                    terminalView.appendOutput("[warn] max 5 sessions open")
                    return
                }
                sessions[activeSessionIdx] = terminalView.exportSession()
                val fresh = TerminalView.SessionState()
                sessions.add(fresh)
                activeSessionIdx = sessions.lastIndex
                terminalView.loadSession(fresh)
                terminalView.updateTabStrip(sessions.size, activeSessionIdx)
                terminalView.appendOutput("[ok] session ${activeSessionIdx + 1} opened")
            }
            "next" -> {
                if (sessions.size < 2) {
                    terminalView.appendOutput("only 1 session open (run `tab new`)")
                } else {
                    switchToSession((activeSessionIdx + 1) % sessions.size)
                }
            }
            "close" -> {
                if (sessions.size <= 1) {
                    terminalView.appendOutput("[warn] cannot close last session")
                } else {
                    sessions.removeAt(activeSessionIdx)
                    activeSessionIdx = activeSessionIdx.coerceAtMost(sessions.lastIndex)
                    terminalView.loadSession(sessions[activeSessionIdx])
                    terminalView.updateTabStrip(sessions.size, activeSessionIdx)
                    terminalView.appendOutput("[ok] switched to session ${activeSessionIdx + 1}")
                }
            }
            "list" -> {
                val desc = sessions.indices.joinToString("  ") {
                    if (it == activeSessionIdx) "[${it + 1}*]" else "[${it + 1}]"
                }
                terminalView.appendOutput("sessions: $desc  (tab new|next|close|<1..5>)")
            }
            else -> {
                val idx = (arg.toIntOrNull() ?: 0) - 1
                if (idx in sessions.indices) switchToSession(idx)
                else terminalView.appendOutput("[err] no session #${arg} (open: ${sessions.size})")
            }
        }
    }

    private fun clearPendingMatches() {
        if (pendingMatches.isNotEmpty()) {
            pendingMatches = emptyList()
            terminalView.setContextHint(null)
        }
    }

    private fun handleOpenResult(result: OpenResult, mode: String) {
        when (result) {
            is OpenResult.Launched -> {
                clearPendingMatches()
                terminalView.appendOutput("launching ${result.label}...")
            }
            is OpenResult.Multiple -> {
                pendingMatches = result.matches
                pendingMode = mode
                val sb = StringBuilder("multiple matches:\n")
                result.matches.forEachIndexed { idx, app -> sb.append("  [${idx + 1}] ${app.label}\n") }
                terminalView.appendOutput(sb.toString().trimEnd())
                terminalView.setContextHint("pick [1-${result.matches.size}] or ESC to cancel")
            }
            is OpenResult.NotFound -> {
                clearPendingMatches()
                terminalView.appendOutput("[err] app not found: ${result.query}")
            }
            is OpenResult.Error -> {
                clearPendingMatches()
                terminalView.appendOutput("[err] ${result.message}")
            }
        }
    }

    private fun executeCommand(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return

        terminalView.appendCommand(trimmed)
        if (history.isEmpty() || history.last() != trimmed) {
            history.add(trimmed)
            if (history.size > 40) history.removeAt(0)
            prefs.saveHistory(history)
        }
        historyCursor = history.size

        val res = ScarletNative.route(trimmed)
        if (res.action != ScarletNative.ACTION_PICK_INDEX) clearPendingMatches()

        when (res.action) {
            ScarletNative.ACTION_CAMERA -> {
                if (actions.launchCamera()) terminalView.appendOutput(res.message)
                else terminalView.appendOutput("[err] camera unavailable")
            }
            ScarletNative.ACTION_DIALER -> {
                if (actions.launchDialer()) terminalView.appendOutput(res.message)
                else terminalView.appendOutput("[err] dialer unavailable")
            }
            ScarletNative.ACTION_TORCH_ON -> terminalView.appendOutput(actions.setTorch(true))
            ScarletNative.ACTION_TORCH_OFF -> terminalView.appendOutput(actions.setTorch(false))
            ScarletNative.ACTION_TORCH_TOGGLE -> terminalView.appendOutput(actions.toggleTorch())
            ScarletNative.ACTION_LOCK -> engageLock()
            ScarletNative.ACTION_CLEAR -> {
                historyCursor = history.size
                terminalView.clearLog()
            }
            ScarletNative.ACTION_OPEN_APP -> handleOpenResult(actions.openApp(res.message), "open")
            ScarletNative.ACTION_APP_INFO -> handleOpenResult(actions.openAppInfo(res.message), "info")
            ScarletNative.ACTION_PICK_INDEX -> {
                val idx = (res.message.toIntOrNull() ?: 0) - 1
                if (pendingMatches.isEmpty() || idx !in pendingMatches.indices) {
                    terminalView.appendOutput("[warn] no pending choice #${res.message} (run `open <query>` first)")
                } else {
                    val chosen = pendingMatches[idx]
                    val mode = pendingMode
                    clearPendingMatches()
                    val outcome = if (mode == "info") actions.openAppInfo(chosen.packageName) else actions.launchApp(chosen)
                    handleOpenResult(outcome, mode)
                }
            }
            ScarletNative.ACTION_UPDATE -> {
                val mode = res.message
                startInAppUpdate(checkOnly = (mode == "check" || mode == "fresh"), bypassCache = (mode == "fresh"))
            }
            ScarletNative.ACTION_APPS -> terminalView.appendOutput(actions.formatAppsList(res.message.takeIf { it.isNotEmpty() }))
            ScarletNative.ACTION_SETTINGS -> {
                if (actions.openSettings()) terminalView.appendOutput("opening device settings...")
                else terminalView.appendOutput("[err] device settings unavailable")
            }
            ScarletNative.ACTION_SETTINGS_PANEL -> {
                val panel = res.message
                if (actions.openSettingsPanel(panel)) terminalView.appendOutput("opening $panel panel...")
                else terminalView.appendOutput("[err] $panel panel unavailable")
            }
            ScarletNative.ACTION_HOME_SETTINGS -> {
                if (actions.openHomeSettings()) terminalView.appendOutput("opening default home picker...")
                else terminalView.appendOutput("[err] home picker unavailable")
            }
            ScarletNative.ACTION_IME_SETTINGS -> {
                if (actions.openImeSettings()) terminalView.appendOutput("enable 'Scarlet Hacker Keyboard' in settings")
                else terminalView.appendOutput("[err] keyboard settings unavailable")
            }
            ScarletNative.ACTION_KB_MODE -> {
                val codeMode = res.message == "code"
                prefs.keyboardMode = if (codeMode) "code" else "shell"
                terminalView.setKeyboardMode(codeMode)
                terminalView.appendOutput("[ok] keyboard = ${prefs.keyboardMode} row")
            }
            ScarletNative.ACTION_LOCKLEN -> {
                val n = res.message.toIntOrNull()
                if (n != null && n in 12..64) {
                    prefs.challengeLength = n
                    prefs.regenerateChallenge()
                    terminalView.appendOutput("[ok] lock challenge length = $n chars")
                } else terminalView.appendOutput("[err] usage: locklen <12..64>")
            }
            ScarletNative.ACTION_RELOCK -> {
                if (res.message == "status") {
                    terminalView.appendOutput("relock policy: ${prefs.relockPolicy} (usage: relock screen|5m|15m|30m|off)")
                } else {
                    prefs.relockPolicy = res.message
                    terminalView.appendOutput("[ok] relock policy = ${res.message}")
                }
            }
            ScarletNative.ACTION_DIAG -> runDiagnostics()
            ScarletNative.ACTION_CONFIG -> openConfig()
            ScarletNative.ACTION_TAB -> handleTabCommand(res.message)
            ScarletNative.ACTION_THEME -> {
                if (res.message == "list") {
                    terminalView.appendOutput("themes: blood | crimson | ember | sunlight | hud  (current: ${prefs.themeId})")
                } else {
                    prefs.themeId = res.message
                    applyPreferences()
                    terminalView.appendOutput("[ok] theme = ${res.message}")
                }
            }
            ScarletNative.ACTION_NOTE -> {
                if (res.message == "list") {
                    val list = notes.listNotes()
                    terminalView.appendOutput(if (list.isEmpty()) "no saved notes (run `note <name>`)" else "notes: ${list.joinToString("  ")}")
                } else openEditor(res.message)
            }
            ScarletNative.ACTION_CALC -> {
                val value = ScarletCalc.evaluate(res.message)
                if (value != null) terminalView.appendOutput("= $value")
                else terminalView.appendOutput("[err] invalid expression: ${res.message}")
            }
            ScarletNative.ACTION_HUD -> {
                val p = res.message
                val mins = p.toIntOrNull()
                when {
                    p == "clear" -> {
                        prefs.pinnedHudText = ""
                        prefs.timerEndEpochMs = 0L
                        handler.removeCallbacks(hudTicker)
                        refreshHudBanner()
                        terminalView.appendOutput("[ok] hud cleared")
                    }
                    p == "status" -> {
                        val txt = prefs.pinnedHudText.ifBlank { "(empty)" }
                        terminalView.appendOutput("hud: $txt  (usage: hud <text>|clear  |  timer <min>)")
                    }
                    mins != null && mins in 1..180 -> {
                        prefs.timerEndEpochMs = System.currentTimeMillis() + mins * 60_000L
                        handler.removeCallbacks(hudTicker)
                        handler.post(hudTicker)
                        terminalView.appendOutput("[ok] timer set: ${mins}m")
                    }
                    else -> {
                        prefs.pinnedHudText = p
                        refreshHudBanner()
                        terminalView.appendOutput("[ok] hud pinned")
                    }
                }
            }
            ScarletNative.ACTION_SETUP -> showOnboarding()
            ScarletNative.ACTION_STATS -> openDashboard()
            ScarletNative.ACTION_DRAWER -> openDrawer()
            ScarletNative.ACTION_TEXT -> {
                if (trimmed.equals("sysinfo", true) || trimmed.equals("si", true)) {
                    terminalView.appendOutput(actions.sysInfoLines(prefs))
                } else if (trimmed == "?" || trimmed.equals("help", true)) {
                    terminalView.appendOutput(
                        "apps:   camera | dialer | open <app> | info <app> | apps [filter]\n" +
                            "hw:     torch [on|off] | wifi | bt | data | dnd | display | sound\n" +
                            "deck:   config | tab new|next|close | theme <name> | note [name] | = <expr>\n" +
                            "hud:    hud <text|clear> | timer <min> | drawer | setup | stats | diag\n" +
                            "system: lock | locklen <12..64> | relock | kb | settings [home] | update"
                    )
                } else terminalView.appendOutput(res.message)
            }
            else -> terminalView.appendOutput("[err] ${res.message}")
        }

        terminalView.setFallbackBadge(!ScarletNative.isNativeReady)
    }

    private fun runDiagnostics() {
        val pkg = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val ver = pkg?.versionName ?: "?"
        val code = pkg?.longVersionCode ?: 0L
        val certPrefix = actions.appCertSha256().take(16)
        terminalView.appendOutput(ScarletNative.selfTest())
        terminalView.appendOutput(
            "  app    v$ver (code $code)  /  cert  $certPrefix...\n" +
                "  apps   ${actions.indexedAppCount()}  /  sessions ${sessions.size}  /  notes ${notes.count()}\n" +
                "  unlock ${prefs.unlockCount}  /  relock ${prefs.relockPolicy}  /  theme ${prefs.themeId}\n" +
                "  trap   ${ScarletNative.lastTrapSummary ?: "none"}"
        )
    }

    private fun startInAppUpdate(checkOnly: Boolean, bypassCache: Boolean) {
        if (updateRunning) {
            terminalView.appendOutput("[err] update already running...")
            return
        }
        updateRunning = true
        terminalView.appendOutput(if (bypassCache) "checking github releases (fresh)..." else "checking github releases...")
        val appCtx = applicationContext
        Thread {
            try {
                val outcome = ScarletUpdater.checkAndUpdate(
                    context = appCtx,
                    prefs = prefs,
                    checkOnly = checkOnly,
                    bypassCache = bypassCache,
                    isCancelled = { destroyedFlag },
                    onLog = { line ->
                        runOnUiThread {
                            if (destroyedFlag) return@runOnUiThread
                            if (line.startsWith("downloading [")) terminalView.replaceLastOutputLine(line)
                            else terminalView.appendOutput(line)
                        }
                    }
                )
                if (outcome is ScarletUpdater.Result.Failed) {
                    runOnUiThread { if (!destroyedFlag) terminalView.appendOutput("[err] ${outcome.reason}") }
                }
            } finally {
                updateRunning = false
            }
        }.start()
    }

    private fun stepHistoryUp(): String? {
        if (history.isEmpty()) return null
        if (historyCursor > 0) historyCursor--
        return history.getOrNull(historyCursor)
    }

    private fun stepHistoryDown(): String? {
        if (history.isEmpty()) return null
        if (historyCursor < history.size) historyCursor++
        return if (historyCursor >= history.size) null else history[historyCursor]
    }
}
