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
    private lateinit var scripts: ScarletScripts
    private lateinit var root: FrameLayout
    private lateinit var lockView: LockScreenView
    private lateinit var terminalView: TerminalView
    private lateinit var configView: ScarletConfigView
    private lateinit var editorView: ScarletEditorView
    private lateinit var onboardingView: ScarletOnboardingView
    private lateinit var dashboardView: ScarletDashboardView
    private lateinit var drawerView: ScarletDrawerView
    private lateinit var qrView: ScarletQrOverlayView

    private val handler = Handler(Looper.getMainLooper())
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)

    private var history = mutableListOf<String>()
    private var historyCursor = -1
    private var pendingMatches: List<InstalledApp> = emptyList()
    private var pendingMode: String = "open"
    private var pendingShareText: String? = null
    private val sessions = mutableListOf(TerminalView.SessionState())
    private var activeSessionIdx = 0

    companion object {
        private const val REQ_EXPORT_BACKUP = 401
        private const val REQ_IMPORT_BACKUP = 402
        private const val MAX_CHAIN_DEPTH = 8
    }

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
        scripts = ScarletScripts(this)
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

        qrView = ScarletQrOverlayView(
            context = this,
            onClose = { closeOverlays() }
        ).apply { visibility = View.GONE }

        val full = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        )
        root.addView(terminalView, full)
        root.addView(configView, full)
        root.addView(editorView, full)
        root.addView(onboardingView, full)
        root.addView(dashboardView, full)
        root.addView(qrView, full)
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

        handleShareIntent(intent)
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
        handleShareIntent(intent)
        refreshTelemetry()
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        intent.action = Intent.ACTION_MAIN
        pendingShareText = shared
        pendingMatches = emptyList()
        pendingMode = "share"
        terminalView.appendOutput(
            "shared text: \"${shared.take(80)}\"\n" +
                "  [1] save note   [2] qr   [3] copy   [4] open url   [5] cancel"
        )
        terminalView.setContextHint("share: pick [1-5] or ESC to cancel")
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT_BACKUP -> {
                runCatching {
                    val json = ScarletBackup.buildJson(prefs, notes, scripts)
                    contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    terminalView.appendOutput("[ok] backup exported (${json.length}B — lock string excluded)")
                }.onFailure { t ->
                    terminalView.appendOutput("[err] export failed: ${t.message}")
                }
            }
            REQ_IMPORT_BACKUP -> {
                runCatching {
                    val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: throw IllegalStateException("empty stream")
                    val msg = ScarletBackup.restoreJson(json, prefs, notes, scripts)
                    applyPreferences()
                    terminalView.appendOutput(msg)
                }.onFailure { t ->
                    terminalView.appendOutput("[err] import failed: ${t.message}")
                }
            }
        }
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
            dashboardView.visibility == View.VISIBLE ||
            qrView.visibility == View.VISIBLE

    private fun closeOverlays() {
        drawerView.visibility = View.GONE
        configView.visibility = View.GONE
        editorView.visibility = View.GONE
        onboardingView.visibility = View.GONE
        dashboardView.visibility = View.GONE
        qrView.visibility = View.GONE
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
        if (pendingMatches.isNotEmpty() || pendingShareText != null) {
            pendingMatches = emptyList()
            pendingShareText = null
            pendingMode = "open"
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

    private fun splitChain(raw: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '"') {
                inQuotes = !inQuotes
                cur.append(c)
            } else if (!inQuotes && c == '&' && i + 1 < raw.length && raw[i + 1] == '&') {
                val part = cur.toString().trim()
                if (part.isNotEmpty()) out.add(part)
                cur.clear()
                i++
            } else {
                cur.append(c)
            }
            i++
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    private fun executeCommand(raw: String, depth: Int = 0) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        if (depth >= MAX_CHAIN_DEPTH) {
            terminalView.appendOutput("[err] max chain/alias depth ($MAX_CHAIN_DEPTH) reached")
            return
        }

        if (depth == 0) {
            terminalView.appendCommand(trimmed)
            if (history.isEmpty() || history.last() != trimmed) {
                history.add(trimmed)
                if (history.size > 40) history.removeAt(0)
                prefs.saveHistory(history)
            }
            historyCursor = history.size
        }

        // Feature #3: `cmd1 && cmd2` chaining (respecting quoted strings)
        val segments = splitChain(trimmed)
        if (segments.size > 1) {
            for (seg in segments.take(MAX_CHAIN_DEPTH)) {
                executeCommand(seg, depth + 1)
            }
            if (segments.size > MAX_CHAIN_DEPTH) {
                terminalView.appendOutput("[warn] truncated chain to $MAX_CHAIN_DEPTH steps")
            }
            return
        }

        // Expand saved aliases/macros safely (never recurse infinitely!)
        val firstWord = trimmed.split(Regex("\\s+"), limit = 2)[0]
        val restArgs = if (trimmed.length > firstWord.length) trimmed.substring(firstWord.length).trim() else ""
        val aliasTarget = prefs.getAliases()[firstWord]
        if (aliasTarget != null && !firstWord.equals("unalias", true)) {
            executeCommand(if (restArgs.isEmpty()) aliasTarget else "$aliasTarget $restArgs", depth + 1)
            return
        }
        val macroTarget = prefs.getMacros()[firstWord]
        if (macroTarget != null && restArgs.isEmpty() && !firstWord.equals("unmacro", true)) {
            executeCommand(macroTarget, depth + 1)
            return
        }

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
                val pickNum = res.message.toIntOrNull() ?: 0
                val idx = pickNum - 1
                val share = pendingShareText
                if (share != null) {
                    clearPendingMatches()
                    when (pickNum) {
                        1 -> {
                            val name = "shared_${System.currentTimeMillis() / 1000L}.txt"
                            if (notes.save(name, share)) terminalView.appendOutput("[ok] saved $name")
                            else terminalView.appendOutput("[err] save failed")
                        }
                        2 -> {
                            closeOverlays()
                            if (qrView.show(share)) qrView.visibility = View.VISIBLE
                            else terminalView.appendOutput("[err] text too long for QR (max 134B)")
                        }
                        3 -> {
                            if (actions.copyToClipboard(share)) terminalView.appendOutput("[ok] copied to clipboard")
                            else terminalView.appendOutput("[err] clipboard unavailable")
                        }
                        4 -> {
                            if (actions.openUrl(share)) terminalView.appendOutput("opening shared url...")
                            else terminalView.appendOutput("[err] not a valid http/https URL")
                        }
                        else -> terminalView.appendOutput("share cancelled")
                    }
                } else if (pendingMatches.isEmpty() || idx !in pendingMatches.indices) {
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
            ScarletNative.ACTION_ALIAS -> handleAliasCommand(trimmed, res.message)
            ScarletNative.ACTION_MACRO -> handleMacroCommand(trimmed, res.message)
            ScarletNative.ACTION_WEB -> {
                val parts = res.message.split(Regex("\\s+"), limit = 2)
                val engine = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
                val arg = parts.getOrNull(1).orEmpty()
                val ok = if (engine == "url") actions.openUrl(arg) else actions.openWebSearch(engine, arg)
                if (ok) terminalView.appendOutput("opening $engine: ${arg.take(60)}")
                else terminalView.appendOutput("[err] cannot open $engine target")
            }
            ScarletNative.ACTION_QR -> {
                closeOverlays()
                if (qrView.show(res.message)) qrView.visibility = View.VISIBLE
                else terminalView.appendOutput("[err] QR text must be 1..134 UTF-8 bytes")
            }
            ScarletNative.ACTION_BACKUP -> {
                if (res.message == "export") {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        putExtra(Intent.EXTRA_TITLE, "scarlet-backup.json")
                    }
                    runCatching { startActivityForResult(intent, REQ_EXPORT_BACKUP) }
                        .onFailure { terminalView.appendOutput("[err] file picker unavailable") }
                } else {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                    }
                    runCatching { startActivityForResult(intent, REQ_IMPORT_BACKUP) }
                        .onFailure { terminalView.appendOutput("[err] file picker unavailable") }
                }
            }
            ScarletNative.ACTION_SCRIPT -> handleScriptCommand(res.message)
            ScarletNative.ACTION_TEXT -> {
                if (trimmed.equals("sysinfo", true) || trimmed.equals("si", true)) {
                    terminalView.appendOutput(actions.sysInfoLines(prefs))
                } else if (trimmed == "?" || trimmed.equals("help", true)) {
                    terminalView.appendOutput(
                        "apps:   camera | dialer | open <app> | info <app> | apps [filter]\n" +
                            "hw:     torch [on|off] | wifi | bt | data | dnd | display | sound\n" +
                            "web:    g <q> | yt <q> | map <place> | url <link> | qr <text>\n" +
                            "shell:  alias | macro | && | script <op> | note [name] | = <expr>\n" +
                            "deck:   config | tab | theme | hud | timer | drawer | setup | stats | diag\n" +
                            "system: export | import | lock | locklen | relock | kb | settings | update"
                    )
                } else terminalView.appendOutput(res.message)
            }
            else -> terminalView.appendOutput("[err] ${res.message}")
        }

        terminalView.setFallbackBadge(!ScarletNative.isNativeReady)
    }

    private fun handleAliasCommand(fullCmd: String, arg: String) {
        val isUnalias = fullCmd.lowercase(Locale.ROOT).startsWith("unalias")
        val map = prefs.getAliases()
        if (isUnalias) {
            val k = arg.trim()
            if (map.remove(k) != null) {
                prefs.saveAliases(map)
                terminalView.appendOutput("[ok] removed alias '$k'")
            } else terminalView.appendOutput("[err] alias not found: $k")
            return
        }
        if (arg == "list" || arg.isBlank()) {
            if (map.isEmpty()) terminalView.appendOutput("no aliases (usage: alias c=\"camera\")")
            else terminalView.appendOutput(map.entries.joinToString("\n") { "  ${it.key} -> ${it.value}" })
            return
        }
        val eq = arg.indexOf('=')
        if (eq <= 0) {
            terminalView.appendOutput("[err] usage: alias <name>=\"<command>\"")
            return
        }
        val k = arg.substring(0, eq).trim()
        val v = arg.substring(eq + 1).trim().trim('"')
        if (k.isBlank() || v.isBlank()) {
            terminalView.appendOutput("[err] usage: alias <name>=\"<command>\"")
            return
        }
        map[k] = v
        prefs.saveAliases(map)
        terminalView.appendOutput("[ok] alias $k -> $v")
    }

    private fun handleMacroCommand(fullCmd: String, arg: String) {
        val isUnmacro = fullCmd.lowercase(Locale.ROOT).startsWith("unmacro")
        val map = prefs.getMacros()
        if (isUnmacro) {
            val k = arg.trim()
            if (map.remove(k) != null) {
                prefs.saveMacros(map)
                terminalView.appendOutput("[ok] removed macro '$k'")
            } else terminalView.appendOutput("[err] macro not found: $k")
            return
        }
        if (arg == "list" || arg.isBlank()) {
            if (map.isEmpty()) terminalView.appendOutput("no macros (usage: macro night \"torch off && lock\")")
            else terminalView.appendOutput(map.entries.joinToString("\n") { "  ${it.key} -> ${it.value}" })
            return
        }
        val parts = arg.split(Regex("\\s+"), limit = 2)
        val k = parts.getOrNull(0)?.trim().orEmpty()
        val v = parts.getOrNull(1)?.trim()?.trim('"').orEmpty()
        if (k.isBlank() || v.isBlank()) {
            terminalView.appendOutput("[err] usage: macro <name> \"<cmd1 && cmd2>\"")
            return
        }
        map[k] = v
        prefs.saveMacros(map)
        terminalView.appendOutput("[ok] macro $k -> $v")
    }

    private fun handleScriptCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"), limit = 2)
        val op = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val name = parts.getOrNull(1)?.trim().orEmpty()
        when (op) {
            "", "list", "ls" -> {
                val list = scripts.listScripts()
                terminalView.appendOutput(
                    if (list.isEmpty()) "no scripts (usage: script new <name>)"
                    else "scripts: ${list.joinToString("  ")}"
                )
            }
            "new" -> {
                if (name.isEmpty()) {
                    terminalView.appendOutput("[err] usage: script new <name>")
                    return
                }
                val file = scripts.createTemplate(name)
                closeOverlays()
                editorView.openCustom(file, scripts.read(file)) { fn, body -> scripts.save(fn, body) }
                editorView.visibility = View.VISIBLE
            }
            "edit" -> {
                if (name.isEmpty()) {
                    terminalView.appendOutput("[err] usage: script edit <name>")
                    return
                }
                val file = scripts.sanitizeName(name)
                closeOverlays()
                editorView.openCustom(file, scripts.read(file)) { fn, body -> scripts.save(fn, body) }
                editorView.visibility = View.VISIBLE
            }
            "run" -> {
                if (name.isEmpty()) {
                    terminalView.appendOutput("[err] usage: script run <name>")
                    return
                }
                val status = scripts.run(
                    name = name,
                    onEcho = { msg -> terminalView.appendOutput(msg) },
                    onCommand = { cmd -> executeCommand(cmd, depth = 1) }
                )
                terminalView.appendOutput(status)
            }
            "rm", "del" -> {
                if (scripts.remove(name)) terminalView.appendOutput("[ok] removed script: ${scripts.sanitizeName(name)}")
                else terminalView.appendOutput("[err] script not found: $name")
            }
            else -> terminalView.appendOutput("[err] usage: script new|list|edit|run|rm <name>")
        }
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
