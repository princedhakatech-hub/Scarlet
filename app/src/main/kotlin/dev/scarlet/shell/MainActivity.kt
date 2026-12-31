package dev.scarlet.shell

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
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
    @Volatile private var updateRunning = false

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
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.setBackgroundColor(Color.BLACK)

        prefs = ScarletPrefs(this)
        actions = SystemActions(this)
        ScarletUpdater.cleanupUpdateCache(this)
        history = prefs.loadHistory()
        historyCursor = history.size

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        // Respect notch / status / navigation bar insets cleanly
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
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
            onStatusTripleTap = { actions.openHomeSettings() },
            onHistoryUp = { stepHistoryUp() },
            onHistoryDown = { stepHistoryDown() }
        )
        terminalView.setKeyboardMode(prefs.keyboardMode == "code")

        root.addView(terminalView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(lockView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))

        setContentView(root)

        // Boot banner inside unlocked console
        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.1"
        val coreInfo = if (ScarletNative.isNativeReady) {
            "blood 0.0.28 native linked"
        } else {
            "fallback router (${ScarletNative.loadError ?: "unknown"})"
        }
        terminalView.appendOutput("SCARLET v$verName ready  [$coreInfo]")
        terminalView.appendOutput("type `help` for commands • triple-tap top bar to switch launcher")

        // Engage intentional friction lock screen on fresh launch
        if (prefs.isLocked) {
            lockView.setChallenge(prefs.getOrCreateChallenge())
            lockView.visibility = View.VISIBLE
            terminalView.visibility = View.GONE
        } else {
            lockView.visibility = View.GONE
            terminalView.visibility = View.VISIBLE
        }

        refreshTelemetry()
    }

    override fun onResume() {
        super.onResume()
        actions.refreshApps()
        refreshTelemetry()
        handler.post(blinkTask)
        handler.post(telemetryTask)
    }

    override fun onPause() {
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Home launchers stay on home instead of closing.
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
        // Generate a fresh random painful string for the next lock cycle.
        prefs.regenerateChallenge()
        lockView.visibility = View.GONE
        terminalView.visibility = View.VISIBLE
        terminalView.appendOutput("[ok] unlocked")
    }

    private fun engageLock() {
        prefs.isLocked = true
        lockView.setChallenge(prefs.getOrCreateChallenge())
        terminalView.visibility = View.GONE
        lockView.visibility = View.VISIBLE
    }

    private fun executeCommand(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return

        terminalView.appendCommand(trimmed)
        history.add(trimmed)
        if (history.size > 40) history.removeAt(0)
        historyCursor = history.size
        prefs.saveHistory(history)

        // Extended shell commands handled cleanly on top of Blood core routing
        when {
            trimmed == "apps" || trimmed.startsWith("apps ") || trimmed == "ls apps" -> {
                val filter = if (trimmed.startsWith("apps ")) trimmed.removePrefix("apps ").trim() else null
                val list = actions.listApps(filter)
                if (list.isEmpty()) {
                    terminalView.appendOutput("no matching apps")
                } else {
                    val out = list.take(24).joinToString("   ") { it.label.lowercase(Locale.ROOT) }
                    terminalView.appendOutput(out + if (list.size > 24) "  (+${list.size - 24} more)" else "")
                }
                return
            }
            trimmed == "wifi" || trimmed == "bt" || trimmed == "data" ||
                trimmed == "dnd" || trimmed == "display" || trimmed == "sound" -> {
                actions.openSettingsPanel(trimmed)
                terminalView.appendOutput("opening $trimmed panel...")
                return
            }
            trimmed == "settings" -> {
                actions.openSettings()
                terminalView.appendOutput("opening device settings...")
                return
            }
            trimmed == "settings home" || trimmed == "exit-launcher" -> {
                actions.openHomeSettings()
                terminalView.appendOutput("opening default home picker...")
                return
            }
            trimmed == "ime setup" -> {
                actions.openImeSettings()
                terminalView.appendOutput("enable 'Scarlet Hacker Keyboard' in settings")
                return
            }
            trimmed == "kb code" -> {
                prefs.keyboardMode = "code"
                terminalView.setKeyboardMode(true)
                terminalView.appendOutput("[ok] keyboard = code row")
                return
            }
            trimmed == "kb shell" -> {
                prefs.keyboardMode = "shell"
                terminalView.setKeyboardMode(false)
                terminalView.appendOutput("[ok] keyboard = shell row")
                return
            }
            trimmed.startsWith("locklen ") -> {
                val n = trimmed.removePrefix("locklen ").trim().toIntOrNull()
                if (n != null && n in 12..64) {
                    prefs.challengeLength = n
                    prefs.regenerateChallenge()
                    terminalView.appendOutput("[ok] lock challenge length = $n chars")
                } else {
                    terminalView.appendOutput("[err] usage: locklen <12..64>")
                }
                return
            }
        }

        // Route core commands through Blood 0.0.28 native library (libscarlet_core.so)
        val res = ScarletNative.route(trimmed)
        when (res.action) {
            ScarletNative.ACTION_CAMERA -> {
                terminalView.appendOutput(res.message)
                actions.launchCamera()
            }
            ScarletNative.ACTION_DIALER -> {
                terminalView.appendOutput(res.message)
                actions.launchDialer()
            }
            ScarletNative.ACTION_TORCH_ON -> terminalView.appendOutput(actions.setTorch(true))
            ScarletNative.ACTION_TORCH_OFF -> terminalView.appendOutput(actions.setTorch(false))
            ScarletNative.ACTION_LOCK -> engageLock()
            ScarletNative.ACTION_CLEAR -> terminalView.clearLog()
            ScarletNative.ACTION_OPEN_APP -> terminalView.appendOutput(actions.openApp(res.message))
            ScarletNative.ACTION_UPDATE -> {
                startInAppUpdate(checkOnly = trimmed == "update check")
            }
            ScarletNative.ACTION_TEXT -> {
                if (trimmed == "sysinfo" || trimmed == "si") {
                    terminalView.appendOutput(actions.sysInfoLines())
                } else if (trimmed == "help" || trimmed == "?") {
                    terminalView.appendOutput(
                        "core:   camera | dialer | open <app> | apps [filter]\n" +
                            "hw:     torch on|off | wifi | bt | data | dnd | display | sound\n" +
                            "shell:  sysinfo | lock | locklen <12..64> | kb code|shell | clear\n" +
                            "system: settings | settings home | ime setup | update [check]"
                    )
                } else {
                    terminalView.appendOutput(res.message)
                }
            }
            else -> terminalView.appendOutput("[err] ${res.message}")
        }
    }

    private fun startInAppUpdate(checkOnly: Boolean) {
        if (updateRunning) {
            terminalView.appendOutput("[err] update already running...")
            return
        }
        updateRunning = true
        terminalView.appendOutput("checking github releases...")
        val appCtx = applicationContext
        Thread {
            try {
                val outcome = ScarletUpdater.checkAndUpdate(
                    context = appCtx,
                    prefs = prefs,
                    checkOnly = checkOnly,
                    onLog = { line ->
                        runOnUiThread { terminalView.appendOutput(line) }
                    }
                )
                if (outcome is ScarletUpdater.Result.Failed) {
                    runOnUiThread { terminalView.appendOutput("[err] ${outcome.reason}") }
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
