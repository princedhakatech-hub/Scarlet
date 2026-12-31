package dev.scarlet.shell

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var root: FrameLayout
    private lateinit var lockView: LockScreenView
    private lateinit var terminalView: TerminalView

    private val handler = Handler(Looper.getMainLooper())
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)

    private var history = mutableListOf<String>()
    private var historyCursor = -1
    private var pendingMatches: List<InstalledApp> = emptyList()
    private var pendingMode: String = "open" // "open" | "info"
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
            else terminalView.toggleCursorBlink()
            handler.postDelayed(this, 530L)
        }
    }

    private val telemetryTask = object : Runnable {
        override fun run() {
            refreshTelemetry()
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pure OLED black system bars
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.BLACK
        window.decorView.setBackgroundColor(Color.BLACK)

        prefs = ScarletPrefs(this)
        actions = SystemActions(this)
        ScarletUpdater.cleanupUpdateCache(this, prefs)
        history = prefs.loadHistory()
        historyCursor = history.size

        // Register dynamic SCREEN_OFF auto-relock receiver (zero manifest permission needed)
        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenOffReceiver, filter)
            }
        }

        // Prevent predictive back gesture from dismissing Home launcher on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback { /* stay on home launcher */ }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
        }

        root = FrameLayout(this).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }

        // Respect notch / status / navigation bar insets cleanly across API 28–35+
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
            }
        )
        terminalView.setKeyboardMode(prefs.keyboardMode == "code")
        terminalView.setFallbackBadge(!ScarletNative.isNativeReady)

        root.addView(terminalView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(lockView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))

        setContentView(root)

        // Boot banner with real compiled Blood core version
        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.1"
        val coreInfo = if (ScarletNative.isNativeReady) {
            "${ScarletNative.coreVersion} (native)"
        } else {
            "fallback (${ScarletNative.loadError ?: "unavailable"})"
        }
        terminalView.appendOutput("SCARLET v$verName ready  [$coreInfo]")
        if (!ScarletNative.isNativeReady) {
            terminalView.appendOutput("[warn] blood core inactive — running safe kotlin fallback")
        }

        // One-time confirmation line after completing an in-app update
        val prevVer = prefs.lastInstalledVersion
        if (prevVer.isNotEmpty() && prevVer != verName) {
            terminalView.appendOutput("[ok] updated v$prevVer -> v$verName")
        }
        prefs.lastInstalledVersion = verName

        terminalView.appendOutput("type `help` for commands • triple-tap top bar to switch launcher")

        // Engage intentional friction lock screen on fresh launch
        if (prefs.isLocked) {
            showLockScreen()
        } else {
            lockView.visibility = View.GONE
            terminalView.visibility = View.VISIBLE
        }

        refreshTelemetry()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        clearPendingMatches()
        if (prefs.isLocked) {
            showLockScreen()
        }
        refreshTelemetry()
    }

    override fun onResume() {
        super.onResume()
        actions.registerCallbacks()
        actions.refreshApps()
        maybeAutoRelockByTimeout()
        if (prefs.isLocked && lockView.visibility != View.VISIBLE) {
            showLockScreen()
        }
        refreshTelemetry()
        handler.post(blinkTask)
        handler.post(telemetryTask)
    }

    override fun onPause() {
        actions.unregisterCallbacks()
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        super.onPause()
    }

    override fun onDestroy() {
        destroyedFlag = true
        actions.unregisterCallbacks()
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        runCatching { unregisterReceiver(screenOffReceiver) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Home launchers stay on home instead of closing.
    }

    private fun maybeAutoRelockByTimeout() {
        if (prefs.isLocked) return
        val policy = prefs.relockPolicy
        val timeoutMs = when (policy) {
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

    private fun unlockToShell() {
        prefs.isLocked = false
        prefs.lastUnlockEpochMs = System.currentTimeMillis()
        // Generate a fresh random painful string for the next lock cycle.
        prefs.regenerateChallenge()
        terminalView.alpha = if (ScarletPalette.animationsEnabled(this)) 0f else 1f
        lockView.visibility = View.GONE
        terminalView.visibility = View.VISIBLE
        if (ScarletPalette.animationsEnabled(this)) {
            terminalView.animate().alpha(1f).setDuration(120L).start()
        }
        terminalView.appendOutput("[ok] unlocked")
    }

    private fun engageLock() {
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
                result.matches.forEachIndexed { idx, app ->
                    sb.append("  [${idx + 1}] ${app.label}\n")
                }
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

        // Single-source-of-truth routing through Blood 0.0.28 native core (libscarlet_core.so)
        val res = ScarletNative.route(trimmed)

        // Any command other than 1..6 cancels an active disambiguation menu
        if (res.action != ScarletNative.ACTION_PICK_INDEX) {
            clearPendingMatches()
        }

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
                    val outcome = if (mode == "info") {
                        actions.openAppInfo(chosen.packageName)
                    } else {
                        actions.launchApp(chosen)
                    }
                    handleOpenResult(outcome, mode)
                }
            }
            ScarletNative.ACTION_UPDATE -> {
                val mode = res.message
                startInAppUpdate(
                    checkOnly = (mode == "check" || mode == "fresh"),
                    bypassCache = (mode == "fresh")
                )
            }
            ScarletNative.ACTION_APPS -> {
                val filter = res.message.takeIf { it.isNotEmpty() }
                terminalView.appendOutput(actions.formatAppsList(filter))
            }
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
                if (actions.openImeSettings()) {
                    terminalView.appendOutput("enable 'Scarlet Hacker Keyboard' in settings")
                } else {
                    terminalView.appendOutput("[err] keyboard settings unavailable")
                }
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
                } else {
                    terminalView.appendOutput("[err] usage: locklen <12..64>")
                }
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
            ScarletNative.ACTION_TEXT -> {
                if (trimmed.equals("sysinfo", true) || trimmed.equals("si", true)) {
                    terminalView.appendOutput(actions.sysInfoLines(prefs))
                } else if (trimmed == "?" || trimmed.equals("help", true)) {
                    terminalView.appendOutput(
                        "core:   camera | dialer | open <app> | info <app> | apps [filter]\n" +
                            "hw:     torch [on|off] | wifi | bt | data | dnd | display | sound\n" +
                            "shell:  sysinfo | lock | locklen <12..64> | relock <policy> | kb code|shell | clear\n" +
                            "system: settings [home] | ime setup | diag | update [check [--fresh]]"
                    )
                } else {
                    terminalView.appendOutput(res.message)
                }
            }
            else -> terminalView.appendOutput("[err] ${res.message}")
        }

        // Sync fallback badge if native circuit-breaker tripped during execution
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
                "  apps   ${actions.indexedAppCount()}  /  relock  ${prefs.relockPolicy}  /  locklen  ${prefs.challengeLength}\n" +
                "  trap   ${ScarletNative.lastTrapSummary ?: "none"}"
        )
    }

    private fun startInAppUpdate(checkOnly: Boolean, bypassCache: Boolean) {
        if (updateRunning) {
            terminalView.appendOutput("[err] update already running...")
            return
        }
        updateRunning = true
        terminalView.appendOutput(
            if (bypassCache) "checking github releases (fresh)..." else "checking github releases..."
        )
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
                            if (line.startsWith("downloading [")) {
                                terminalView.replaceLastOutputLine(line)
                            } else {
                                terminalView.appendOutput(line)
                            }
                        }
                    }
                )
                if (outcome is ScarletUpdater.Result.Failed) {
                    runOnUiThread {
                        if (!destroyedFlag) terminalView.appendOutput("[err] ${outcome.reason}")
                    }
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
