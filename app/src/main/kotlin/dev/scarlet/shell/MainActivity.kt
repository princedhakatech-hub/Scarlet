package dev.scarlet.shell

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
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
    private lateinit var recipes: ScarletRecipes
    private lateinit var soundEngine: ScarletSoundEngine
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
    private var pendingContacts: List<ContactEntry> = emptyList()
    private var pendingContactMsg: String = ""
    private var pendingMode: String = "open"
    private var pendingTempMins: Int = 0
    private var pendingContactAliasQuery: String = ""
    private sealed class PendingGate {
        data class LaunchApp(val app: InstalledApp) : PendingGate()
        data object NormalHome : PendingGate()
        data object ShowGates : PendingGate()
        data class AllowApp(val app: InstalledApp) : PendingGate()
        data class AllowPackage(val pkg: String) : PendingGate()
        data class TempAllowApp(val app: InstalledApp, val mins: Int) : PendingGate()
        data object DisableAutoGateGames : PendingGate()
        data class AllowCategory(val cat: String, val pkgs: Set<String>, val disableGames: Boolean) : PendingGate()
        data class WeakenLockLen(val newLen: Int) : PendingGate()
        data object SetRelockOff : PendingGate()
        data object ImportBackup : PendingGate()
    }

    private var pendingGateAction: PendingGate? = null
    private var pendingCmdGuide: Boolean = false
    private var pendingShareText: String? = null
    private var pendingConfirmCmd: String? = null
    private var pendingPermRetry: Triple<String, String, String>? = null
    private var queuedLockedShare: String? = null
    private val pendingTermuxResults = mutableListOf<String>() // RAM-only queue if bg tx finishes while locked
    private val sessions = mutableListOf(TerminalView.SessionState())
    private var activeSessionIdx = 0
    private val clipHistory = ArrayDeque<String>() // Strictly RAM-only (never persisted!)
    private var clipListenerRegistered = false
    private var lastListedFiles: List<Triple<String, String, java.io.File>> = emptyList()

    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
        captureClipboardSnapshot()
    }

    companion object {
        private const val REQ_EXPORT_BACKUP = 401
        private const val REQ_IMPORT_BACKUP = 402
        private const val REQ_VOICE_INPUT = 403
        private const val REQ_PICK_FILE = 404
        private const val REQ_PERM_CONTACTS = 501
        private const val REQ_PERM_SOS = 502
        private const val MAX_CHAIN_DEPTH = 8
        private const val MAX_CLIP_ITEMS = 20
        private const val MAX_CLIP_CHARS = 500
        private const val AUTO_UPDATE_COOLDOWN_MS = 5L * 60_000L
        private const val MAX_BACKUP_IMPORT_BYTES = 2 * 1024 * 1024 // 2 MB hard safety cap
        private const val TELEMETRY_INTERVAL_MS = 1_000L
    }

    @Volatile private var updateRunning = false
    @Volatile private var autoCheckRunning = false
    @Volatile private var destroyedFlag = false
    private var availableUpdateTag: String? = null
    private var availableUpdateHtmlUrl: String? = null
    private var postUpdateHideTask: Runnable? = null
    private var postUpdateExpiresAtMs: Long = 0L
    private var lastSpeedLabel: String = "↓0B/s"
    private var pendingInstallAfterPerm = false
    private var backCallback: OnBackInvokedCallback? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF &&
                (prefs.relockPolicy == "screen" || prefs.relockPolicy == "screen-strict")
            ) {
                pendingGateAction = null
                prefs.isLocked = true
            }
        }
    }

    private fun isLockVisible(): Boolean = prefs.isLocked || pendingGateAction != null

    private val blinkTask = object : Runnable {
        override fun run() {
            if (isLockVisible()) lockView.toggleCursorBlink()
            else if (terminalView.visibility == View.VISIBLE) terminalView.toggleCursorBlink()
            handler.postDelayed(this, 530L)
        }
    }

    private val telemetryTask = object : Runnable {
        override fun run() {
            refreshTelemetry()
            handler.postDelayed(this, TELEMETRY_INTERVAL_MS)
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
        recipes = ScarletRecipes(this).also { it.seedCommPackIfNeeded(prefs) }
        soundEngine = ScarletSoundEngine(this)
        ScarletUpdater.cleanupUpdateCache(this, prefs)
        ScarletUpdater.statusListener = { msg ->
            runOnUiThread {
                if (!destroyedFlag) terminalView.appendOutput(msg)
            }
        }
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
                val nav = insets.getInsets(WindowInsets.Type.navigationBars())
                val cutout = insets.getInsets(WindowInsets.Type.displayCutout())
                val topPad = if (prefs.immersiveStatusBar) {
                    cutout.top
                } else {
                    insets.getInsets(
                        WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                    ).top
                }
                v.setPadding(maxOf(nav.left, cutout.left), topPad, maxOf(nav.right, cutout.right), nav.bottom)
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
            onUnlock = { unlockToShell() }
        )

        terminalView = TerminalView(
            context = this,
            onSubmitCommand = { raw -> executeCommand(raw) },
            onHistoryUp = { stepHistoryUp() },
            onHistoryDown = { stepHistoryDown() },
            onAppCompletions = { prefix ->
                actions.findAppCompletions(prefix, prefs.getGatedPackages(), prefs.autoGateGames)
            },
            onExtraCompletions = { recipes.allIds() },
            onResetInteraction = {
                clearPendingMatches()
                historyCursor = history.size
            },
            onOpenDrawer = { openDrawer() },
            onSessionShortcut = { action -> handleTabCommand(action) },
            onScrollbackCleared = { persistScrollback() },
            onPinchFontStep = { delta ->
                val scales = listOf("sm", "md", "lg")
                val cur = scales.indexOf(prefs.fontScale).coerceAtLeast(0)
                val next = (cur + delta).coerceIn(0, scales.lastIndex)
                if (next != cur) {
                    prefs.fontScale = scales[next]
                    applyPreferences()
                }
            },
            onOpenConfig = { openConfig() },
            onOpenGuide = { handleCommandsGuide("") },
            onLockNow = { engageLock() },
            onTapUpdate = {
                if (availableUpdateTag != null) {
                    startInAppUpdate(checkOnly = false, bypassCache = false, skipConfirm = true)
                }
            },
            onTapUpdateLog = {
                openReleaseChangelog(targetTag = availableUpdateTag, candidateUrl = availableUpdateHtmlUrl)
            },
            onTapPostUpdateLog = {
                postUpdateExpiresAtMs = 0L
                postUpdateHideTask?.let { handler.removeCallbacks(it) }
                postUpdateHideTask = null
                terminalView.showPostUpdateBanner(null)
                val curVer = runCatching {
                    packageManager.getPackageInfo(packageName, 0).versionName
                }.getOrNull() ?: "0.0.39"
                openReleaseChangelog(targetTag = "v$curVer")
            },
            onDismissPostUpdate = {
                postUpdateExpiresAtMs = 0L
                postUpdateHideTask?.let { handler.removeCallbacks(it) }
                postUpdateHideTask = null
            },
            onTapHud = {
                if (prefs.pinnedHudText.isNotBlank()) {
                    prefs.pinnedHudText = ""
                    refreshHudBanner()
                    terminalView.appendOutput("[ok] cleared pinned HUD")
                } else {
                    terminalView.appendOutput("tip: active timer/temp unlock clears automatically (or `hud clear`)")
                }
            }
        )

        configView = ScarletConfigView(
            context = this,
            prefs = prefs,
            actions = actions,
            onSettingsChanged = { applyPreferences() },
            onExportJson = { token ->
                if (token == "SAF_EXPORT") {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        putExtra(Intent.EXTRA_TITLE, "scarlet-backup.json")
                    }
                    runCatching { startActivityForResult(intent, REQ_EXPORT_BACKUP) }
                        .onFailure { terminalView.appendOutput("[err] file picker unavailable") }
                } else {
                    terminalView.appendOutput("config export:\n$token")
                }
            },
            onOpenSetup = { showOnboarding() },
            availableUpdateProvider = { availableUpdateTag },
            onUpdateAction = {
                if (availableUpdateTag != null) {
                    startInAppUpdate(checkOnly = false, bypassCache = false, skipConfirm = true)
                } else {
                    startInAppUpdate(checkOnly = true, bypassCache = true, skipConfirm = true)
                }
            },
            onOpenChangelog = {
                val curVer = runCatching {
                    packageManager.getPackageInfo(packageName, 0).versionName
                }.getOrNull() ?: "0.0.38"
                val tag = availableUpdateTag ?: "v$curVer"
                val url = if (availableUpdateTag != null) availableUpdateHtmlUrl else null
                openReleaseChangelog(targetTag = tag, candidateUrl = url)
            },
            onRequireGate = { token ->
                when {
                    token == "normal_home" -> promptGate(PendingGate.NormalHome, "UNLOCK: normal home")
                    token == "show_gates" -> promptGate(PendingGate.ShowGates, "UNLOCK TO VIEW: gated apps")
                    token == "disable_auto_gate_games" -> promptGate(PendingGate.DisableAutoGateGames, "UNLOCK TO DISABLE: auto-gate games")
                    token == "relock_off" -> promptGate(PendingGate.SetRelockOff, "UNLOCK TO DISABLE: auto-relock")
                    token == "import_backup" -> promptGate(PendingGate.ImportBackup, "UNLOCK TO IMPORT: backup json")
                    token.startsWith("locklen:") -> {
                        val targetLen = token.removePrefix("locklen:").toIntOrNull()
                        if (targetLen != null && targetLen in 12..64) {
                            promptGate(PendingGate.WeakenLockLen(targetLen), "UNLOCK TO SHRINK: locklen $targetLen")
                        }
                    }
                }
            },
            onSoundPreview = { soundEngine.playKey(ScarletSoundEngine.KEY_ENTER, forcePreview = true) },
            onRunCommand = { cmd -> executeCommand(cmd) },
            recipeCountProvider = { recipes.allIds().size },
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
            onRunCommand = { cmd -> executeCommand(cmd) },
            onClose = { closeOverlays() }
        ).apply { visibility = View.GONE }

        drawerView = ScarletDrawerView(
            context = this,
            onSelectSession = { idx -> switchToSession(idx) },
            onNewSession = { handleTabCommand("new") },
            onClearSession = { idx -> clearSessionAt(idx) },
            onCloseSession = { idx -> closeSessionAt(idx) },
            onApplyPreset = { id -> applyPreset(id) },
            onOpenNote = { name -> openEditor(name) },
            onOpenConfig = { openConfig() },
            onOpenStats = { openDashboard() },
            onOpenGuide = { handleCommandsGuide("") },
            onOpenChangelog = { handleUpdateLogCommand() },
            onInstallUpdate = {
                if (availableUpdateTag != null) {
                    startInAppUpdate(checkOnly = false, bypassCache = false, skipConfirm = true)
                }
            },
            onLockNow = { engageLock() },
            onRunCommand = { cmd -> executeCommand(cmd) },
            onDismiss = {}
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
        applyImmersiveMode()
        applyPreferences()
        restoreScrollback()

        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.39"
        val coreInfo = if (ScarletNative.isNativeReady) "blood native" else "fallback"
        terminalView.appendOutput("SCARLET v$verName  [$coreInfo]")
        if (!ScarletNative.isNativeReady) {
            terminalView.appendOutput("[warn] blood core inactive — running safe kotlin fallback")
        }
        val prevVer = prefs.lastInstalledVersion
        if (prevVer.isNotEmpty() && prevVer != verName) {
            terminalView.appendOutput("[ok] updated v$prevVer -> v$verName")
            terminalView.appendOutput("tip: view full changelog anytime via `update log` or `config -> SYS`")
            showPostUpdateBannerTimed("v$verName")
        }
        prefs.lastInstalledVersion = verName
        terminalView.appendOutput("type `commands` (or `help`) • `config` • swipe left-edge for drawer")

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
        if (!prefs.isLocked) maybeAutoCheckUpdate()
    }

    private fun applyImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(!prefs.immersiveStatusBar)
            val ctrl = window.insetsController ?: return
            if (prefs.immersiveStatusBar) {
                ctrl.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctrl.hide(WindowInsets.Type.statusBars())
            } else {
                ctrl.show(WindowInsets.Type.statusBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (prefs.immersiveStatusBar) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
        root.requestApplyInsets()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveMode()
    }

    private fun applyPreferences() {
        ScarletPalette.applyTheme(prefs.themeId)
        applyImmersiveMode()
        terminalView.setKeyboardMode(prefs.keyboardMode == "code")
        terminalView.setFallbackBadge(!ScarletNative.isNativeReady)
        terminalView.setPreviewEnabled(prefs.previewBarEnabled)
        terminalView.setZenMode(prefs.zenMode)
        terminalView.imeView.hapticsEnabled = prefs.hapticsEnabled
        soundEngine.setPreset(prefs.kbSound)
        terminalView.imeView.soundEngine = soundEngine
        terminalView.imeView.popupEnabled = prefs.kbPopup
        terminalView.setPromptSymbol(prefs.promptSymbol)
        terminalView.setCmdTimestamps(prefs.cmdTimestamps)
        terminalView.setPrismBgEnabled(prefs.prismBgEnabled)
        lockView.setPrismBgEnabled(prefs.prismBgEnabled)
        terminalView.applyThemeAndFont(prefs.fontScale)
        terminalView.updateUpdateBanner(availableUpdateTag)
        val gatedCnt = actions.countGatedInstalled(prefs.getGatedPackages(), prefs.autoGateGames)
        val recCnt = recipes.allIds().size
        val tmpCnt = prefs.getTempUnlocks().count { it.value > System.currentTimeMillis() }
        terminalView.updateWelcomeMeta("$gatedCnt gated · $recCnt recipes · $tmpCnt tmp active")
        lockView.setHapticsEnabled(prefs.hapticsEnabled)
        lockView.setSoundAndPopup(soundEngine, prefs.kbPopup)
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
            if (pendingGateAction != null) {
                pendingGateAction = null
                showTerminalUnlocked()
            }
            closeOverlays()
        }
        handleShareIntent(intent)
        refreshTelemetry()
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/plain") != true) return
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        intent.action = Intent.ACTION_MAIN
        // Strict Lock Screen isolation: never leak or surface shared content while locked!
        if (isLockVisible()) {
            queuedLockedShare = shared
            return
        }
        presentSharePrompt(shared)
    }

    private fun presentSharePrompt(shared: String) {
        pendingShareText = shared
        pendingMatches = emptyList()
        pendingContacts = emptyList()
        pendingMode = "share"
        terminalView.appendOutput(
            "shared text: \"${shared.take(80)}\"\n" +
                "  [1] note   [2] qr   [3] clip   [4] tx   [5] search (g)   [6] cancel"
        )
        terminalView.setContextHint("share: pick [1-6] or run any command to cancel")
        terminalView.setContextActions(
            listOf("1 NOTE" to "1", "2 QR" to "2", "3 CLIP" to "3", "4 TX" to "4", "5 WEB" to "5", "CANCEL" to "6")
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_PERM_CONTACTS -> {
                val retry = pendingPermRetry
                pendingPermRetry = null
                if (granted && retry != null) {
                    handleContactCommand(retry.first, retry.second, retry.third)
                } else if (!granted) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnosePermission(
                                retry?.first ?: "call",
                                "READ_CONTACTS",
                                "setup"
                            )
                        )
                    )
                }
            }
            REQ_PERM_SOS -> {
                if (granted) {
                    terminalView.appendOutput("[ok] location granted — future SOS messages include GPS link")
                } else {
                    terminalView.appendOutput("[warn] location denied — SOS will still send SMS & dial")
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_VOICE_INPUT) {
            val heard = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim().orEmpty()
            if (heard.isEmpty()) {
                terminalView.appendOutput("[warn] no speech detected")
                return
            }
            terminalView.appendOutput("voice -> \"$heard\"")
            val lower = heard.lowercase(Locale.ROOT)
            if (lower.startsWith("call ") || lower.startsWith("sms ") || lower.startsWith("wa ") || lower.startsWith("sos")) {
                pendingConfirmCmd = heard
                terminalView.appendOutput("[confirm] run `$heard`? type y or n")
                terminalView.setContextHint("confirm [y/N] or ESC to cancel")
            } else {
                executeCommand(heard)
            }
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT_BACKUP -> {
                runCatching {
                    val json = ScarletBackup.buildJson(prefs, notes, scripts, recipes)
                    val out = contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("could not open output stream")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)); it.flush() }
                    terminalView.appendOutput("[ok] backup exported (${json.length}B — lock string excluded)")
                }.onFailure { t ->
                    terminalView.appendOutput("[err] export failed: ${t.message}")
                }
            }
            REQ_IMPORT_BACKUP -> {
                runCatching {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("empty stream")
                    val json = input.use { stream ->
                        val baos = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_BACKUP_IMPORT_BYTES) {
                                throw IllegalStateException("backup file too large (max 2 MB)")
                            }
                            baos.write(buf, 0, n)
                        }
                        baos.toString(Charsets.UTF_8.name())
                    }
                    val msg = ScarletBackup.restoreJson(json, prefs, notes, scripts, recipes)
                    applyPreferences()
                    terminalView.appendOutput(msg)
                }.onFailure { t ->
                    terminalView.appendOutput("[err] import failed: ${t.message}")
                }
            }
            REQ_PICK_FILE -> {
                runCatching {
                    val mime = contentResolver.getType(uri) ?: "*/*"
                    val view = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(Intent.createChooser(view, "Open file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    terminalView.appendOutput("[ok] opening selected file...")
                }.onFailure {
                    terminalView.appendOutput("[err] no app can open selected file")
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveMode()
        actions.registerCallbacks()
        registerClipListener()
        actions.resetNetSpeedBaseline()
        actions.refreshApps()
        terminalView.invalidateCompletionsCache()
        ScarletTermuxResultReceiver.setResultListener { msg ->
            runOnUiThread {
                if (destroyedFlag) return@runOnUiThread
                if (isLockVisible()) {
                    if (pendingTermuxResults.size >= 5) pendingTermuxResults.removeAt(0)
                    pendingTermuxResults.add(msg)
                } else {
                    terminalView.appendOutput(msg)
                }
            }
        }
        maybeAutoRelockByTimeout()
        checkExpiredTempUnlocks()
        ScarletTempReturnReceiver.cancelNotification(this)
        if (onboardingView.visibility == View.VISIBLE) onboardingView.refresh()
        if (dashboardView.visibility == View.VISIBLE) dashboardView.refresh()
        if (prefs.isLocked && lockView.visibility != View.VISIBLE) {
            showLockScreen()
        } else if (!isLockVisible()) {
            if (pendingInstallAfterPerm && packageManager.canRequestPackageInstalls()) {
                pendingInstallAfterPerm = false
                resumeVerifiedInstallAfterPerm()
            } else {
                maybeAutoCheckUpdate()
            }
        }
        refreshTelemetry()
        refreshHudBanner()
        syncPostUpdateBannerDeadline()
        handler.post(blinkTask)
        handler.post(telemetryTask)
        if (prefs.timerEndEpochMs > System.currentTimeMillis()) handler.post(hudTicker)
    }

    override fun onPause() {
        persistScrollback()
        unregisterClipListener()
        terminalView.imeView.dismissPopupImmediate()
        lockView.dismissPopup()
        actions.unregisterCallbacks()
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        handler.removeCallbacks(hudTicker)
        postUpdateHideTask?.let { handler.removeCallbacks(it) }
        postUpdateHideTask = null
        super.onPause()
    }

    override fun onDestroy() {
        destroyedFlag = true
        ScarletUpdater.statusListener = null
        ScarletTermuxResultReceiver.setResultListener(null)
        unregisterClipListener()
        terminalView.imeView.dismissPopupImmediate()
        lockView.dismissPopup()
        soundEngine.release()
        actions.unregisterCallbacks()
        handler.removeCallbacks(blinkTask)
        handler.removeCallbacks(telemetryTask)
        handler.removeCallbacks(hudTicker)
        postUpdateHideTask?.let { handler.removeCallbacks(it) }
        postUpdateHideTask = null
        runCatching { unregisterReceiver(screenOffReceiver) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
        }
        super.onDestroy()
    }

    /** Hardware keyboard + Termux-style Volume Down = one-shot CTRL (strictly lock-isolated!). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val ev = event
        // 1. Locked state: accept ONLY safe typing chars, BACKSPACE, ENTER, ESC (ZERO paste/shortcuts!)
        if (isLockVisible()) {
            if (ev != null && !ev.isCtrlPressed && !ev.isAltPressed) {
                when (keyCode) {
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { lockView.handleHardwareEnter(); return true }
                    KeyEvent.KEYCODE_DEL -> { lockView.handleHardwareBackspace(); return true }
                    KeyEvent.KEYCODE_ESCAPE -> { lockView.handleHardwareEscape(); return true }
                    else -> {
                        val uni = ev.unicodeChar
                        if (uni >= 0x20 && uni != 0x7F) {
                            lockView.handleHardwareText(String(Character.toChars(uni)))
                            return true
                        }
                    }
                }
            }
            return super.onKeyDown(keyCode, event)
        }

        // 2. Unlocked terminal hardware shortcuts & typing
        if (terminalView.visibility == View.VISIBLE && !hasOpenOverlay()) {
            if (prefs.volCtrlEnabled && keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am?.isMusicActive != true) {
                    terminalView.imeView.armCtrlOneShot()
                    return true
                }
            }
            if (ev != null && ev.isCtrlPressed) {
                when (keyCode) {
                    KeyEvent.KEYCODE_C -> { terminalView.handleHardwareSpecial("CTRL+c"); return true }
                    KeyEvent.KEYCODE_L -> { terminalView.handleHardwareSpecial("CTRL+l"); return true }
                    KeyEvent.KEYCODE_T -> { terminalView.handleHardwareSpecial("CTRL+t"); return true }
                    KeyEvent.KEYCODE_W -> { terminalView.handleHardwareSpecial("CTRL+w"); return true }
                    KeyEvent.KEYCODE_N -> { terminalView.handleHardwareSpecial("CTRL+n"); return true }
                    KeyEvent.KEYCODE_D -> { terminalView.handleHardwareSpecial("CTRL+d"); return true }
                }
            }
            when (keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { terminalView.handleHardwareEnter(); return true }
                KeyEvent.KEYCODE_DEL -> { terminalView.handleHardwareBackspace(); return true }
                KeyEvent.KEYCODE_TAB -> { terminalView.handleHardwareSpecial("TAB"); return true }
                KeyEvent.KEYCODE_ESCAPE -> { terminalView.handleHardwareSpecial("ESC"); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { terminalView.handleHardwareSpecial("LEFT"); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { terminalView.handleHardwareSpecial("RIGHT"); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { terminalView.handleHardwareSpecial("UP"); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { terminalView.handleHardwareSpecial("DOWN"); return true }
                else -> {
                    if (ev != null && !ev.isCtrlPressed && !ev.isAltPressed) {
                        val uni = ev.unicodeChar
                        if (uni >= 0x20 && uni != 0x7F) {
                            terminalView.handleHardwareText(String(Character.toChars(uni)))
                            return true
                        }
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleOverlayBack() {
        if (pendingGateAction != null && !prefs.isLocked) {
            val purpose = pendingGateAction.toString().substringAfter('.').substringBefore('(').lowercase(Locale.ROOT)
            pendingGateAction = null
            showTerminalUnlocked()
            terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnoseBlockedByGate(purpose, "gate was cancelled before completion.")
                )
            )
            return
        }
        if (!isLockVisible() && hasOpenOverlay()) {
            closeOverlays()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleOverlayBack()
    }

    private fun hasOpenOverlay(): Boolean =
        drawerView.isDrawerOpen() ||
            configView.visibility == View.VISIBLE ||
            editorView.visibility == View.VISIBLE ||
            onboardingView.visibility == View.VISIBLE ||
            dashboardView.visibility == View.VISIBLE ||
            qrView.visibility == View.VISIBLE

    private fun closeOverlays() {
        drawerView.dismissAnimated()
        configView.visibility = View.GONE
        editorView.visibility = View.GONE
        onboardingView.visibility = View.GONE
        dashboardView.visibility = View.GONE
        qrView.visibility = View.GONE
        if (!prefs.isLocked) terminalView.visibility = View.VISIBLE
    }

    private fun openConfig() {
        if (isLockVisible()) return
        closeOverlays()
        configView.rebuild()
        configView.visibility = View.VISIBLE
    }

    private fun openEditor(name: String) {
        if (isLockVisible()) return
        closeOverlays()
        editorView.openFile(name)
        editorView.visibility = View.VISIBLE
    }

    private fun showOnboarding() {
        if (isLockVisible()) return
        closeOverlays()
        onboardingView.refresh()
        onboardingView.visibility = View.VISIBLE
    }

    private fun openDashboard() {
        if (isLockVisible()) return
        closeOverlays()
        dashboardView.refresh()
        dashboardView.visibility = View.VISIBLE
    }

    private fun openDrawer() {
        if (isLockVisible()) return
        val now = System.currentTimeMillis()
        val tempMap = prefs.getTempUnlocks().filterValues { it > now }
        val nearestRemMs = tempMap.values.minOrNull()?.let { (it - now).coerceAtLeast(0L) } ?: 0L
        val nearestCountdown = if (nearestRemMs > 0L) {
            val sec = nearestRemMs / 1000L
            String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
        } else ""

        val sessionItems = sessions.indices.map { i ->
            val (lineCount, preview) = if (i == activeSessionIdx) {
                terminalView.sessionSummary()
            } else {
                TerminalView.summarizeSessionLines(sessions[i].lines)
            }
            DrawerSessionItem(
                index = i,
                active = (i == activeSessionIdx),
                lineCount = lineCount,
                preview = preview
            )
        }

        val allNotes = notes.listNotes()
        val allScripts = scripts.listScripts()
        val userPins = prefs.getPinnedDrawerCommands()
        val pins = if (userPins.isNotEmpty()) userPins else ScarletPrefs.DEFAULT_PINNED_DRAWER_CMDS
        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.38"

        val snap = DrawerSnapshot(
            versionName = verName,
            batteryPct = actions.batteryPercent(),
            charging = actions.isCharging(),
            netLabel = actions.networkLabel(),
            netSpeed = lastSpeedLabel,
            freeRamGb = actions.freeRamGb(),
            audioBadge = actions.audioOutputBadge(),
            ringerBadge = actions.ringerBadge(),
            hotspotOn = actions.isHotspotOn(),
            wiredOn = actions.wiredHeadsetConnected(),
            availableUpdateTag = availableUpdateTag,
            activePresetId = prefs.lastPresetId,
            sessions = sessionItems,
            pinnedCommands = pins,
            tempUnlockCount = tempMap.size,
            nearestTempCountdown = nearestCountdown,
            gatedCount = actions.countGatedInstalled(prefs.getGatedPackages(), prefs.autoGateGames),
            notifEnabled = ScarletNotifService.isEnabled(this),
            usageEnabled = actions.hasUsageAccess(),
            termuxInstalled = actions.isTermuxInstalled(),
            shizukuInstalled = ScarletShizuku.isInstalled(this),
            noteCount = allNotes.size,
            noteNames = allNotes.take(8),
            scriptCount = allScripts.size,
            scriptNames = allScripts.take(5),
            recipeCount = recipes.allIds().size
        )
        drawerView.showAnimated(snap)
    }

    private fun clearSessionAt(idx: Int) {
        if (idx !in sessions.indices) return
        if (idx == activeSessionIdx) {
            historyCursor = history.size
            terminalView.clearLog()
            terminalView.appendOutput("[ok] cleared session ${idx + 1} scrollback")
        } else {
            sessions[idx] = TerminalView.SessionState()
            terminalView.appendOutput("[ok] cleared session ${idx + 1} scrollback")
        }
    }

    private fun closeSessionAt(idx: Int) {
        if (sessions.size <= 1 || idx !in sessions.indices) return
        if (idx == activeSessionIdx) {
            sessions.removeAt(idx)
            activeSessionIdx = activeSessionIdx.coerceAtMost(sessions.lastIndex)
            terminalView.loadSession(sessions[activeSessionIdx])
        } else {
            sessions.removeAt(idx)
            if (idx < activeSessionIdx) activeSessionIdx--
        }
        terminalView.updateTabStrip(sessions.size, activeSessionIdx)
        terminalView.appendOutput("[ok] closed session ${idx + 1} (${sessions.size} remaining)")
    }

    private fun applyPreset(rawId: String) {
        val id = rawId.trim().lowercase(Locale.ROOT)
        // Security invariant: presets NEVER weaken gates, lock length, or relock policy!
        val desc = when (id) {
            "normal", "reset" -> {
                prefs.themeId = "blood"
                prefs.fontScale = "md"
                prefs.keyboardMode = "shell"
                prefs.zenMode = false
                prefs.pinnedHudText = ""
                prefs.cmdTimestamps = true
                prefs.prismBgEnabled = true
                prefs.previewBarEnabled = true
                prefs.kbPopup = true
                prefs.kbSound = "blood"
                "blood · md · SHELL · prism · timestamps · blood sound"
            }
            "comm" -> {
                prefs.themeId = "crimson"
                prefs.zenMode = false
                prefs.prismBgEnabled = true
                prefs.cmdTimestamps = true
                prefs.kbSound = "blood"
                "crimson · prism · timestamps · blood sound"
            }
            "dev" -> {
                prefs.themeId = "hud"
                prefs.fontScale = "sm"
                prefs.keyboardMode = "code"
                prefs.zenMode = false
                prefs.previewBarEnabled = true
                prefs.kbSound = "mech"
                "hud · sm · KB: CODE (use `preset normal` for SHELL) · preview · mech"
            }
            "night" -> {
                prefs.themeId = "ember"
                prefs.zenMode = false
                prefs.prismBgEnabled = false
                prefs.immersiveStatusBar = true
                prefs.kbSound = "off"
                "ember · immersive · no prism · silent"
            }
            "minimal" -> {
                prefs.themeId = "blood"
                prefs.zenMode = false
                prefs.prismBgEnabled = false
                prefs.cmdTimestamps = false
                prefs.previewBarEnabled = false
                prefs.kbPopup = false
                prefs.kbSound = "off"
                "blood · no preview/popup/prism · silent"
            }
            else -> {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseUnknownSubcommand(
                            "preset $rawId", "preset", rawId, listOf("list", "normal", "reset", "comm", "dev", "night", "minimal")
                        )
                    )
                )
                return
            }
        }
        prefs.lastPresetId = if (id == "reset") "normal" else id
        applyPreferences()
        refreshHudBanner()
        terminalView.appendOutput("[ok] preset `${if (id == "reset") "normal" else id}` applied ($desc)")
    }

    private fun handlePresetCommand(arg: String) {
        val clean = arg.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty() || clean == "list") {
            val cur = prefs.lastPresetId.ifEmpty { "(none)" }
            terminalView.appendOutput(
                "presets (active: $cur — never hides prompt or weakens gates):\n" +
                    "  normal   blood · md · SHELL · prism · timestamps · blood (alias: reset)\n" +
                    "  comm     crimson · prism · timestamps · blood\n" +
                    "  dev      hud · sm · KB: CODE · preview · mech\n" +
                    "  night    ember · immersive · no prism · silent\n" +
                    "  minimal  blood · pure text · no preview/popup · silent\n" +
                    "usage: preset <normal|comm|dev|night|minimal>"
            )
            return
        }
        applyPreset(clean)
    }

    private fun handlePinCommand(arg: String) {
        val trimmed = arg.trim()
        val low = trimmed.lowercase(Locale.ROOT)
        val current = prefs.getPinnedDrawerCommands()
        when {
            trimmed.isEmpty() || low == "list" -> {
                if (current.isEmpty()) {
                    terminalView.appendOutput(
                        "pinned drawer commands (using defaults — max ${ScarletPrefs.MAX_PINNED_DRAWER_CMDS}):\n" +
                            ScarletPrefs.DEFAULT_PINNED_DRAWER_CMDS.withIndex().joinToString("\n") { "  [${it.index + 1}] ${it.value}" } +
                            "\nusage: pin add <cmd> | pin rm <n|cmd> | pin clear"
                    )
                } else {
                    terminalView.appendOutput(
                        "pinned drawer commands (${current.size}/${ScarletPrefs.MAX_PINNED_DRAWER_CMDS}):\n" +
                            current.withIndex().joinToString("\n") { "  [${it.index + 1}] ${it.value}" }
                    )
                }
            }
            low == "clear" -> {
                prefs.savePinnedDrawerCommands(emptyList())
                terminalView.appendOutput("[ok] cleared pinned commands (drawer reverts to safe defaults)")
            }
            low.startsWith("add ") -> {
                val cmd = trimmed.substring(4).trim()
                if (cmd.isEmpty() || cmd.length > ScarletPrefs.MAX_PINNED_CMD_LEN) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseInvalidArg(
                                rawLine = "pin add $cmd",
                                badTok = cmd.ifEmpty { "<empty>" },
                                why = "pinned command must be 1..${ScarletPrefs.MAX_PINNED_CMD_LEN} chars.",
                                hint = "example: pin add msgs wa"
                            )
                        )
                    )
                    return
                }
                if (current.size >= ScarletPrefs.MAX_PINNED_DRAWER_CMDS) {
                    terminalView.appendOutput("[err] max ${ScarletPrefs.MAX_PINNED_DRAWER_CMDS} pinned commands — run `pin rm <n>` first")
                    return
                }
                if (cmd in current) {
                    terminalView.appendOutput("[ok] already pinned: $cmd")
                    return
                }
                current.add(cmd)
                prefs.savePinnedDrawerCommands(current)
                terminalView.appendOutput("[ok] pinned [${current.size}]: $cmd")
            }
            low.startsWith("rm ") -> {
                val target = trimmed.substring(3).trim()
                val idx = target.toIntOrNull()?.minus(1)
                val removed = when {
                    idx != null && idx in current.indices -> current.removeAt(idx)
                    else -> {
                        val pos = current.indexOfFirst { it.equals(target, ignoreCase = true) }
                        if (pos >= 0) current.removeAt(pos) else null
                    }
                }
                if (removed == null) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseStaleIndex("pin rm $target", target, "pin list")
                        )
                    )
                } else {
                    prefs.savePinnedDrawerCommands(current)
                    terminalView.appendOutput("[ok] unpinned: $removed")
                }
            }
            else -> {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseUnknownSubcommand(
                            "pin $trimmed", "pin", trimmed.substringBefore(' '), listOf("list", "add", "rm", "clear")
                        )
                    )
                )
            }
        }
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

    private fun showLockScreen(title: String = "SCARLET :: LOCKED", purpose: String? = null) {
        closeOverlays()
        clearPendingMatches()
        lockView.setChallenge(prefs.getOrCreateChallenge(), title = title, purpose = purpose)
        lockView.visibility = View.VISIBLE
        terminalView.visibility = View.GONE
    }

    private fun showTerminalUnlocked() {
        lockView.visibility = View.GONE
        terminalView.visibility = View.VISIBLE
        if (pendingTermuxResults.isNotEmpty()) {
            val drained = pendingTermuxResults.toList()
            pendingTermuxResults.clear()
            for (r in drained) terminalView.appendOutput(r)
        }
    }

    private fun promptGate(gate: PendingGate, purpose: String) {
        pendingGateAction = gate
        showLockScreen(title = "SCARLET :: GATE", purpose = purpose)
    }

    private fun launchAppWithGateCheck(app: InstalledApp) {
        if (actions.isEffectivelyGated(app.packageName, prefs.getGatedPackages(), prefs.autoGateGames, prefs.getTempUnlocks())) {
            promptGate(
                PendingGate.LaunchApp(app),
                "UNLOCK TO OPEN: ${app.label.lowercase(Locale.ROOT)}"
            )
            return
        }
        handleOpenResult(actions.launchApp(app), "open")
    }

    private fun refreshTelemetry() {
        val t = clockFmt.format(Date())
        val bat = actions.batteryPercent()
        val charging = actions.isCharging()
        val net = actions.networkLabel()
        val (rxBps, txBps) = actions.sampleNetSpeed()
        val speed = actions.formatCompactSpeed(rxBps, txBps, online = (net != "OFF"))
        lastSpeedLabel = speed
        val audio = actions.audioOutputBadge()
        val ringer = actions.ringerBadge()
        val hotspotOn = actions.isHotspotOn()
        val wiredOn = actions.wiredHeadsetConnected()
        lockView.updateStatus(t, bat, charging, net, audio)
        terminalView.updateTelemetry(t, bat, charging, net, speed, audio, ringer, hotspotOn, wiredOn)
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
        val tmpMap = prefs.getTempUnlocks()
        if (tmpMap.isNotEmpty()) {
            val activeTmp = tmpMap.entries.filter { it.value > now }.minByOrNull { it.value }
            if (activeTmp != null) {
                val remSec = ((activeTmp.value - now) / 1000L).coerceAtLeast(0L)
                val lbl = actions.appLabelForPackage(activeTmp.key).lowercase(Locale.ROOT).take(12)
                parts.add(String.format(Locale.US, "TMP %s %02d:%02d", lbl, remSec / 60L, remSec % 60L))
            } else {
                checkExpiredTempUnlocks()
            }
        }
        terminalView.updateHudBanner(if (parts.isEmpty()) null else parts.joinToString("  |  "))
    }

    private fun unlockToShell() {
        val gate = pendingGateAction
        pendingGateAction = null
        prefs.isLocked = false
        prefs.lastUnlockEpochMs = System.currentTimeMillis()
        prefs.unlockCount = prefs.unlockCount + 1
        prefs.regenerateChallenge()
        terminalView.alpha = if (ScarletPalette.animationsEnabled(this)) 0f else 1f
        showTerminalUnlocked()
        if (ScarletPalette.animationsEnabled(this)) {
            terminalView.animate().alpha(1f).setDuration(120L).start()
        }
        when (gate) {
            is PendingGate.LaunchApp -> {
                terminalView.appendOutput("[ok] gate unlocked — launching ${gate.app.label.lowercase(Locale.ROOT)}...")
                handleOpenResult(actions.launchApp(gate.app), "open")
            }
            is PendingGate.NormalHome -> {
                terminalView.appendOutput("[ok] gate unlocked — opening launcher picker...")
                if (!actions.openHomeSettings()) terminalView.appendOutput("[err] home picker unavailable")
            }
            is PendingGate.ShowGates -> {
                printGatedAppsRevealed()
            }
            is PendingGate.AllowApp -> {
                applyGateChange(add = false, app = gate.app)
            }
            is PendingGate.AllowPackage -> {
                val set = prefs.getGatedPackages()
                set.remove(gate.pkg)
                prefs.saveGatedPackages(set)
                terminalView.appendOutput("[ok] allowed: ${gate.pkg} (no string needed)")
            }
            is PendingGate.TempAllowApp -> {
                val expiry = System.currentTimeMillis() + gate.mins * 60_000L
                val map = prefs.getTempUnlocks()
                map[gate.app.packageName] = expiry
                prefs.saveTempUnlocks(map)
                val label = gate.app.label.lowercase(Locale.ROOT)
                ScarletTempReturnReceiver.schedule(this, gate.app.packageName, label, expiry)
                refreshHudBanner()
                terminalView.appendOutput("[ok] temp unlocked $label for ${gate.mins}m — auto-returns on expiry")
                handleOpenResult(actions.launchApp(gate.app), "open")
            }
            is PendingGate.DisableAutoGateGames -> {
                prefs.autoGateGames = false
                applyPreferences()
                terminalView.appendOutput("[ok] auto-gate games = OFF")
            }
            is PendingGate.AllowCategory -> {
                val set = prefs.getGatedPackages()
                val before = set.size
                set.removeAll(gate.pkgs)
                prefs.saveGatedPackages(set)
                val removed = (before - set.size).coerceAtLeast(0)
                if (gate.disableGames) prefs.autoGateGames = false
                applyPreferences()
                terminalView.appendOutput("[ok] category '${gate.cat}' ungated ($removed removed${if (gate.disableGames) ", auto-gate games = OFF" else ""})")
            }
            is PendingGate.WeakenLockLen -> {
                prefs.challengeLength = gate.newLen
                prefs.regenerateChallenge()
                applyPreferences()
                terminalView.appendOutput("[ok] lock challenge length = ${gate.newLen} chars")
            }
            is PendingGate.SetRelockOff -> {
                prefs.relockPolicy = "off"
                applyPreferences()
                terminalView.appendOutput("[ok] relock policy = off")
            }
            is PendingGate.ImportBackup -> {
                launchImportBackupPicker()
            }
            null -> {
                terminalView.appendOutput("[ok] unlocked (#${prefs.unlockCount})")
            }
        }
        queuedLockedShare?.let {
            queuedLockedShare = null
            presentSharePrompt(it)
        }
        if (!prefs.onboardingDone) showOnboarding()
        maybeAutoCheckUpdate()
    }

    private fun engageLock() {
        closeOverlays()
        clearPendingMatches()
        pendingGateAction = null
        prefs.isLocked = true
        lockView.setChallenge(prefs.getOrCreateChallenge(), title = "SCARLET :: LOCKED", purpose = null)
        lockView.alpha = if (ScarletPalette.animationsEnabled(this)) 0f else 1f
        terminalView.visibility = View.GONE
        lockView.visibility = View.VISIBLE
        if (ScarletPalette.animationsEnabled(this)) {
            lockView.animate().alpha(1f).setDuration(120L).start()
        }
    }

    private fun switchToSession(targetIdx: Int) {
        if (targetIdx !in sessions.indices || targetIdx == activeSessionIdx) return
        clearPendingMatches()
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
                clearPendingMatches()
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
            "prev" -> {
                if (sessions.size < 2) {
                    terminalView.appendOutput("only 1 session open (run `tab new`)")
                } else {
                    switchToSession((activeSessionIdx - 1 + sessions.size) % sessions.size)
                }
            }
            "clear" -> {
                historyCursor = history.size
                terminalView.clearLog()
                terminalView.appendOutput("[ok] cleared session ${activeSessionIdx + 1} scrollback")
            }
            "close" -> {
                if (sessions.size <= 1) {
                    terminalView.appendOutput("[warn] cannot close last session")
                } else {
                    clearPendingMatches()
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
                terminalView.appendOutput("sessions: $desc  (tab new|next|prev|close|clear [1..5]|list|<1..5>)")
            }
            else -> {
                if (arg.startsWith("clear ")) {
                    val idx = (arg.removePrefix("clear ").trim().toIntOrNull() ?: 0) - 1
                    val badIdx = arg.removePrefix("clear ").trim()
                    if (idx !in sessions.indices) {
                        terminalView.appendDiagnostic(
                            ScarletDiagnostics.format(
                                ScarletDiagnostics.diagnoseStaleIndex("tab clear $badIdx", badIdx, "tab list")
                            )
                        )
                    } else if (idx == activeSessionIdx) {
                        historyCursor = history.size
                        terminalView.clearLog()
                        terminalView.appendOutput("[ok] cleared session ${idx + 1} scrollback")
                    } else {
                        sessions[idx] = TerminalView.SessionState()
                        terminalView.appendOutput("[ok] cleared session ${idx + 1} scrollback (other tabs untouched)")
                    }
                    return
                }
                val idx = (arg.toIntOrNull() ?: 0) - 1
                if (idx !in sessions.indices) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseUnknownSubcommand(
                                "tab $arg", "tab", arg, listOf("new", "next", "prev", "clear", "close", "list")
                            )
                        )
                    )
                }
            }
        }
    }

    private fun clearPendingMatches() {
        if (pendingMatches.isNotEmpty() || pendingContacts.isNotEmpty() || pendingShareText != null || pendingConfirmCmd != null || pendingCmdGuide || pendingPermRetry != null) {
            pendingMatches = emptyList()
            pendingContacts = emptyList()
            pendingContactMsg = ""
            pendingContactAliasQuery = ""
            pendingTempMins = 0
            pendingShareText = null
            pendingConfirmCmd = null
            pendingCmdGuide = false
            pendingPermRetry = null
            pendingMode = "open"
            terminalView.setContextHint(null)
            terminalView.setContextActions(emptyList())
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
                val btns = result.matches.indices.map { i -> "[${i + 1}]" to "${i + 1}" } + listOf("CANCEL" to "cancel")
                terminalView.setContextActions(btns)
            }
            is OpenResult.NotFound -> {
                clearPendingMatches()
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseAppNotInstalled(result.query, result.query)
                    )
                )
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
            val lowerTrim = trimmed.lowercase(Locale.ROOT)
            val isReplySensitive = lowerTrim.startsWith("reply ") || lowerTrim.startsWith("comm.reply ")
            val isPaySensitive = lowerTrim.startsWith("pay ") && trimmed.contains('@')
            val displayCmd = when {
                isReplySensitive -> {
                    val rid = trimmed.split(Regex("\\s+"), limit = 3).getOrNull(1).orEmpty()
                    val verb = trimmed.split(Regex("\\s+"), limit = 2)[0]
                    "$verb $rid ***"
                }
                isPaySensitive -> "pay [upi://pay]"
                else -> trimmed
            }
            val histCmd = when {
                isReplySensitive -> {
                    val rid = trimmed.split(Regex("\\s+"), limit = 3).getOrNull(1).orEmpty()
                    val verb = trimmed.split(Regex("\\s+"), limit = 2)[0]
                    "$verb $rid"
                }
                isPaySensitive -> "pay"
                else -> trimmed
            }
            terminalView.appendCommand(displayCmd)
            if (history.isEmpty() || history.last() != histCmd) {
                history.add(histCmd)
                if (history.size > 40) history.removeAt(0)
                prefs.saveHistory(history)
            }
            historyCursor = history.size
        }

        val lowCmd = trimmed.lowercase(Locale.ROOT)
        if (lowCmd == "preset" || lowCmd.startsWith("preset ")) {
            val arg = if (trimmed.contains(' ')) trimmed.substringAfter(' ').trim() else ""
            handlePresetCommand(arg)
            return
        }
        if (lowCmd == "pin" || lowCmd.startsWith("pin ")) {
            val arg = if (trimmed.contains(' ')) trimmed.substringAfter(' ').trim() else ""
            handlePinCommand(arg)
            return
        }
        if (lowCmd == "copy" || lowCmd.startsWith("copy ")) {
            val arg = if (trimmed.contains(' ')) trimmed.substringAfter(' ').trim() else "last"
            val result = terminalView.getCopyableOutput(arg)
            if (result == null) {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseStaleIndex(trimmed, arg, "stats | df | = 2+2")
                    )
                )
            } else {
                val (textToCopy, desc) = result
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                if (cm != null) {
                    val clip = android.content.ClipData.newPlainText("Scarlet", textToCopy)
                    cm.setPrimaryClip(clip)
                    val preview = textToCopy.replace('\n', ' ').take(36)
                    terminalView.appendOutput("[ok] copied $desc (${textToCopy.length}B): $preview")
                } else {
                    terminalView.appendOutput("[err] clipboard unavailable")
                }
            }
            return
        }
        if (trimmed.equals("msgs", ignoreCase = true) || trimmed.equals("msg", ignoreCase = true)) {
            handleNotifCommand("__msgs__")
            return
        }
        if (lowCmd.startsWith("msgs ") || lowCmd.startsWith("msg ")) {
            val sub = lowCmd.substringAfter(' ').trim()
            val mappedFilter = when (sub) {
                "wa", "whatsapp" -> "whatsapp"
                "tg", "telegram" -> "telegram"
                "sms", "mms" -> "messaging"
                "mail", "gmail" -> "gmail"
                else -> sub
            }
            val list = ScarletNotifService.list(
                context = this,
                filter = mappedFilter,
                packagesFilter = if (sub in setOf("wa", "whatsapp", "tg", "telegram", "sms", "mms", "mail", "gmail")) ScarletNotifService.MESSAGING_PKGS else null,
                prioritizeChat = false
            )
            if (list.isEmpty()) {
                terminalView.appendOutput("no active messages matching `$sub`")
            } else {
                val sb = StringBuilder()
                for (n in list) {
                    val replyBadge = if (n.hasReply) " [R]" else ""
                    val snippet = listOf(n.title, n.text).filter { it.isNotEmpty() }.joinToString(": ").take(72)
                    sb.append("  [${n.id}]$replyBadge ${n.appLabel} — $snippet\n")
                }
                sb.append("  tip: reply <id> <text> (RAM-only)")
                terminalView.appendOutput(sb.toString().trimEnd())
            }
            return
        }

        // Handle pending [y/N] confirmation (for SOS / voice calls / winget-style update)
        val pendingConfirm = pendingConfirmCmd
        if (pendingConfirm != null && depth == 0) {
            val ans = trimmed.lowercase(Locale.ROOT)
            clearPendingMatches()
            if (ans == "y" || ans == "yes") {
                when (pendingConfirm) {
                    "__SOS_EXEC__" -> executeSosConfirmed()
                    "__UPDATE_EXEC__" -> startInAppUpdate(checkOnly = false, bypassCache = false, skipConfirm = true)
                    else -> if (pendingConfirm.startsWith("__RECIPE__:")) {
                        val payload = pendingConfirm.removePrefix("__RECIPE__:")
                        val parts = payload.split("|", limit = 2)
                        val r = recipes.get(parts[0])
                        if (r != null) executeRecipeConfirmed(r, parts.getOrElse(1) { "" }, depth + 1)
                    } else {
                        executeCommand(pendingConfirm, depth = 1)
                    }
                }
            } else {
                terminalView.appendOutput(if (pendingConfirm == "__UPDATE_EXEC__") "update cancelled" else "cancelled")
            }
            return
        }

        // Interactive Command Guide picker — MUST run BEFORE ScarletNative.route()
        // so digits `1`..`6` aren't swallowed by Blood's ACTION_PICK_INDEX (18)!
        if (pendingCmdGuide && depth == 0) {
            pendingCmdGuide = false
            terminalView.setContextHint(null)
            terminalView.setContextActions(emptyList())
            val lowerGuide = trimmed.lowercase(Locale.ROOT)
            when {
                lowerGuide in setOf("0", "q", "cancel", "exit") -> {
                    terminalView.appendOutput("[ok] command guide closed")
                    return
                }
                lowerGuide in setOf("a", "all") -> {
                    terminalView.appendRichLines(ScarletCommandCatalog.buildAllCompact(), persist = false, scrollToTopOfBlock = true)
                    return
                }
                ScarletCommandCatalog.resolveCategoryId(lowerGuide) != null -> {
                    val catId = ScarletCommandCatalog.resolveCategoryId(lowerGuide)!!
                    terminalView.appendRichLines(ScarletCommandCatalog.buildCategory(catId), persist = false, scrollToTopOfBlock = true)
                    return
                }
                // Any real command falls through cleanly and runs immediately!
            }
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

        // Cleanly swallow "cancel" button tap when any picker/share prompt is active
        if (depth == 0 && trimmed.equals("cancel", true) && (pendingMatches.isNotEmpty() || pendingContacts.isNotEmpty() || pendingShareText != null)) {
            clearPendingMatches()
            terminalView.appendOutput("cancelled")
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
            ScarletNative.ACTION_OPEN_APP -> {
                val q = res.message.trim().lowercase(Locale.ROOT)
                if (q == "camera" || q == "cam") {
                    if (actions.launchCamera()) terminalView.appendOutput("launching camera...")
                    else terminalView.appendOutput("[err] camera unavailable")
                } else if (q == "dialer" || q == "phone") {
                    if (actions.launchDialer()) terminalView.appendOutput("opening dialer...")
                    else terminalView.appendOutput("[err] dialer unavailable")
                } else {
                    val (single, multi) = actions.resolveInstalledApp(res.message)
                    when {
                        single != null -> launchAppWithGateCheck(single)
                        multi.isNotEmpty() -> handleOpenResult(OpenResult.Multiple(multi), "open")
                        else -> terminalView.appendDiagnostic(
                            ScarletDiagnostics.format(
                                ScarletDiagnostics.diagnoseAppNotInstalled(trimmed, res.message)
                            )
                        )
                    }
                }
            }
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
                            if (actions.copyToClipboard(share, "Scarlet shared")) {
                                captureClipboardSnapshot()
                                terminalView.appendOutput("[ok] saved to RAM clipboard (`clip`)")
                            } else terminalView.appendOutput("[err] clipboard unavailable")
                        }
                        4 -> {
                            val (_, msg) = actions.runTermuxCommand("printf '%s\\n' '${share.replace("'", "'\\''")}'")
                            terminalView.appendOutput(msg)
                        }
                        5 -> {
                            if (actions.openWebSearch("g", share)) terminalView.appendOutput("searching google...")
                            else terminalView.appendOutput("[err] browser unavailable")
                        }
                        else -> terminalView.appendOutput("share cancelled")
                    }
                } else if (pendingContacts.isNotEmpty() && idx in pendingContacts.indices) {
                    val chosen = pendingContacts[idx]
                    val mode = pendingMode
                    val msg = pendingContactMsg
                    val aliasHint = pendingContactAliasQuery
                    clearPendingMatches()
                    if (mode.startsWith("contact_set:")) {
                        val alias = mode.removePrefix("contact_set:")
                        saveContactAlias(alias, chosen.phone, chosen.name)
                    } else {
                        executeContactAction(mode, chosen, msg, suggestAlias = aliasHint)
                    }
                } else if (pendingMatches.isEmpty() || idx !in pendingMatches.indices) {
                    terminalView.appendOutput("[warn] no pending choice #${res.message} (run `open <query>` first)")
                } else {
                    val chosen = pendingMatches[idx]
                    val mode = pendingMode
                    val tempMins = pendingTempMins
                    clearPendingMatches()
                    when (mode) {
                        "info" -> handleOpenResult(actions.openAppInfo(chosen.packageName), mode)
                        "gate" -> applyGateChange(add = true, app = chosen)
                        "temp_allow" -> promptGate(
                            PendingGate.TempAllowApp(chosen, tempMins.coerceIn(1, 120)),
                            "TEMP UNLOCK ${tempMins.coerceIn(1, 120)}m: ${chosen.label.lowercase(Locale.ROOT)}"
                        )
                        "allow" -> {
                            if (actions.isEffectivelyGated(chosen.packageName, prefs.getGatedPackages(), prefs.autoGateGames)) {
                                promptGate(PendingGate.AllowApp(chosen), "UNLOCK TO ALLOW: ${chosen.label.lowercase(Locale.ROOT)}")
                            } else {
                                terminalView.appendOutput("[ok] ${chosen.label.lowercase(Locale.ROOT)} is already ungated")
                            }
                        }
                        else -> launchAppWithGateCheck(chosen)
                    }
                }
            }
            ScarletNative.ACTION_UPDATE -> {
                val mode = res.message
                when (mode) {
                    "check" -> startInAppUpdate(checkOnly = true, bypassCache = false, skipConfirm = true)
                    "fresh" -> startInAppUpdate(checkOnly = true, bypassCache = true, skipConfirm = true)
                    "yes" -> startInAppUpdate(checkOnly = false, bypassCache = false, skipConfirm = true)
                    "log" -> handleUpdateLogCommand()
                    else -> startInAppUpdate(checkOnly = true, bypassCache = false, skipConfirm = false)
                }
            }
            ScarletNative.ACTION_APPS -> terminalView.appendOutput(
                actions.formatAppsList(
                    res.message.takeIf { it.isNotEmpty() },
                    prefs.getGatedPackages(),
                    prefs.autoGateGames
                )
            )
            ScarletNative.ACTION_SETTINGS -> {
                if (actions.openSettings()) terminalView.appendOutput("opening device settings...")
                else terminalView.appendOutput("[err] device settings unavailable")
            }
            ScarletNative.ACTION_SETTINGS_PANEL -> {
                val panelArg = res.message.trim().lowercase(Locale.ROOT)
                val parts = panelArg.split(Regex("\\s+"), limit = 2)
                val target = parts[0]
                val desiredState = parts.getOrNull(1)
                if (desiredState in setOf("on", "off") && target in setOf("wifi", "data", "bt")) {
                    val enable = desiredState == "on"
                    val svcCmd = when (target) {
                        "wifi" -> "svc wifi ${if (enable) "enable" else "disable"}"
                        "data" -> "svc data ${if (enable) "enable" else "disable"}"
                        else -> "svc bluetooth ${if (enable) "enable" else "disable"}"
                    }
                    val appCtx = applicationContext
                    if (ScarletShizuku.isInstalled(this)) {
                        terminalView.appendOutput("toggling $target ${desiredState!!.uppercase(Locale.ROOT)} via Shizuku...")
                        Thread {
                            val out = ScarletShizuku.run(appCtx, svcCmd, actions)
                            runOnUiThread {
                                if (destroyedFlag) return@runOnUiThread
                                if (out.startsWith("[ok]")) {
                                    terminalView.appendOutput("[ok] $target = ${desiredState.uppercase(Locale.ROOT)}")
                                } else {
                                    terminalView.appendOutput("[warn] $out")
                                    if (!actions.openSettingsPanel(panelArg)) {
                                        terminalView.appendOutput("[err] $target panel unavailable")
                                    }
                                }
                            }
                        }.start()
                    } else {
                        if (actions.openSettingsPanel(panelArg)) {
                            terminalView.appendOutput("[warn] Android requires manual toggle — opened $target panel (or enable Shizuku)")
                        } else terminalView.appendOutput("[err] $target panel unavailable")
                    }
                } else {
                    if (actions.openSettingsPanel(panelArg)) {
                        val extra = when {
                            target == "hotspot" && desiredState != null -> " (hotspot requires manual toggle)"
                            desiredState != null -> " (toggle $desiredState manually)"
                            else -> ""
                        }
                        terminalView.appendOutput("opening $target panel...$extra")
                    } else terminalView.appendOutput("[err] $target panel unavailable")
                }
            }
            ScarletNative.ACTION_HOME_SETTINGS -> promptGate(PendingGate.NormalHome, "UNLOCK: normal home")
            ScarletNative.ACTION_IME_SETTINGS -> {
                if (actions.openImeSettings()) terminalView.appendOutput("enable 'Scarlet Hacker Keyboard' in settings")
                else terminalView.appendOutput("[err] keyboard settings unavailable")
            }
            ScarletNative.ACTION_KB_MODE -> handleKbCommand(res.message)
            ScarletNative.ACTION_LOCKLEN -> {
                val n = res.message.toIntOrNull()
                if (n != null && n in 12..64) {
                    if (n < prefs.challengeLength) {
                        promptGate(PendingGate.WeakenLockLen(n), "UNLOCK TO SHRINK: locklen $n")
                    } else {
                        prefs.challengeLength = n
                        prefs.regenerateChallenge()
                        terminalView.appendOutput("[ok] lock challenge length = $n chars")
                    }
                } else terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseInvalidArg(
                            trimmed, res.message,
                            "lock length must be between 12 and 64 characters.",
                            "ex: locklen 32"
                        )
                    )
                )
            }
            ScarletNative.ACTION_RELOCK -> {
                if (res.message == "status") {
                    terminalView.appendOutput("relock policy: ${prefs.relockPolicy} (usage: relock gate|screen-strict|screen|5m|15m|30m|off)")
                } else if (res.message == "off" && prefs.relockPolicy != "off") {
                    promptGate(PendingGate.SetRelockOff, "UNLOCK TO DISABLE: auto-relock")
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
                else terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseInvalidArg(
                            trimmed, res.message,
                            "invalid math expression.",
                            "ex: = 240*1.18  or  = 18% of 4500"
                        )
                    )
                )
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
                    promptGate(PendingGate.ImportBackup, "UNLOCK TO IMPORT: backup json")
                }
            }
            ScarletNative.ACTION_SCRIPT -> handleScriptCommand(res.message, depth)
            ScarletNative.ACTION_CALL -> handleContactCommand("call", res.message, "")
            ScarletNative.ACTION_CONTACT -> handleContactCommand("contact", res.message, "")
            ScarletNative.ACTION_SMS -> {
                val p = res.message.split(Regex("\\s+"), limit = 2)
                handleContactCommand("sms", p.getOrNull(0).orEmpty(), p.getOrNull(1).orEmpty())
            }
            ScarletNative.ACTION_WA -> {
                val p = res.message.split(Regex("\\s+"), limit = 2)
                handleContactCommand("wa", p.getOrNull(0).orEmpty(), p.getOrNull(1).orEmpty())
            }
            ScarletNative.ACTION_NOTIF -> handleNotifCommand(res.message)
            ScarletNative.ACTION_VOICE -> {
                val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "SCARLET command...")
                }
                runCatching { startActivityForResult(intent, REQ_VOICE_INPUT) }
                    .onFailure { terminalView.appendOutput("[err] speech recognizer unavailable") }
            }
            ScarletNative.ACTION_SHIZUKU -> {
                val cmdStr = res.message
                val appCtx = applicationContext
                val isMeta = cmdStr.trim().lowercase(Locale.ROOT) in setOf("status", "setup")
                if (!isMeta) terminalView.appendOutput("running sh: $cmdStr")
                Thread {
                    val out = ScarletShizuku.run(appCtx, cmdStr, actions)
                    runOnUiThread { if (!destroyedFlag) terminalView.appendOutput(out) }
                }.start()
            }
            ScarletNative.ACTION_SOS -> handleSosCommand(res.message)
            ScarletNative.ACTION_PAY -> handlePayCommand(res.message)
            ScarletNative.ACTION_SCAN -> terminalView.appendOutput(
                actions.launchPaymentScanner(res.message.takeIf { it.isNotBlank() }, prefs.defaultPayPkg)
            )
            ScarletNative.ACTION_REPLY -> handleReplyCommand(res.message)
            ScarletNative.ACTION_NORMAL -> promptGate(PendingGate.NormalHome, "UNLOCK: normal home")
            ScarletNative.ACTION_GATE -> handleGateCommand(res.message)
            ScarletNative.ACTION_PROMPT -> handlePromptCommand(res.message)
            ScarletNative.ACTION_COMMANDS -> handleCommandsGuide(res.message)
            ScarletNative.ACTION_CMD -> handleCmdRecipe(res.message, depth)
            ScarletNative.ACTION_TERMUX -> handleTermuxCommand(res.message)
            ScarletNative.ACTION_MEDIA -> terminalView.appendOutput(actions.handleMediaCommand(res.message))
            ScarletNative.ACTION_ALARM -> handleAlarmCommand(res.message)
            ScarletNative.ACTION_USAGE -> handleUsageCommand(res.message)
            ScarletNative.ACTION_CLIP -> handleClipCommand(res.message)
            ScarletNative.ACTION_FILES -> handleFilesCommand(res.message)
            ScarletNative.ACTION_HISTORY -> handleHistoryCommand(res.message)
            ScarletNative.ACTION_TEMP_ALLOW -> handleTempAllowCommand(res.message)
            ScarletNative.ACTION_NET -> {
                val netArg = res.message
                val appCtx = applicationContext
                terminalView.appendOutput("running ${netArg.substringBefore(' ')}...")
                Thread {
                    val out = ScarletNetTools.run(appCtx, actions, netArg)
                    runOnUiThread { if (!destroyedFlag) terminalView.appendOutput(out) }
                }.start()
            }
            ScarletNative.ACTION_DEV -> {
                val dr = ScarletDevTools.run(this, res.message)
                if (dr.sensitive) terminalView.appendSensitiveOutput(dr.text)
                else terminalView.appendOutput(dr.text)
            }
            ScarletNative.ACTION_STORAGE -> {
                if (res.message == "clean") {
                    terminalView.appendOutput(ScarletStorage.cleanCache(this))
                } else {
                    terminalView.appendOutput(ScarletStorage.report(this, actions))
                }
            }
            ScarletNative.ACTION_TEXT -> {
                if (trimmed.equals("sysinfo", true) || trimmed.equals("si", true)) {
                    terminalView.appendOutput(actions.sysInfoLines(prefs))
                } else if (trimmed == "?" || trimmed.equals("help", true)) {
                    handleCommandsGuide("")
                } else terminalView.appendOutput(res.message)
            }
            ScarletNative.ACTION_UNKNOWN -> {
                val msg = res.message
                if (msg.startsWith("usage:", ignoreCase = true)) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseMissingArg(trimmed, msg))
                    )
                } else {
                    val allCands = buildDiagnosticCandidates()
                    val diag = ScarletDiagnostics.diagnoseUnknownCommand(trimmed, allCands) { q, c ->
                        ScarletNative.fuzzyScore(q, c) ?: 0
                    }
                    terminalView.appendDiagnostic(ScarletDiagnostics.format(diag))
                }
            }
            else -> terminalView.appendOutput("[err] ${res.message}")
        }

        terminalView.setFallbackBadge(!ScarletNative.isNativeReady)
    }

    private fun launchImportBackupPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        runCatching { startActivityForResult(intent, REQ_IMPORT_BACKUP) }
            .onFailure { terminalView.appendOutput("[err] file picker unavailable") }
    }

    private fun buildDiagnosticCandidates(): List<String> {
        val out = mutableListOf<String>()
        for (e in ScarletCommandCatalog.ENTRIES) {
            out.add(e.name)
            out.addAll(e.aliases)
        }
        out.addAll(prefs.getAliases().keys)
        out.addAll(prefs.getMacros().keys)
        out.addAll(recipes.allIds())
        out.addAll(listOf("msgs", "msg", "copy", "wifi", "bt", "data", "hotspot", "airplane", "location", "dnd", "display", "sound"))
        return out
    }

    private fun handleAliasCommand(fullCmd: String, arg: String) {
        val isUnalias = fullCmd.lowercase(Locale.ROOT).startsWith("unalias")
        val map = prefs.getAliases()
        if (isUnalias) {
            val k = arg.trim()
            if (map.remove(k) != null) {
                prefs.saveAliases(map)
                terminalView.invalidateCompletionsCache()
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
        terminalView.invalidateCompletionsCache()
        terminalView.appendOutput("[ok] alias $k -> $v")
    }

    private fun handleMacroCommand(fullCmd: String, arg: String) {
        val isUnmacro = fullCmd.lowercase(Locale.ROOT).startsWith("unmacro")
        val map = prefs.getMacros()
        if (isUnmacro) {
            val k = arg.trim()
            if (map.remove(k) != null) {
                prefs.saveMacros(map)
                terminalView.invalidateCompletionsCache()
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
        terminalView.invalidateCompletionsCache()
        terminalView.appendOutput("[ok] macro $k -> $v")
    }

    private fun handleScriptCommand(arg: String, callerDepth: Int = 0) {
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
                    onCommand = { cmd, nextDepth -> executeCommand(cmd, depth = nextDepth) },
                    callerDepth = callerDepth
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

    private fun saveContactAlias(aliasRaw: String, phone: String, label: String) {
        val alias = aliasRaw.trim().lowercase(Locale.ROOT)
        val cleanPhone = ScarletContacts.normalizeNumber(phone)
        if (alias.isEmpty() || alias.length > 32 || alias.contains(' ') || cleanPhone.isEmpty()) {
            terminalView.appendOutput("[err] usage: contact set <alias> <number|name>")
            return
        }
        val cleanLabel = label.trim().ifBlank { alias }.take(40)
        val map = prefs.getContactAliases()
        map[alias] = "$cleanPhone|$cleanLabel"
        prefs.saveContactAliases(map)
        terminalView.appendOutput("[ok] contact alias '$alias' -> $cleanLabel ($cleanPhone)")
    }

    private fun resolveContactAlias(aliasRaw: String): ContactEntry? {
        val key = aliasRaw.trim().lowercase(Locale.ROOT)
        val stored = prefs.getContactAliases()[key] ?: return null
        val parts = stored.split('|', limit = 2)
        val phone = parts.getOrNull(0)?.trim().orEmpty()
        if (phone.isEmpty()) return null
        val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { key }
        return ContactEntry(name = label, phone = phone, isExactMatch = true)
    }

    private fun handleContactCommand(mode: String, target: String, msg: String) {
        val q = target.trim()
        if (mode == "contact") {
            val lowerQ = q.lowercase(Locale.ROOT)
            when {
                lowerQ == "list" || lowerQ == "ls" -> {
                    val map = prefs.getContactAliases()
                    if (map.isEmpty()) {
                        terminalView.appendOutput("no contact aliases (usage: contact set mom +919876543210)")
                    } else {
                        val lines = map.entries.sortedBy { it.key }.joinToString("\n") { (k, v) ->
                            val p = v.split('|', limit = 2)
                            "  ${k.padEnd(12)} -> ${p.getOrElse(1) { k }} (${p[0]})"
                        }
                        terminalView.appendOutput("contact aliases (${map.size}):\n$lines")
                    }
                    return
                }
                lowerQ.startsWith("rm ") || lowerQ.startsWith("del ") -> {
                    val alias = q.substringAfter(' ').trim().lowercase(Locale.ROOT)
                    val map = prefs.getContactAliases()
                    if (map.remove(alias) != null) {
                        prefs.saveContactAliases(map)
                        terminalView.appendOutput("[ok] removed contact alias '$alias'")
                    } else terminalView.appendOutput("[err] contact alias not found: $alias")
                    return
                }
                lowerQ.startsWith("set ") -> {
                    val parts = q.substring(4).trim().split(Regex("\\s+"), limit = 2)
                    val alias = parts.getOrNull(0)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val targetVal = parts.getOrNull(1)?.trim().orEmpty()
                    if (alias.isEmpty() || targetVal.isEmpty() || alias.contains(' ')) {
                        terminalView.appendOutput("[err] usage: contact set <alias> <number|name>")
                        return
                    }
                    if (ScarletContacts.looksLikePhoneNumber(targetVal)) {
                        saveContactAlias(alias, targetVal, alias)
                    } else {
                        if (!ScarletContacts.hasReadContacts(this)) {
                            pendingPermRetry = Triple("contact_set:$alias", targetVal, "")
                            requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), REQ_PERM_CONTACTS)
                            terminalView.appendOutput("[warn] grant Contacts permission to continue `contact set $alias $targetVal`")
                            return
                        }
                        val matches = ScarletContacts.searchContacts(this, targetVal)
                        when {
                            matches.isEmpty() -> terminalView.appendOutput("[err] contact not found: $targetVal")
                            matches.size == 1 -> saveContactAlias(alias, matches[0].phone, matches[0].name)
                            matches.count { it.isExactMatch } == 1 -> {
                                val exact = matches.first { it.isExactMatch }
                                saveContactAlias(alias, exact.phone, exact.name)
                            }
                            else -> {
                                pendingContacts = matches
                                pendingMode = "contact_set:$alias"
                                pendingContactMsg = ""
                                pendingContactAliasQuery = ""
                                val sb = StringBuilder("pick contact to save as '$alias':\n")
                                matches.forEachIndexed { i, c -> sb.append("  [${i + 1}] ${c.name} (${c.phone})\n") }
                                terminalView.appendOutput(sb.toString().trimEnd())
                                terminalView.setContextHint("save '$alias': pick [1-${matches.size}] or ESC to cancel")
                            }
                        }
                    }
                    return
                }
            }
        }

        if (q.isEmpty()) {
            terminalView.appendOutput("[err] usage: $mode <number|name>")
            return
        }
        // 1. Check saved contact alias FIRST (exact instant hit!)
        resolveContactAlias(q)?.let { aliased ->
            executeContactAction(mode, aliased, msg, suggestAlias = "")
            return
        }
        // 2. Direct phone number
        if (ScarletContacts.looksLikePhoneNumber(q)) {
            executeContactAction(mode, ContactEntry(q, q, isExactMatch = true), msg, suggestAlias = "")
            return
        }
        if (mode.startsWith("contact_set:")) {
            val alias = mode.removePrefix("contact_set:")
            handleContactCommand("contact", "set $alias $q", "")
            return
        }
        if (!ScarletContacts.hasReadContacts(this)) {
            pendingPermRetry = Triple(mode, q, msg)
            requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), REQ_PERM_CONTACTS)
            terminalView.appendOutput("[warn] grant Contacts permission to continue `$mode $q`")
            return
        }
        val matches = ScarletContacts.searchContacts(this, q)
        val exactMatches = matches.filter { it.isExactMatch }
        when {
            matches.isEmpty() -> {
                terminalView.appendOutput(
                    "[err] contact not found: $q\n" +
                        "  tip: save permanently with: contact set ${q.lowercase(Locale.ROOT).replace(' ', '_')} <number>"
                )
            }
            // User preference: single match auto-executes immediately (no confirmation prompt!)
            matches.size == 1 -> {
                executeContactAction(mode, matches[0], msg, suggestAlias = "")
            }
            // If multiple matches exist but only ONE is an exact name match, act on that exact contact immediately
            exactMatches.size == 1 -> {
                executeContactAction(mode, exactMatches[0], msg, suggestAlias = "")
            }
            else -> {
                pendingContacts = matches
                pendingMode = mode
                pendingContactMsg = msg
                pendingContactAliasQuery = q.lowercase(Locale.ROOT).replace(' ', '_')
                val sb = StringBuilder("matching contacts (pick target):\n")
                matches.forEachIndexed { i, c -> sb.append("  [${i + 1}] ${c.name} (${c.phone})\n") }
                terminalView.appendOutput(sb.toString().trimEnd())
                terminalView.setContextHint("pick contact [1-${matches.size}] or ESC to cancel")
                val btns = matches.indices.map { i -> "[${i + 1}]" to "${i + 1}" } + listOf("CANCEL" to "cancel")
                terminalView.setContextActions(btns)
            }
        }
    }

    private fun executeContactAction(mode: String, c: ContactEntry, msg: String, suggestAlias: String = "") {
        when (mode) {
            "contact" -> terminalView.appendOutput("  name   ${c.name}\n  phone  ${c.phone}")
            "call" -> {
                if (ScarletContacts.dialOrCall(this, c.phone)) {
                    terminalView.appendOutput("calling ${c.name} (${c.phone})...")
                } else terminalView.appendOutput("[err] dialer unavailable")
            }
            "sms" -> {
                if (ScarletContacts.openSmsCompose(this, c.phone, msg)) {
                    terminalView.appendOutput("opening sms to ${c.name}...")
                } else terminalView.appendOutput("[err] sms app unavailable")
            }
            "wa" -> {
                if (!c.phone.startsWith("+")) {
                    terminalView.appendOutput("[warn] tip: include country code (e.g. +91...) for wa.me")
                }
                if (ScarletContacts.openWhatsApp(this, c.phone, msg)) {
                    terminalView.appendOutput("opening whatsapp to ${c.name}...")
                } else terminalView.appendOutput("[err] whatsapp unavailable")
            }
        }
        if (suggestAlias.isNotEmpty() && !prefs.getContactAliases().containsKey(suggestAlias)) {
            terminalView.appendOutput("  tip: remember permanently -> contact set $suggestAlias ${c.phone}")
        }
    }

    private fun printNotifSetupGuide() {
        terminalView.appendDiagnostic(
            ScarletDiagnostics.format(
                ScarletDiagnostics.diagnosePermission("msgs", "Notification Listener ('Scarlet Notifications')", "notif setup")
            )
        )
    }

    private fun handleNotifCommand(arg: String) {
        val trimmed = arg.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower == "setup") {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { terminalView.appendOutput("[err] notification settings unavailable") }
            terminalView.appendOutput("enable 'Scarlet Notifications' in settings")
            return
        }
        if (!ScarletNotifService.isEnabled(this)) {
            printNotifSetupGuide()
            return
        }
        if (lower == "clear") {
            val ok = ScarletNotifService.clearAll()
            terminalView.appendOutput(if (ok) "[ok] cleared all notifications" else "[err] unable to clear")
            return
        }
        if (lower.startsWith("clear ")) {
            val id = lower.removePrefix("clear ").trim().toIntOrNull()
            if (id != null && ScarletNotifService.clearIndex(this, id)) {
                terminalView.appendOutput("[ok] dismissed notification #$id")
            } else terminalView.appendOutput("[err] notification not found")
            return
        }
        val isMsgsOnly = lower == "__msgs__"
        val filter = if (isMsgsOnly || lower == "list" || lower.isEmpty()) null else trimmed
        val list = ScarletNotifService.list(
            context = this,
            filter = filter,
            packagesFilter = if (isMsgsOnly) ScarletNotifService.MESSAGING_PKGS else null,
            prioritizeChat = isMsgsOnly
        )
        if (list.isEmpty()) {
            terminalView.appendOutput(
                if (isMsgsOnly) "no unread messages (WhatsApp/SMS/Telegram/Signal/Gmail — live notifications only)"
                else "no unread notifications"
            )
        } else {
            val sb = StringBuilder()
            if (isMsgsOnly && list.none { it.pkg in ScarletNotifService.CHAT_SMS_PKGS }) {
                sb.append("  (no active WhatsApp/Telegram/SMS — showing newest Gmail below)\n")
            }
            for (n in list) {
                val replyBadge = if (n.hasReply) " [R]" else ""
                val snippet = listOf(n.title, n.text).filter { it.isNotEmpty() }.joinToString(": ").take(72)
                sb.append("  [${n.id}]$replyBadge ${n.appLabel} — $snippet\n")
            }
            if (isMsgsOnly) sb.append("  tip: reply <id> <text> (RAM-only) · filter: msgs wa|tg|sms|mail")
            terminalView.appendOutput(sb.toString().trimEnd())
        }
    }

    private fun handlePayCommand(arg: String) {
        val trimmed = arg.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        when {
            trimmed.isEmpty() || lower == "open" -> {
                terminalView.appendOutput(actions.launchUpiApp(null, prefs.defaultPayPkg))
            }
            lower == "list" || lower == "status" -> {
                terminalView.appendOutput(actions.formatUpiStatus(prefs.defaultPayPkg))
            }
            lower in setOf("gpay", "phonepe", "bharatpe", "paytm", "bhim") -> {
                terminalView.appendOutput(actions.launchUpiApp(lower, prefs.defaultPayPkg))
            }
            lower.startsWith("set ") -> {
                val target = trimmed.substring(4).trim()
                val resolved = actions.resolveUpiPackage(target)
                if (resolved != null) {
                    prefs.defaultPayPkg = resolved.first
                    terminalView.appendOutput("[ok] default UPI app = ${resolved.second}")
                } else {
                    val installed = actions.installedUpiApps().joinToString(", ") { it.first }
                    val hint = if (installed.isNotEmpty()) " (installed: $installed)" else ""
                    terminalView.appendOutput("[err] UPI app not installed: $target$hint")
                }
            }
            trimmed.contains('@') -> {
                val parts = trimmed.split(Regex("\\s+"), limit = 3)
                val upiId = parts.getOrNull(0).orEmpty()
                val amt = parts.getOrNull(1)
                val note = parts.getOrNull(2)
                val (_, msg) = actions.launchUpiPaymentIntent(upiId, amt, note)
                terminalView.appendOutput(msg)
            }
            else -> {
                terminalView.appendOutput("[err] usage: pay [list|set <app>|<upi@id> [amt] [note]] | gpay | phonepe | paytm | bharatpe | bhim | scan [app]")
            }
        }
    }

    private fun handleReplyCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"), limit = 2)
        val id = parts.getOrNull(0)?.toIntOrNull()
        val body = parts.getOrNull(1)?.trim().orEmpty()
        if (id == null || id <= 0 || body.isEmpty()) {
            terminalView.appendOutput("[err] usage: reply <id> <text>")
            return
        }
        if (!ScarletNotifService.isEnabled(this)) {
            printNotifSetupGuide()
            return
        }
        terminalView.appendOutput(ScarletNotifService.replyToIndex(this, id, body))
    }

    private fun handleCommandsGuide(arg: String) {
        val trimmed = arg.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        when {
            lower.isEmpty() -> {
                pendingCmdGuide = true
                terminalView.appendRichLines(ScarletCommandCatalog.buildMenu(recipes.allIds().size), persist = false, scrollToTopOfBlock = true)
                terminalView.setContextHint("guide: [1-9] category • [A] all • [0] close")
                terminalView.setContextActions(listOf("1 APPS" to "1", "2 GATE" to "2", "3 PAY" to "3", "4 MSG" to "4", "ALL" to "a", "CLOSE" to "0"))
            }
            lower == "a" || lower == "all" -> {
                pendingCmdGuide = false
                terminalView.appendRichLines(ScarletCommandCatalog.buildAllCompact(), persist = false, scrollToTopOfBlock = true)
            }
            ScarletCommandCatalog.resolveCategoryId(lower) != null -> {
                pendingCmdGuide = false
                val catId = ScarletCommandCatalog.resolveCategoryId(lower)!!
                terminalView.appendRichLines(ScarletCommandCatalog.buildCategory(catId), persist = false, scrollToTopOfBlock = true)
            }
            recipes.get(lower) != null -> {
                pendingCmdGuide = false
                terminalView.appendRichLines(ScarletCommandCatalog.buildCustomRecipeManCard(recipes.get(lower)!!), persist = false, scrollToTopOfBlock = true)
            }
            else -> {
                pendingCmdGuide = false
                terminalView.appendRichLines(ScarletCommandCatalog.buildManCard(trimmed), persist = false, scrollToTopOfBlock = true)
            }
        }
    }

    private fun handleKbCommand(arg: String) {
        val trimmed = arg.trim()
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val op = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val valStr = parts.getOrNull(1)?.trim()?.lowercase(Locale.ROOT).orEmpty()
        when (op) {
            "shell", "code" -> {
                val codeMode = op == "code"
                prefs.keyboardMode = if (codeMode) "code" else "shell"
                terminalView.setKeyboardMode(codeMode)
                terminalView.appendOutput("[ok] keyboard = ${prefs.keyboardMode} row")
            }
            "sound" -> {
                if (valStr.isEmpty()) {
                    terminalView.appendOutput("kb sound: ${prefs.kbSound} (presets: ${ScarletSoundEngine.PRESETS.joinToString(" | ")})")
                } else if (valStr in ScarletSoundEngine.PRESETS) {
                    prefs.kbSound = valStr
                    applyPreferences()
                    soundEngine.playKey(ScarletSoundEngine.KEY_ENTER, forcePreview = true)
                    terminalView.appendOutput("[ok] kb sound = $valStr")
                } else {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseInvalidArg(
                                "kb sound $valStr", valStr,
                                "unknown sound preset.",
                                "use: ${ScarletSoundEngine.PRESETS.joinToString(" | ")}"
                            )
                        )
                    )
                }
            }
            "popup" -> {
                when (valStr) {
                    "on" -> { prefs.kbPopup = true; applyPreferences(); terminalView.appendOutput("[ok] kb popup = ON") }
                    "off" -> { prefs.kbPopup = false; applyPreferences(); terminalView.appendOutput("[ok] kb popup = OFF") }
                    else -> terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseInvalidArg(
                                "kb popup $valStr", valStr.ifEmpty { "popup" },
                                "expected 'on' or 'off'.",
                                "ex: kb popup on"
                            )
                        )
                    )
                }
            }
            "status" -> {
                terminalView.appendOutput(
                    "kb status: row=${prefs.keyboardMode}  sound=${prefs.kbSound}  popup=${if (prefs.kbPopup) "on" else "off"}"
                )
            }
            else -> terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnoseUnknownSubcommand(
                        "kb $trimmed", "kb", op, listOf("shell", "code", "sound", "popup", "status")
                    )
                )
            )
        }
    }

    private fun handleCmdRecipe(rawArg: String, callerDepth: Int) {
        val trimmed = rawArg.trim()
        if (trimmed.startsWith("exec:")) {
            val full = trimmed.removePrefix("exec:").trim()
            val parts = full.split(Regex("\\s+"), limit = 2)
            val id = parts[0].lowercase(Locale.ROOT)
            val argsStr = parts.getOrNull(1).orEmpty()
            val r = recipes.get(id)
            if (r == null) {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(ScarletDiagnostics.diagnoseMissingRecipe(full, id))
                )
                return
            }
            runRecipeEntry(r, argsStr, callerDepth)
            return
        }

        val tokens = ScarletRecipes.tokenizeArgs(trimmed)
        val sub = tokens.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        when (sub) {
            "", "--help", "-h", "help" -> {
                terminalView.appendOutput(
                    "usage: cmd <subcommand> [args]\n" +
                        "  cmd ls [cat]                 list recipes (ID | TIER | TYPE | DESC)\n" +
                        "  cmd cats                     list categories + counts\n" +
                        "  cmd cat <id>                 inspect recipe JSON\n" +
                        "  cmd add <cat.name> <type> \"<target>\" [--tier=headless|link|app] [--desc=\"...\"] [--confirm]\n" +
                        "  cmd rm <id>                  delete recipe\n" +
                        "  cmd run <id> [args...]       run recipe (same as typing `<cat.name> [args...]`)\n" +
                        "  cmd seed <pack|all>          seed comm|fin|nav|dev|edu|work|util|all\n" +
                        "  types: uri | share | shortcut | app | macro | sh"
                )
            }
            "ls", "list" -> {
                val catFilter = tokens.getOrNull(1)
                val list = recipes.list(catFilter)
                if (list.isEmpty()) {
                    terminalView.appendOutput(
                        if (catFilter.isNullOrBlank()) "no recipes (run `cmd seed comm`)"
                        else "no recipes in category '$catFilter'"
                    )
                    return
                }
                val rows = mutableListOf<TerminalView.RichLine>()
                rows += TerminalView.RichLine(
                    "ID             TIER     TYPE     DESC",
                    listOf(TerminalView.RichSpan("ID             TIER     TYPE     DESC", TerminalView.SpanRole.HEADER, true))
                )
                for (r in list) {
                    val tierRole = when (r.tier) {
                        "HEADLESS" -> TerminalView.SpanRole.BADGE_OK
                        "LINK" -> TerminalView.SpanRole.BADGE_WARN
                        else -> TerminalView.SpanRole.ALIAS
                    }
                    val spans = listOf(
                        TerminalView.RichSpan(r.id.padEnd(14) + " ", TerminalView.SpanRole.CMD, true),
                        TerminalView.RichSpan(r.tier.padEnd(8) + " ", tierRole, r.tier == "HEADLESS"),
                        TerminalView.RichSpan(r.type.padEnd(8) + " ", TerminalView.SpanRole.ARGS),
                        TerminalView.RichSpan(r.desc, TerminalView.SpanRole.SUMMARY)
                    )
                    rows += TerminalView.RichLine(spans.joinToString("") { it.text }, spans)
                }
                terminalView.appendRichLines(rows, persist = false, scrollToTopOfBlock = true)
            }
            "cats" -> {
                val cats = recipes.categories()
                if (cats.isEmpty()) terminalView.appendOutput("no recipe categories")
                else terminalView.appendOutput(cats.entries.joinToString("\n") { "  ${it.key.padEnd(12)} ${it.value}" })
            }
            "cat", "show" -> {
                val id = tokens.getOrNull(1).orEmpty()
                val r = recipes.get(id)
                if (r == null) terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(ScarletDiagnostics.diagnoseMissingRecipe("cmd $trimmed", id))
                )
                else terminalView.appendOutput(recipes.formatRecipeJson(r))
            }
            "add" -> {
                if (tokens.size < 4) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseMissingArg(
                                "cmd $trimmed",
                                "cmd add <cat.name> <uri|share|shortcut|app|macro|sh> \"<target>\""
                            )
                        )
                    )
                    return
                }
                val id = tokens[1].lowercase(Locale.ROOT)
                val type = tokens[2].lowercase(Locale.ROOT)
                val target = tokens[3]
                if (!ScarletRecipes.isValidId(id)) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseInvalidRecipeId("cmd $trimmed", id))
                    )
                    return
                }
                if (type !in ScarletRecipes.VALID_TYPES) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseInvalidRecipeType("cmd $trimmed", type))
                    )
                    return
                }
                var tier = if (type == "macro" || type == "sh") "HEADLESS" else if (type == "app") "APP" else "LINK"
                var desc = ""
                var confirm = false
                for (flag in tokens.drop(4)) {
                    when {
                        flag.startsWith("--tier=", true) -> {
                            val tv = flag.substring(7).uppercase(Locale.ROOT)
                            if (tv in ScarletRecipes.VALID_TIERS) tier = tv
                        }
                        flag.startsWith("--desc=", true) -> desc = flag.substring(7)
                        flag.equals("--confirm", true) -> confirm = true
                    }
                }
                val (cat, name) = id.split('.', limit = 2)
                val recipe = ScarletRecipes.Recipe(
                    id = id, cat = cat, name = name, type = type, target = target,
                    tier = tier, desc = desc, example = id, confirm = confirm, builtin = false
                )
                if (recipes.put(recipe)) {
                    terminalView.invalidateCompletionsCache()
                    terminalView.appendOutput("[ok] saved recipe $id ($type [$tier])")
                } else {
                    terminalView.appendOutput("[err] failed to save recipe (max 200 reached?)")
                }
            }
            "rm", "del" -> {
                val id = tokens.getOrNull(1).orEmpty().lowercase(Locale.ROOT)
                if (id.isEmpty()) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseMissingArg("cmd $trimmed", "cmd rm <cat.name>"))
                    )
                    return
                }
                if (recipes.remove(id)) {
                    terminalView.invalidateCompletionsCache()
                    terminalView.appendOutput("[ok] removed recipe $id")
                }
                else terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(ScarletDiagnostics.diagnoseMissingRecipe("cmd $trimmed", id))
                )
            }
            "run" -> {
                val id = tokens.getOrNull(1).orEmpty().lowercase(Locale.ROOT)
                val r = recipes.get(id)
                if (r == null) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseMissingRecipe("cmd $trimmed", id))
                    )
                    return
                }
                val argsStr = tokens.drop(2).joinToString(" ")
                runRecipeEntry(r, argsStr, callerDepth)
            }
            "seed" -> {
                val pack = tokens.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty().ifEmpty { "comm" }
                val added = recipes.seedPack(pack)
                if (added >= 0) {
                    val countLabel = if (pack == "all") recipes.allIds().size else recipes.list(pack).size
                    terminalView.appendOutput("[ok] seed '$pack' complete ($added added, $countLabel total)")
                } else {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseUnknownSubcommand(
                                "cmd $trimmed", "cmd seed", pack, ScarletRecipes.PACK_NAMES + "all"
                            )
                        )
                    )
                }
            }
            else -> terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnoseUnknownSubcommand(
                        "cmd $trimmed", "cmd", sub,
                        listOf("ls", "cats", "cat", "add", "rm", "run", "seed")
                    )
                )
            )
        }
    }

    private fun runRecipeEntry(r: ScarletRecipes.Recipe, argsStr: String, callerDepth: Int) {
        if (r.confirm) {
            pendingConfirmCmd = "__RECIPE__:${r.id}|$argsStr"
            terminalView.appendOutput("[warn] confirm running ${r.id}? type y or n")
            terminalView.setContextHint("recipe ${r.id} confirm [y/N] or ESC")
            return
        }
        executeRecipeConfirmed(r, argsStr, callerDepth)
    }

    private fun executeRecipeConfirmed(r: ScarletRecipes.Recipe, argsStr: String, callerDepth: Int) {
        val args = ScarletRecipes.tokenizeArgs(argsStr)
        val gatedSet = prefs.getGatedPackages()
        when (r.type) {
            "uri" -> {
                val uri = ScarletRecipes.substituteTemplate(r.target, args, uriEncode = true)
                val (_, msg) = actions.launchRecipeUri(uri)
                terminalView.appendOutput(msg)
            }
            "share" -> {
                val text = args.joinToString(" ")
                val (_, msg) = actions.launchRecipeShare(r.target, text)
                terminalView.appendOutput(msg)
            }
            "shortcut" -> {
                val parts = r.target.split(':', limit = 2)
                val pkg = parts[0].trim()
                val scQuery = ScarletRecipes.substituteTemplate(parts.getOrElse(1) { "" }, args, uriEncode = false)
                if (actions.isEffectivelyGated(pkg, gatedSet, prefs.autoGateGames, prefs.getTempUnlocks())) {
                    promptGate(PendingGate.LaunchApp(InstalledApp(actions.appLabelForPackage(pkg), pkg)), "UNLOCK TO OPEN: $pkg")
                    return
                }
                val (_, msg) = actions.launchRecipeShortcut(pkg, scQuery)
                terminalView.appendOutput(msg)
            }
            "app" -> {
                val pkg = r.target.trim()
                if (!actions.isPackageInstalled(pkg)) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseAppNotInstalled(r.id, pkg, recipeId = r.id, desc = r.desc)
                        )
                    )
                    return
                }
                if (actions.isEffectivelyGated(pkg, gatedSet, prefs.autoGateGames, prefs.getTempUnlocks())) {
                    promptGate(PendingGate.LaunchApp(InstalledApp(actions.appLabelForPackage(pkg), pkg)), "UNLOCK TO OPEN: ${actions.appLabelForPackage(pkg).lowercase(Locale.ROOT)}")
                    return
                }
                handleOpenResult(actions.launchPackageApp(pkg), "open")
            }
            "macro" -> {
                val expanded = ScarletRecipes.substituteTemplate(r.target, args, uriEncode = false).trim()
                executeCommand(expanded, depth = callerDepth + 1)
            }
            "sh" -> {
                val shCmd = ScarletRecipes.substituteTemplate(r.target, args, uriEncode = false).trim()
                val appCtx = applicationContext
                terminalView.appendOutput("running sh: $shCmd")
                Thread {
                    val out = ScarletShizuku.run(appCtx, shCmd, actions)
                    runOnUiThread { if (!destroyedFlag) terminalView.appendOutput(out) }
                }.start()
            }
        }
    }

    private fun printGatedAppsRevealed() {
        val gated = prefs.getGatedPackages()
        val totalHidden = actions.countGatedInstalled(gated, prefs.autoGateGames)
        val gamesState = if (prefs.autoGateGames) "ON" else "OFF"
        if (gated.isEmpty()) {
            terminalView.appendOutput("explicit blocklist: (empty)  •  auto-gate games: $gamesState ($totalHidden hidden total)")
        } else {
            val lines = gated.sorted().joinToString("\n") { pkg ->
                "  • ${actions.appLabelForPackage(pkg).lowercase(Locale.ROOT)}  ($pkg)"
            }
            terminalView.appendOutput(
                "gated apps (${gated.size} explicit, $totalHidden hidden incl. games):\n" +
                    "$lines\n  auto-gate games: $gamesState  •  normal/home is always gated"
            )
        }
    }

    private fun handleGateCommand(arg: String) {
        val trimmed = arg.trim()
        if (trimmed.isEmpty() || trimmed.equals("list", true)) {
            promptGate(PendingGate.ShowGates, "UNLOCK TO VIEW: gated apps")
            return
        }
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val verb = parts[0].lowercase(Locale.ROOT)
        val query = parts.getOrNull(1)?.trim().orEmpty()
        val queryLower = query.lowercase(Locale.ROOT)
        if (verb == "gate" && queryLower.startsWith("cat ")) {
            val catParts = query.substring(4).trim().split(Regex("\\s+"), limit = 2)
            val cat = catParts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
            val state = catParts.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
            val validCats = setOf("social", "entertainment", "games", "all")
            if (cat !in validCats || state !in setOf("on", "off")) {
                terminalView.appendOutput("[err] usage: gate cat <social|entertainment|games|all> <on|off>")
                return
            }
            if (cat == "games") {
                if (state == "on") {
                    prefs.autoGateGames = true
                    terminalView.appendOutput("[ok] category 'games' gated (auto-gate games = ON)")
                } else if (!prefs.autoGateGames) {
                    terminalView.appendOutput("[ok] auto-gate games is already OFF")
                } else {
                    promptGate(PendingGate.DisableAutoGateGames, "UNLOCK TO DISABLE: auto-gate games")
                }
                return
            }
            val pkgs = actions.installedPackagesForCategory(cat)
            if (state == "on") {
                val set = prefs.getGatedPackages()
                val before = set.size
                set.addAll(pkgs)
                prefs.saveGatedPackages(set)
                if (cat == "all") prefs.autoGateGames = true
                val added = (set.size - before).coerceAtLeast(0)
                terminalView.appendOutput("[ok] category '$cat' gated ($added newly added, ${pkgs.size} matched)")
            } else {
                promptGate(
                    PendingGate.AllowCategory(cat, pkgs, disableGames = (cat == "all")),
                    "UNLOCK TO UNGATE: category $cat"
                )
            }
            return
        }
        if (verb == "gate" && (queryLower == "games" || queryLower == "games on" || queryLower == "games off")) {
            when (queryLower) {
                "games" -> terminalView.appendOutput(
                    "auto-gate games: ${if (prefs.autoGateGames) "ON" else "OFF"} (usage: gate games on|off)"
                )
                "games on" -> {
                    prefs.autoGateGames = true
                    terminalView.appendOutput("[ok] auto-gate games = ON (all games hidden & gated)")
                }
                "games off" -> {
                    if (!prefs.autoGateGames) terminalView.appendOutput("[ok] auto-gate games is already OFF")
                    else promptGate(PendingGate.DisableAutoGateGames, "UNLOCK TO DISABLE: auto-gate games")
                }
            }
            return
        }
        if (query.isEmpty() || (verb != "gate" && verb != "allow")) {
            terminalView.appendOutput("[err] usage: gates | gate <app> | gate games on|off | allow <app>")
            return
        }
        val add = (verb == "gate")
        // Allow direct package name removal even if app was uninstalled (gated!)
        if (!add && query.contains('.') && query in prefs.getGatedPackages()) {
            promptGate(PendingGate.AllowPackage(query), "UNLOCK TO ALLOW: $query")
            return
        }
        val (single, multi) = actions.resolveInstalledApp(query)
        when {
            single != null -> {
                if (add) {
                    applyGateChange(add = true, app = single)
                } else if (actions.isEffectivelyGated(single.packageName, prefs.getGatedPackages(), prefs.autoGateGames)) {
                    promptGate(PendingGate.AllowApp(single), "UNLOCK TO ALLOW: ${single.label.lowercase(Locale.ROOT)}")
                } else {
                    terminalView.appendOutput("[ok] ${single.label.lowercase(Locale.ROOT)} is already ungated")
                }
            }
            multi.isNotEmpty() -> handleOpenResult(OpenResult.Multiple(multi), verb)
            else -> terminalView.appendOutput("[err] app not found: $query")
        }
    }

    private fun applyGateChange(add: Boolean, app: InstalledApp) {
        val set = prefs.getGatedPackages()
        val label = app.label.lowercase(Locale.ROOT)
        if (add) {
            set.add(app.packageName)
            prefs.saveGatedPackages(set)
            terminalView.appendOutput("[ok] gated: $label (${app.packageName})")
        } else {
            val removed = set.remove(app.packageName)
            prefs.saveGatedPackages(set)
            when {
                actions.isGamePackage(app.packageName) && prefs.autoGateGames ->
                    terminalView.appendOutput("[warn] $label is auto-gated as a game — run `gate games off` to ungate games")
                removed ->
                    terminalView.appendOutput("[ok] allowed: $label (opens instantly)")
                else ->
                    terminalView.appendOutput("[ok] $label is already ungated")
            }
        }
    }

    private fun handlePromptCommand(arg: String) {
        val trimmed = arg.trim()
        when (trimmed) {
            "", "status" -> {
                val presets = ScarletPrefs.PROMPT_PRESETS.joinToString("  ")
                terminalView.appendOutput(
                    "prompt symbol: '${prefs.promptSymbol}'\n" +
                        "  presets: $presets\n" +
                        "  usage: prompt <symbol|emoji>  |  prompt reset"
                )
            }
            "reset" -> {
                prefs.promptSymbol = ">"
                applyPreferences()
                terminalView.appendOutput("[ok] prompt reset to '>'")
            }
            else -> {
                val hasPrintable = trimmed.codePoints().anyMatch { it >= 0x20 && it != 0x7F }
                if (!hasPrintable) {
                    terminalView.appendOutput("[err] invalid prompt symbol")
                    return
                }
                val sym = ScarletPrefs.sanitizePromptSymbol(trimmed)
                prefs.promptSymbol = sym
                applyPreferences()
                terminalView.appendOutput("[ok] prompt = $sym")
            }
        }
    }

    private fun handleSosCommand(arg: String) {
        val trimmed = arg.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("set ")) {
            val num = ScarletContacts.normalizeNumber(trimmed.substring(4))
            if (num.isEmpty()) {
                terminalView.appendOutput("[err] usage: sos set <number>")
                return
            }
            prefs.sosNumber = num
            terminalView.appendOutput("[ok] SOS number saved: $num")
            val hasLoc = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasLoc) {
                requestPermissions(
                    arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION),
                    REQ_PERM_SOS
                )
                terminalView.appendOutput("[warn] grant location now so future SOS includes GPS link")
            }
            return
        }
        if (prefs.sosNumber.isBlank()) {
            terminalView.appendOutput("[warn] no SOS number set — run `sos set <number>` first")
            return
        }
        pendingConfirmCmd = "__SOS_EXEC__"
        terminalView.appendOutput("[warn] SEND EMERGENCY SOS to ${prefs.sosNumber}? type y to confirm, n to cancel")
        terminalView.setContextHint("SOS confirm [y/N] or ESC to cancel")
    }

    @Suppress("MissingPermission")
    private fun executeSosConfirmed() {
        val num = prefs.sosNumber
        if (num.isBlank()) {
            terminalView.appendOutput("[err] SOS number missing")
            return
        }
        var locPart = "location unavailable"
        val hasCoarse = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasFine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (hasCoarse || hasFine) {
            runCatching {
                val lm = getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
                val best = listOf(
                    android.location.LocationManager.GPS_PROVIDER,
                    android.location.LocationManager.NETWORK_PROVIDER
                ).mapNotNull { p -> runCatching { lm?.getLastKnownLocation(p) }.getOrNull() }
                    .maxByOrNull { it.time }
                if (best != null) {
                    locPart = "https://maps.google.com/?q=${best.latitude},${best.longitude}"
                }
            }
        } else {
            requestPermissions(
                arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION),
                REQ_PERM_SOS
            )
        }
        val msg = "EMERGENCY SOS from Scarlet! $locPart"
        if (ScarletContacts.hasSendSms(this)) {
            runCatching {
                val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(android.telephony.SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    android.telephony.SmsManager.getDefault()
                }
                sm?.sendTextMessage(num, null, msg, null, null)
                terminalView.appendOutput("[ok] SOS SMS sent to $num")
            }.onFailure {
                ScarletContacts.openSmsCompose(this, num, msg)
                terminalView.appendOutput("[warn] opened prefilled SOS SMS")
            }
        } else {
            ScarletContacts.openSmsCompose(this, num, msg)
            terminalView.appendOutput("[warn] opened prefilled SOS SMS (grant SEND_SMS for direct send)")
        }
        ScarletContacts.dialOrCall(this, num)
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

    private fun maybeAutoCheckUpdate() {
        if (prefs.isLocked || updateRunning || autoCheckRunning || destroyedFlag) return
        val now = System.currentTimeMillis()
        val last = prefs.lastUpdateCheckMs
        if (last > 0L && (now - last) < AUTO_UPDATE_COOLDOWN_MS) return

        autoCheckRunning = true
        prefs.lastUpdateCheckMs = now
        val appCtx = applicationContext
        Thread {
            try {
                val outcome = ScarletUpdater.checkAndUpdate(
                    context = appCtx,
                    prefs = prefs,
                    checkOnly = true,
                    bypassCache = false,
                    isCancelled = { destroyedFlag },
                    onLog = { /* silent background check unless an update exists */ }
                )
                runOnUiThread {
                    if (destroyedFlag) return@runOnUiThread
                    when (outcome) {
                        is ScarletUpdater.Result.UpdateAvailable -> {
                            availableUpdateTag = outcome.version
                            availableUpdateHtmlUrl = outcome.htmlUrl.ifBlank { null }
                            val sizeSuffix = outcome.sizeLabel.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
                            terminalView.updateUpdateBanner(outcome.version, outcome.sizeLabel)
                            if (!prefs.isLocked) {
                                terminalView.appendOutput(
                                    "[update] ${outcome.version}$sizeSuffix available — tap banner, [LOG], or type `update`"
                                )
                            }
                            if (configView.visibility == View.VISIBLE) configView.rebuild()
                        }
                        is ScarletUpdater.Result.UpToDate -> {
                            availableUpdateTag = null
                            availableUpdateHtmlUrl = null
                            terminalView.updateUpdateBanner(null)
                            if (configView.visibility == View.VISIBLE) configView.rebuild()
                        }
                        else -> Unit
                    }
                }
            } finally {
                autoCheckRunning = false
            }
        }.start()
    }

    private fun resumeVerifiedInstallAfterPerm() {
        if (updateRunning || destroyedFlag) return
        updateRunning = true
        persistScrollback()
        val appCtx = applicationContext
        Thread {
            try {
                val cachedOutcome = ScarletUpdater.launchCachedApkIfVerified(
                    appCtx,
                    prefs,
                    onLog = { line ->
                        runOnUiThread {
                            if (destroyedFlag) return@runOnUiThread
                            if (isProgressReplaceLine(line)) terminalView.replaceLastOutputLine(line)
                            else terminalView.appendOutput(line)
                        }
                    }
                )
                if (cachedOutcome != null) {
                    runOnUiThread {
                        if (destroyedFlag) return@runOnUiThread
                        when (cachedOutcome) {
                            is ScarletUpdater.Result.InstalledLaunched -> {
                                availableUpdateTag = null
                                terminalView.appendOutput("resuming installer for ${cachedOutcome.version}...")
                                if (configView.visibility == View.VISIBLE) configView.rebuild()
                            }
                            is ScarletUpdater.Result.Failed -> {
                                terminalView.appendOutput("[err] ${cachedOutcome.reason}")
                            }
                            else -> Unit
                        }
                    }
                    return@Thread
                }
                // Cache missing or expired — perform normal download & install on the same thread
                runOnUiThread {
                    if (!destroyedFlag) terminalView.appendOutput("checking github releases...")
                }
                val outcome = ScarletUpdater.checkAndUpdate(
                    context = appCtx,
                    prefs = prefs,
                    checkOnly = false,
                    bypassCache = false,
                    isCancelled = { destroyedFlag },
                    onBeforeInstall = { runOnUiThread { persistScrollback() } },
                    onLog = { line ->
                        runOnUiThread {
                            if (destroyedFlag) return@runOnUiThread
                            if (isProgressReplaceLine(line)) {
                                terminalView.replaceLastOutputLine(line)
                            } else {
                                terminalView.appendOutput(line)
                            }
                        }
                    }
                )
                handleUpdateOutcomeUi(outcome, askConfirm = false)
            } finally {
                updateRunning = false
            }
        }.start()
    }

    private fun scrollbackFile(): java.io.File = java.io.File(filesDir, "scrollback.json")

    private fun persistScrollback() {
        runCatching {
            val json = terminalView.exportScrollbackJson(120)
            val tmp = java.io.File(filesDir, "scrollback.json.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            val dst = scrollbackFile()
            if (!tmp.renameTo(dst)) {
                dst.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun restoreScrollback() {
        runCatching {
            val file = scrollbackFile()
            if (file.exists() && file.length() in 1L..256_000L) {
                terminalView.importScrollbackJson(file.readText(Charsets.UTF_8))
            }
        }
    }

    private fun isProgressReplaceLine(line: String): Boolean =
        line.startsWith("[2/4] downloading [") ||
            line.startsWith("[4/4] updating [") ||
            line.startsWith("downloading [") ||
            line.startsWith("updating [")

    private fun startInAppUpdate(
        checkOnly: Boolean,
        bypassCache: Boolean,
        skipConfirm: Boolean = true
    ) {
        if (updateRunning) {
            terminalView.appendOutput("[err] update already running...")
            return
        }
        updateRunning = true
        val promptMode = checkOnly && !skipConfirm
        terminalView.appendOutput(
            when {
                bypassCache -> "[1/4] checking github releases (fresh)..."
                else -> "[1/4] checking github releases..."
            }
        )
        val appCtx = applicationContext
        Thread {
            try {
                val outcome = ScarletUpdater.checkAndUpdate(
                    context = appCtx,
                    prefs = prefs,
                    checkOnly = checkOnly,
                    bypassCache = bypassCache,
                    promptMode = promptMode,
                    isCancelled = { destroyedFlag },
                    onBeforeInstall = { runOnUiThread { persistScrollback() } },
                    onLog = { line ->
                        runOnUiThread {
                            if (destroyedFlag) return@runOnUiThread
                            if (isProgressReplaceLine(line)) {
                                terminalView.replaceLastOutputLine(line)
                            } else {
                                terminalView.appendOutput(line)
                            }
                        }
                    }
                )
                handleUpdateOutcomeUi(outcome, askConfirm = promptMode)
            } finally {
                updateRunning = false
            }
        }.start()
    }

    private fun handleUpdateOutcomeUi(outcome: ScarletUpdater.Result, askConfirm: Boolean = false) {
        runOnUiThread {
            if (destroyedFlag) return@runOnUiThread
            when (outcome) {
                is ScarletUpdater.Result.UpdateAvailable -> {
                    availableUpdateTag = outcome.version
                    availableUpdateHtmlUrl = outcome.htmlUrl.ifBlank { null }
                    terminalView.updateUpdateBanner(outcome.version, outcome.sizeLabel)
                    if (askConfirm && !isLockVisible()) {
                        pendingConfirmCmd = "__UPDATE_EXEC__"
                        terminalView.appendOutput("[?] download & install ${outcome.version}? [y/N]")
                        terminalView.setContextHint("update ${outcome.version}: type y to install, n or ESC to cancel")
                        terminalView.setContextActions(listOf("YES" to "y", "NO" to "n"))
                    }
                    if (configView.visibility == View.VISIBLE) configView.rebuild()
                }
                is ScarletUpdater.Result.UpToDate -> {
                    availableUpdateTag = null
                    availableUpdateHtmlUrl = null
                    terminalView.updateUpdateBanner(null)
                    if (configView.visibility == View.VISIBLE) configView.rebuild()
                }
                is ScarletUpdater.Result.NeedsInstallPermission -> {
                    pendingInstallAfterPerm = true
                    availableUpdateTag = outcome.version
                }
                is ScarletUpdater.Result.InstalledLaunched -> {
                    availableUpdateTag = null
                    availableUpdateHtmlUrl = null
                    pendingInstallAfterPerm = false
                    terminalView.appendOutput("installing ${outcome.version} via PackageInstaller...")
                    if (configView.visibility == View.VISIBLE) configView.rebuild()
                }
                is ScarletUpdater.Result.Failed -> {
                    terminalView.appendOutput("[err] ${outcome.reason}")
                }
                is ScarletUpdater.Result.Cancelled -> Unit
            }
        }
    }

    private fun showPostUpdateBannerTimed(version: String) {
        postUpdateHideTask?.let { handler.removeCallbacks(it) }
        postUpdateExpiresAtMs = System.currentTimeMillis() + 15_000L
        terminalView.showPostUpdateBanner(version)
        val task = Runnable {
            postUpdateHideTask = null
            postUpdateExpiresAtMs = 0L
            if (!destroyedFlag) terminalView.showPostUpdateBanner(null)
        }
        postUpdateHideTask = task
        handler.postDelayed(task, 15_000L)
    }

    private fun syncPostUpdateBannerDeadline() {
        val deadline = postUpdateExpiresAtMs
        if (deadline <= 0L) return
        val rem = deadline - System.currentTimeMillis()
        postUpdateHideTask?.let { handler.removeCallbacks(it) }
        if (rem <= 0L) {
            postUpdateHideTask = null
            postUpdateExpiresAtMs = 0L
            terminalView.showPostUpdateBanner(null)
        } else {
            val task = Runnable {
                postUpdateHideTask = null
                postUpdateExpiresAtMs = 0L
                if (!destroyedFlag) terminalView.showPostUpdateBanner(null)
            }
            postUpdateHideTask = task
            handler.postDelayed(task, rem)
        }
    }

    private fun openReleaseChangelog(targetTag: String? = null, candidateUrl: String? = null) {
        val curVer = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.39"
        val url = ScarletUpdater.validateReleaseUrl(candidateUrl, targetTag ?: "v$curVer")
        if (url == null) {
            terminalView.appendOutput("[err] invalid release changelog URL")
            return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            terminalView.appendOutput("[ok] opening changelog: $url")
        }.onFailure {
            terminalView.appendOutput("[err] no browser available to open $url")
        }
    }

    private fun handleUpdateLogCommand() {
        val cached = ScarletUpdater.cachedReleaseSummary(prefs)
        val curVer = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.0.39"
        if (cached != null) {
            val (tag, bullets, url) = cached
            terminalView.appendOutput("release notes ($tag):")
            bullets.forEach { b -> terminalView.appendOutput("  • $b") }
            terminalView.appendOutput("full log: $url")
            openReleaseChangelog(targetTag = tag, candidateUrl = url)
        } else {
            val tag = availableUpdateTag ?: "v$curVer"
            openReleaseChangelog(targetTag = tag, candidateUrl = availableUpdateHtmlUrl)
        }
    }

    private fun registerClipListener() {
        if (clipListenerRegistered) return
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.addPrimaryClipChangedListener(clipListener)
            clipListenerRegistered = true
        }
    }

    private fun unregisterClipListener() {
        if (!clipListenerRegistered) return
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.removePrimaryClipChangedListener(clipListener)
        }
        clipListenerRegistered = false
    }

    private fun captureClipboardSnapshot() {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
            val clip = cm.primaryClip ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val sensitive = clip.description?.extras?.getBoolean(
                    android.content.ClipDescription.EXTRA_IS_SENSITIVE,
                    false
                ) == true
                if (sensitive) return
            }
            if (clip.itemCount <= 0) return
            val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return
            val capped = text.take(MAX_CLIP_CHARS)
            if (clipHistory.firstOrNull() == capped) return
            clipHistory.remove(capped)
            clipHistory.addFirst(capped)
            while (clipHistory.size > MAX_CLIP_ITEMS) clipHistory.removeLast()
        }
    }

    private fun handleTermuxCommand(arg: String) {
        val trimmed = arg.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        when {
            trimmed.isEmpty() || lower == "status" -> {
                val installed = actions.isTermuxInstalled()
                terminalView.appendOutput(
                    if (installed) "[ok] Termux installed — `tx <cmd>` (bg stdout/exit) | `tx -i <cmd>` (fg) | `tx setup`"
                    else "[warn] Termux not installed — run `tx setup`"
                )
            }
            lower == "setup" -> terminalView.appendOutput(actions.termuxSetupGuide())
            lower.startsWith("-i ") || lower.startsWith("--fg ") -> {
                val inner = trimmed.substringAfter(' ').trim()
                val (_, msg) = actions.runTermuxCommand(inner, background = false)
                terminalView.appendOutput(msg)
            }
            else -> {
                val (_, msg) = actions.runTermuxCommand(trimmed, background = true)
                terminalView.appendOutput(msg)
            }
        }
    }

    private fun handleAlarmCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"), limit = 3)
        val kind = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val spec = parts.getOrNull(1).orEmpty()
        val label = parts.getOrNull(2).orEmpty()
        val hhmmRegex = Regex("^(\\d{1,2}):(\\d{2})$")
        val durRegex = Regex("^(\\d+)([mMsS])$")
        if (kind == "alarm") {
            val m = hhmmRegex.matchEntire(spec)
            if (m == null) {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseInvalidArg(
                            "alarm $spec", spec.ifEmpty { "alarm" },
                            "expected 24h HH:MM time.",
                            "ex: alarm 07:30 wake"
                        )
                    )
                )
                return
            }
            val hh = m.groupValues[1].toInt()
            val mm = m.groupValues[2].toInt()
            if (hh !in 0..23 || mm !in 0..59) {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseInvalidArg(
                            "alarm $spec", spec,
                            "time must be 00:00..23:59.",
                            "ex: alarm 07:30 wake"
                        )
                    )
                )
                return
            }
            val (_, msg) = actions.setAlarm(hh, mm, label)
            terminalView.appendOutput(msg)
            return
        }
        // remind <Nm|Ns|HH:MM> [label]
        hhmmRegex.matchEntire(spec)?.let { m ->
            val (_, msg) = actions.setAlarm(m.groupValues[1].toInt(), m.groupValues[2].toInt(), label)
            terminalView.appendOutput(msg)
            return
        }
        durRegex.matchEntire(spec)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: 0
            val isMin = m.groupValues[2].equals("m", true)
            if ((isMin && n !in 1..1440) || (!isMin && n !in 1..86400)) {
                terminalView.appendDiagnostic(
                    ScarletDiagnostics.format(
                        ScarletDiagnostics.diagnoseInvalidArg(
                            "remind $spec", spec,
                            "duration must be 1..1440m or 1..86400s.",
                            "ex: remind 15m stretch"
                        )
                    )
                )
                return
            }
            val secs = if (isMin) n * 60 else n
            val (_, msg) = actions.setTimer(secs, label)
            terminalView.appendOutput(msg)
            return
        }
        terminalView.appendOutput("[err] usage: remind <Nm|Ns|HH:MM> [label]")
    }

    private fun handleUsageCommand(arg: String) {
        val lower = arg.trim().lowercase(Locale.ROOT)
        if (lower == "setup") {
            if (actions.openUsageAccessSettings()) {
                terminalView.appendOutput("enable Usage Access for 'Scarlet' then run `usage`")
            } else {
                terminalView.appendOutput("[err] Usage Access settings unavailable")
            }
            return
        }
        val out = actions.formatUsageStats(prefs.getGatedPackages(), prefs.autoGateGames)
        if (out.contains("usage access", true) && out.contains("setup", true)) {
            terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnosePermission("usage", "Usage Access", "usage setup")
                )
            )
        } else {
            terminalView.appendOutput(out)
        }
    }

    private fun handleClipCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"), limit = 2)
        val sub = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val idxStr = parts.getOrNull(1)?.trim().orEmpty()
        when (sub) {
            "", "list", "ls" -> {
                if (clipHistory.isEmpty()) {
                    terminalView.appendOutput("clip history empty (RAM-only, max 20; skips sensitive OTPs/passwords)")
                    return
                }
                val sb = StringBuilder("clipboard (RAM-only, ${clipHistory.size}/$MAX_CLIP_ITEMS):\n")
                clipHistory.forEachIndexed { i, text ->
                    val oneLine = text.replace('\n', ' ').take(64)
                    sb.append("  [${i + 1}] $oneLine\n")
                }
                sb.append("  use: clip use <n> | clip qr <n> | clip note <n> | clip clear")
                terminalView.appendOutput(sb.toString())
            }
            "clear" -> {
                clipHistory.clear()
                terminalView.appendOutput("[ok] cleared in-RAM clipboard history")
            }
            "use", "qr", "note" -> {
                val idx = (idxStr.toIntOrNull() ?: 0) - 1
                if (idx !in clipHistory.indices) {
                    terminalView.appendOutput("[err] invalid clip index '$idxStr' (run `clip`)")
                    return
                }
                val item = clipHistory[idx]
                when (sub) {
                    "use" -> {
                        if (actions.copyToClipboard(item, "Scarlet clip")) {
                            terminalView.appendOutput("[ok] copied clip #${idx + 1} to clipboard")
                        } else terminalView.appendOutput("[err] clipboard unavailable")
                    }
                    "qr" -> {
                        closeOverlays()
                        if (qrView.show(item)) qrView.visibility = View.VISIBLE
                        else terminalView.appendOutput("[err] clip too long for QR (max 134B)")
                    }
                    "note" -> {
                        val name = "clip_${idx + 1}.txt"
                        if (notes.save(name, item)) terminalView.appendOutput("[ok] saved $name")
                        else terminalView.appendOutput("[err] failed to save $name")
                    }
                }
            }
            else -> terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnoseUnknownSubcommand(
                        "clip ${arg.trim()}", "clip", sub, listOf("list", "use", "qr", "note", "clear")
                    )
                )
            )
        }
    }

    private fun handleFilesCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"), limit = 2)
        val sub = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        when (sub) {
            "", "ls", "list" -> {
                val rows = mutableListOf<Triple<String, String, java.io.File>>()
                val notesDir = java.io.File(filesDir, "notes")
                notesDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.forEach {
                    rows.add(Triple("note", it.name, it))
                }
                val scriptsDir = java.io.File(filesDir, "scripts")
                scriptsDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach {
                    rows.add(Triple("script", it.name, it))
                }
                val recFile = java.io.File(filesDir, "recipes.json")
                if (recFile.exists()) rows.add(Triple("recipes", recFile.name, recFile))
                lastListedFiles = rows
                if (rows.isEmpty()) {
                    terminalView.appendOutput("no internal files yet (try `note todo.txt` or `files pick`)")
                    return
                }
                val sb = StringBuilder("internal files (${rows.size}):\n")
                rows.forEachIndexed { i, (kind, name, f) ->
                    sb.append("  [${i + 1}] ${kind.padEnd(7)} ${name.padEnd(22)} ${f.length()}B\n")
                }
                sb.append("  open: files open <n>  •  external: files pick|dl|docs (SAF)")
                terminalView.appendOutput(sb.toString())
            }
            "open" -> {
                val idx = (parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0) - 1
                if (idx !in lastListedFiles.indices) {
                    terminalView.appendOutput("[err] run `files` first, then `files open <n>`")
                    return
                }
                val (kind, name, f) = lastListedFiles[idx]
                if (!f.exists()) {
                    terminalView.appendOutput("[err] file no longer exists — run `files` to refresh")
                    return
                }
                when (kind) {
                    "note" -> openEditor(name)
                    "script" -> {
                        closeOverlays()
                        editorView.openCustom(name, scripts.read(name)) { fn, body -> scripts.save(fn, body) }
                        editorView.visibility = View.VISIBLE
                    }
                    "recipes" -> terminalView.appendOutput(
                        "recipes.json: ${recipes.allIds().size} recipes (${f.length()}B) — inspect via `cmd ls` / `cmd cat <id>`"
                    )
                }
            }
            "pick", "dl", "docs" -> {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && (sub == "dl" || sub == "docs")) {
                        val docId = if (sub == "dl") "primary:Download" else "primary:Documents"
                        putExtra(
                            android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                            android.net.Uri.parse("content://com.android.externalstorage.documents/document/${android.net.Uri.encode(docId)}")
                        )
                    }
                }
                runCatching { startActivityForResult(intent, REQ_PICK_FILE) }
                    .onFailure { terminalView.appendOutput("[err] file picker unavailable") }
            }
            else -> terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnoseUnknownSubcommand(
                        "files ${arg.trim()}", "files", sub, listOf("ls", "open", "pick", "dl", "docs")
                    )
                )
            )
        }
    }

    private fun checkExpiredTempUnlocks() {
        val now = System.currentTimeMillis()
        val map = prefs.getTempUnlocks()
        val expiredLabels = mutableListOf<String>()
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value <= now) {
                expiredLabels.add(actions.appLabelForPackage(e.key).lowercase(Locale.ROOT))
                it.remove()
            }
        }
        if (expiredLabels.isNotEmpty()) prefs.saveTempUnlocks(map)
        expiredLabels.addAll(prefs.drainExpiredTempNotices())
        for (lbl in expiredLabels.distinct()) {
            terminalView.appendOutput("[ok] temp unlock expired & re-gated: $lbl")
        }
    }

    private fun handleTempAllowCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"))
        val sub = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        when {
            sub.isEmpty() || sub == "list" -> {
                val now = System.currentTimeMillis()
                val map = prefs.getTempUnlocks().filterValues { it > now }
                if (map.isEmpty()) {
                    terminalView.appendOutput("no active temp unlocks (usage: allow-temp <app> <1..120>m)")
                    return
                }
                val sb = StringBuilder("active temp unlocks (${map.size}):\n")
                for ((pkg, exp) in map) {
                    val remSec = ((exp - now) / 1000L).coerceAtLeast(0L)
                    val lbl = actions.appLabelForPackage(pkg).lowercase(Locale.ROOT)
                    sb.append(String.format(Locale.US, "  • %s  %02d:%02d left\n", lbl, remSec / 60L, remSec % 60L))
                }
                sb.append("  cancel: allow-temp cancel <app>")
                terminalView.appendOutput(sb.toString())
            }
            sub == "cancel" -> {
                val query = parts.drop(1).joinToString(" ").trim()
                if (query.isEmpty()) {
                    terminalView.appendOutput("[err] usage: allow-temp cancel <app>")
                    return
                }
                val (single, _) = actions.resolveInstalledApp(query)
                val map = prefs.getTempUnlocks()
                val qLower = query.lowercase(Locale.ROOT)
                val targetPkg = when {
                    single != null && single.packageName in map -> single.packageName
                    qLower in map -> qLower
                    else -> {
                        val matching = map.keys.filter {
                            it.equals(qLower, true) || actions.appLabelForPackage(it).equals(qLower, true)
                        }
                        if (matching.size == 1) matching[0] else null
                    }
                }
                if (targetPkg != null && map.remove(targetPkg) != null) {
                    prefs.saveTempUnlocks(map)
                    ScarletTempReturnReceiver.cancel(this, targetPkg)
                    refreshHudBanner()
                    terminalView.appendOutput("[ok] temp unlock cancelled & re-gated: ${actions.appLabelForPackage(targetPkg).lowercase(Locale.ROOT)}")
                } else {
                    terminalView.appendOutput("[err] no active temp unlock matching '$query'")
                }
            }
            else -> {
                if (parts.size < 2) {
                    terminalView.appendOutput("[err] usage: allow-temp <app> <1..120>m | list | cancel <app>")
                    return
                }
                val durRaw = parts.last().lowercase(Locale.ROOT).removeSuffix("m")
                val mins = durRaw.toIntOrNull()
                if (mins == null || mins !in 1..120) {
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(
                            ScarletDiagnostics.diagnoseInvalidArg(
                                "allow-temp $arg", parts.last(),
                                "duration must be 1..120 minutes.",
                                "ex: allow-temp youtube 10m"
                            )
                        )
                    )
                    return
                }
                val appQuery = parts.dropLast(1).joinToString(" ").trim()
                val (single, multi) = actions.resolveInstalledApp(appQuery)
                when {
                    single != null -> {
                        promptGate(
                            PendingGate.TempAllowApp(single, mins),
                            "TEMP UNLOCK ${mins}m: ${single.label.lowercase(Locale.ROOT)}"
                        )
                    }
                    multi.isNotEmpty() -> {
                        pendingTempMins = mins
                        handleOpenResult(OpenResult.Multiple(multi), "temp_allow")
                    }
                    else -> terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseAppNotInstalled("allow-temp $arg", appQuery))
                    )
                }
            }
        }
    }

    private fun handleHistoryCommand(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"), limit = 2)
        val sub = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        when (sub) {
            "", "list", "ls" -> {
                if (history.isEmpty()) {
                    terminalView.appendOutput("command history is empty")
                    return
                }
                val sb = StringBuilder("history (${history.size}):\n")
                history.forEachIndexed { i, cmd -> sb.append("  [${i + 1}] $cmd\n") }
                sb.append("  rm: history rm <n>  •  wipe: history clear  •  tab wipe: tab clear [1..5]")
                terminalView.appendOutput(sb.toString())
            }
            "rm", "del" -> {
                val idx = (parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0) - 1
                val removed = prefs.removeHistoryAt(idx)
                if (removed == null) {
                    val badId = parts.getOrNull(1)?.trim().orEmpty().ifEmpty { "?" }
                    terminalView.appendDiagnostic(
                        ScarletDiagnostics.format(ScarletDiagnostics.diagnoseStaleIndex("history rm $badId", badId, "history"))
                    )
                } else {
                    history = prefs.loadHistory()
                    historyCursor = history.size
                    terminalView.appendOutput("[ok] removed history #${idx + 1}: $removed")
                }
            }
            "clear" -> {
                prefs.clearHistory()
                history.clear()
                historyCursor = 0
                terminalView.appendOutput("[ok] command history cleared (lock string & other tabs untouched)")
            }
            else -> terminalView.appendDiagnostic(
                ScarletDiagnostics.format(
                    ScarletDiagnostics.diagnoseUnknownSubcommand(
                        "history ${arg.trim()}", "history", sub, listOf("list", "rm", "clear")
                    )
                )
            )
        }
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
