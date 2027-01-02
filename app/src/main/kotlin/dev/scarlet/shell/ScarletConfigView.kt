package dev.scarlet.shell

import android.content.Context
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Phase 2 Overhaul (v0.0.23): 4-Tab OLED Scarlet Control Center (`config`).
 * Tabs: [UI] · [LOCK] · [TOOLS] · [SYS] — zero endless scrolling, 2-line rows,
 * Split-Complementary semantic badge colors, inline prompt preset chips, and
 * full live backend status wiring for every Scarlet feature.
 *
 * Security invariant: EVERY protection-weakening control routes strictly through
 * `onRequireGate(...)` -> PendingGate -> painful case-sensitive lock string!
 */
class ScarletConfigView(
    context: Context,
    private val prefs: ScarletPrefs,
    private val actions: SystemActions,
    private val onSettingsChanged: () -> Unit,
    private val onExportJson: (String) -> Unit,
    private val onOpenSetup: () -> Unit,
    private val availableUpdateProvider: () -> String? = { null },
    private val onUpdateAction: () -> Unit = {},
    private val onOpenChangelog: () -> Unit = {},
    private val onRequireGate: (String) -> Unit = {},
    private val onSoundPreview: () -> Unit = {},
    private val onRunCommand: (String) -> Unit = {},
    private val onApplyPreset: (String) -> Unit = {},
    private val onOpenStats: () -> Unit = {},
    private val recipeCountProvider: () -> Int = { 0 },
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private var activeTab = 0 // 0=UI, 1=LOCK, 2=TOOLS, 3=SYS
    private val tabNames = listOf("UI", "LOCK", "TOOLS", "SYS")

    private val titleView: TextView
    private val closeBtn: TextView
    private val topDivider: View
    private val tabBar: LinearLayout
    private val tabDivider: View
    private val scrollView: ScrollView
    private val listContainer: LinearLayout

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
        }
        titleView = TextView(context).apply {
            text = "SCARLET :: CONFIG"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
        closeBtn = TextView(context).apply {
            text = "[CLOSE]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
            setPadding(dp(10f), dp(4f), dp(2f), dp(4f))
            setOnClickListener { onClose() }
        }
        header.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn)
        addView(header)

        topDivider = ScarletPalette.dividerLine(context)
        addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        tabBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ScarletPalette.KEY_BG)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        }
        addView(tabBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        tabDivider = ScarletPalette.dividerLine(context)
        addView(tabDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        scrollView = ScrollView(context).apply {
            setBackgroundColor(ScarletPalette.BLACK)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(24f))
        }
        scrollView.addView(listContainer)
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        rebuild()
    }

    fun rebuild() {
        setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        closeBtn.setTextColor(ScarletPalette.TEXT_MAIN)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        tabBar.setBackgroundColor(ScarletPalette.KEY_BG)
        tabDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        scrollView.setBackgroundColor(ScarletPalette.BLACK)

        rebuildTabs()
        listContainer.removeAllViews()

        when (activeTab) {
            0 -> buildUiTab()
            1 -> buildLockTab()
            2 -> buildToolsTab()
            else -> buildSysTab()
        }
    }

    private fun rebuildTabs() {
        tabBar.removeAllViews()
        tabNames.forEachIndexed { idx, name ->
            val selected = (idx == activeTab)
            val hasUpdateDot = (idx == 3 && availableUpdateProvider() != null)
            val label = if (hasUpdateDot) "$name *" else name
            val btn = TextView(context).apply {
                text = if (selected) "[$label]" else label
                typeface = ScarletPalette.MONO_BOLD
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        hasUpdateDot && !selected -> ScarletPalette.AMBER_WARN
                        selected -> ScarletPalette.SCARLET_BRIGHT
                        else -> ScarletPalette.TEXT_MUTED
                    }
                )
                background = if (selected) ScarletPalette.boxDrawable(
                    fill = ScarletPalette.KEY_PRESSED,
                    stroke = ScarletPalette.CRIMSON,
                    strokePx = dpMin1(1f),
                    radiusPx = ScarletPalette.dpF(context, 3f)
                ) else null
                setPadding(dp(6f), dp(7f), dp(6f), dp(7f))
                setOnClickListener {
                    if (prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    activeTab = idx
                    scrollView.scrollTo(0, 0)
                    rebuild()
                }
            }
            tabBar.addView(btn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (idx < tabNames.lastIndex) dp(4f) else 0
            })
        }
    }

    private fun buildUiTab() {
        addWorkspacePresetsRow()
        addOptionRow("theme", "5 OLED presets (blood/crimson/ember/sunlight/hud)", prefs.themeId.uppercase(), ScarletPalette.TEXT_MAIN) {
            val themes = listOf("blood", "crimson", "ember", "sunlight", "hud")
            val next = themes[(themes.indexOf(prefs.themeId) + 1) % themes.size]
            prefs.themeId = next
            ScarletPalette.applyTheme(next)
            onSettingsChanged()
            rebuild()
        }
        addPromptPresetsRow()
        addOptionRow("font scale", "pinch terminal canvas or tap here", prefs.fontScale.uppercase(), ScarletPalette.TEXT_MAIN) {
            val scales = listOf("sm", "md", "lg")
            prefs.fontScale = scales[(scales.indexOf(prefs.fontScale) + 1) % scales.size]
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("command timestamps", "whisper-dim HH:mm beside typed commands", prefs.cmdTimestamps) {
            prefs.cmdTimestamps = !prefs.cmdTimestamps
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("prism background", "subtle Scarlet Prism watermark behind shell", prefs.prismBgEnabled) {
            prefs.prismBgEnabled = !prefs.prismBgEnabled
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("inline suggestions", "ghost text after cursor + match strip", prefs.previewBarEnabled) {
            prefs.previewBarEnabled = !prefs.previewBarEnabled
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("hide status bar", "immersive OLED bar with cutout padding", prefs.immersiveStatusBar) {
            prefs.immersiveStatusBar = !prefs.immersiveStatusBar
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("zen mode", "hide old history (keeps prompt visible)", prefs.zenMode) {
            prefs.zenMode = !prefs.zenMode
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("haptic feedback", "subtle click vibration on keys & rows", prefs.hapticsEnabled) {
            prefs.hapticsEnabled = !prefs.hapticsEnabled
            onSettingsChanged()
            rebuild()
        }
        addBoolRow("vol-down = CTRL", "hardware shortcut when not playing media", prefs.volCtrlEnabled) {
            prefs.volCtrlEnabled = !prefs.volCtrlEnabled
            onSettingsChanged()
            rebuild()
        }

        addSection("// KEYBOARD (INSIDE SCARLET)")
        addOptionRow("utility row (shell/code)", "switch between shell & code symbols", prefs.keyboardMode.uppercase(), ScarletPalette.TEXT_MAIN) {
            prefs.keyboardMode = if (prefs.keyboardMode == "shell") "code" else "shell"
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("click sound", "Blood 0.0.28 native DSP synthesizer", prefs.kbSound.uppercase(), ScarletPalette.TEXT_MAIN) {
            val presets = ScarletSoundEngine.PRESETS
            prefs.kbSound = presets[(presets.indexOf(prefs.kbSound) + 1) % presets.size]
            onSettingsChanged()
            onSoundPreview()
            rebuild()
        }
        addBoolRow("key popup", "key magnification bubble while typing", prefs.kbPopup) {
            prefs.kbPopup = !prefs.kbPopup
            onSettingsChanged()
            rebuild()
        }
    }

    private fun buildLockTab() {
        addOptionRow("lock string length", "shrinking requires typing current string", "${prefs.challengeLength} CHARS", ScarletPalette.TEXT_MAIN) {
            val lengths = listOf(16, 24, 32, 48, 64)
            val idx = lengths.indexOfFirst { it >= prefs.challengeLength }
            val next = if (idx < 0 || lengths[idx] == prefs.challengeLength) {
                lengths[(idx + 1) % lengths.size]
            } else {
                lengths[idx]
            }
            if (next < prefs.challengeLength) {
                onClose()
                onRequireGate("locklen:$next")
            } else {
                prefs.challengeLength = next
                prefs.regenerateChallenge()
                onSettingsChanged()
                rebuild()
            }
        }
        addOptionRow("auto-relock policy", "disabling ('off') requires unlock string", prefs.relockPolicy.uppercase(), if (prefs.relockPolicy == "off") ScarletPalette.AMBER_WARN else ScarletPalette.TEXT_MAIN) {
            val policies = listOf("gate", "screen-strict", "screen", "5m", "15m", "30m", "off")
            val next = policies[(policies.indexOf(prefs.relockPolicy) + 1) % policies.size]
            if (next == "off" && prefs.relockPolicy != "off") {
                onClose()
                onRequireGate("relock_off")
            } else {
                prefs.relockPolicy = next
                onSettingsChanged()
                rebuild()
            }
        }
        addBoolRow("auto-gate games", "detect & hide Android games automatically", prefs.autoGateGames) {
            if (prefs.autoGateGames) {
                onClose()
                onRequireGate("disable_auto_gate_games")
            } else {
                prefs.autoGateGames = true
                onSettingsChanged()
                rebuild()
            }
        }

        val hiddenCount = actions.countGatedInstalled(prefs.getGatedPackages(), prefs.autoGateGames)
        addOptionRow("gated apps list", "reveal hidden blocklist (cmd: gate/allow)", "$hiddenCount HIDDEN", ScarletPalette.TEXT_ERR) {
            onClose()
            onRequireGate("show_gates")
        }

        val now = System.currentTimeMillis()
        val tmpCount = prefs.getTempUnlocks().count { it.value > now }
        addOptionRow(
            "temp unlocks",
            "active timed app windows (allow-temp)",
            if (tmpCount > 0) "$tmpCount ACTIVE" else "NONE",
            if (tmpCount > 0) ScarletPalette.AMBER_WARN else ScarletPalette.BADGE_OFF
        ) {
            onClose()
            onRunCommand("allow-temp list")
        }

        addSection("// CATEGORY QUICK-GATE (ON = INSTANT)")
        addOptionRow("social apps", "gate Instagram, X, Reddit, Snapchat, etc.", "GATE ON", ScarletPalette.EMERALD_OK) {
            onClose()
            onRunCommand("gate cat social on")
        }
        addOptionRow("entertainment / OTT", "gate YouTube, Netflix, Prime, Hotstar, etc.", "GATE ON", ScarletPalette.EMERALD_OK) {
            onClose()
            onRunCommand("gate cat entertainment on")
        }
        addOptionRow("default home launcher", "switch back to normal Android home", "GATED", ScarletPalette.TEXT_ERR) {
            onClose()
            onRequireGate("normal_home")
        }
    }

    private fun buildToolsTab() {
        val aliasCount = prefs.getContactAliases().size
        addOptionRow(
            "contact aliases",
            "saved nicknames like mom/dad (contact set)",
            if (aliasCount > 0) "$aliasCount SAVED" else "NONE",
            if (aliasCount > 0) ScarletPalette.EMERALD_OK else ScarletPalette.BADGE_OFF
        ) {
            onClose()
            onRunCommand("contact list")
        }

        val recCount = recipeCountProvider()
        addOptionRow(
            "dynamic recipes",
            "cmd packs: comm, fin, nav, dev, edu, work, util",
            "$recCount LOADED",
            ScarletPalette.TEXT_MAIN
        ) {
            onClose()
            onRunCommand("cmd ls")
        }

        val payLabel = prefs.defaultPayPkg.takeIf { it.isNotBlank() }?.let {
            SystemActions.UPI_APPS.firstOrNull { p -> p.second == it }?.first?.uppercase() ?: "SET"
        } ?: "AUTO"
        addOptionRow("default UPI app", "used by `pay` and `scan` shortcuts", payLabel, ScarletPalette.TEXT_MAIN) {
            onClose()
            onRunCommand("pay list")
        }

        addOptionRow("storage & RAM (df)", "view internal, RAM & Scarlet footprint", "OPEN", ScarletPalette.TEXT_MAIN) {
            onClose()
            onRunCommand("df")
        }

        addSection("// PERMISSIONS & BRIDGES")
        val notifOk = ScarletNotifService.isEnabled(context)
        addOptionRow(
            "notification access (msgs)",
            if (notifOk) "live msgs & RemoteInput reply active" else "required for `msgs` & `reply`",
            if (notifOk) "ON" else "SETUP",
            if (notifOk) ScarletPalette.EMERALD_OK else ScarletPalette.AMBER_WARN
        ) {
            onClose()
            onRunCommand(if (notifOk) "msgs" else "notif setup")
        }

        val usageOk = actions.hasUsageAccess()
        addOptionRow(
            "usage access (usage)",
            if (usageOk) "powers `usage` & device storage stats" else "opt-in for screen-time & df breakdown",
            if (usageOk) "ON" else "SETUP",
            if (usageOk) ScarletPalette.EMERALD_OK else ScarletPalette.AMBER_WARN
        ) {
            onClose()
            onRunCommand(if (usageOk) "usage" else "usage setup")
        }

        val txOk = actions.isTermuxInstalled()
        addOptionRow(
            "termux bridge (tx)",
            if (txOk) "installed — tap to check status" else "not installed — tap for setup guide",
            if (txOk) "OK" else "SETUP",
            if (txOk) ScarletPalette.EMERALD_OK else ScarletPalette.AMBER_WARN
        ) {
            onClose()
            onRunCommand(if (txOk) "tx status" else "tx setup")
        }

        val shizukuOk = ScarletShizuku.isInstalled(context)
        addOptionRow(
            "shizuku bridge (sh)",
            if (shizukuOk) "installed — tap to check status" else "not installed — tap for setup guide",
            if (shizukuOk) "OK" else "OFF",
            if (shizukuOk) ScarletPalette.EMERALD_OK else ScarletPalette.BADGE_OFF
        ) {
            onClose()
            onRunCommand(if (shizukuOk) "sh status" else "sh setup")
        }

        addSection("// WORKSPACE")
        addOptionRow("diagnostics & stats", "live ASCII dashboard & Blood self-test", "OPEN", ScarletPalette.TEXT_MAIN) {
            onClose()
            onOpenStats()
        }
        addOptionRow("notes", "list & edit saved scratch notes", "OPEN", ScarletPalette.TEXT_MAIN) {
            onClose()
            onRunCommand("notes")
        }
        addOptionRow("scripts", "list & run saved .scar scripts", "LIST", ScarletPalette.TEXT_MAIN) {
            onClose()
            onRunCommand("script list")
        }
        addOptionRow("files", "browse local files & downloads", "OPEN", ScarletPalette.TEXT_MAIN) {
            onClose()
            onRunCommand("files")
        }
    }

    private fun buildSysTab() {
        val availVer = availableUpdateProvider()
        if (availVer != null) {
            addHighlightRow("update available", "tap to download & verify SHA-256 + cert", "GET $availVer", ScarletPalette.AMBER_WARN) {
                onClose()
                onUpdateAction()
            }
        } else {
            addOptionRow("software update", "GitHub Releases auto-signed ARM64 APK", "CHECK", ScarletPalette.TEXT_MAIN) {
                onClose()
                onUpdateAction()
            }
        }
        addOptionRow("release changelog", "view full changes on GitHub", "LOG", ScarletPalette.TEXT_MAIN) {
            onClose()
            onOpenChangelog()
        }

        addOptionRow("onboarding wizard (setup)", "first-run OS permission checklist", "SETUP", ScarletPalette.TEXT_MAIN) { onOpenSetup() }
        addOptionRow("system-wide keyboard (for other apps)", "enable Scarlet IME in Android settings", "ENABLE", ScarletPalette.TEXT_MAIN) { actions.openImeSettings() }
        addOptionRow("battery optimization", "prevent OEM killing temp-unlock timers", "CHECK", ScarletPalette.TEXT_MAIN) { actions.openBatterySettings() }
        addOptionRow("export backup (SAF)", "save settings, notes, scripts & aliases", "SAVE", ScarletPalette.EMERALD_OK) {
            onClose()
            onExportJson("SAF_EXPORT")
        }
        addOptionRow("import backup (SAF)", "protected behind unlock string (max 2 MB)", "GATED", ScarletPalette.TEXT_ERR) {
            onClose()
            onRequireGate("import_backup")
        }

        val verName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
        listContainer.addView(TextView(context).apply {
            text = "SCARLET v$verName  ·  ${ScarletNative.coreVersion}\nzero third-party runtime deps · signed ARM64"
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(18f), 0, dp(6f))
        })
    }

    private fun addWorkspacePresetsRow() {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = ScarletPalette.BORDER_DIM,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        val cur = prefs.lastPresetId.ifEmpty { "none" }.uppercase()
        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(context).apply {
            text = "presets"
            typeface = ScarletPalette.MONO
            textSize = 13f
            setTextColor(ScarletPalette.TEXT_MAIN)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(context).apply {
            text = "[$cur]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        })
        card.addView(top)

        val rows = listOf(
            listOf("normal" to "NORMAL", "comm" to "COMM", "dev" to "DEV (KB)"),
            listOf("night" to "NIGHT", "minimal" to "MINIMAL")
        )
        for (items in rows) {
            val chipRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(0, dp(7f), 0, 0)
            }
            for ((i, pair) in items.withIndex()) {
                val (id, label) = pair
                val active = (prefs.lastPresetId == id)
                chipRow.addView(TextView(context).apply {
                    text = if (active) "$label*" else label
                    typeface = ScarletPalette.MONO_BOLD
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    setTextColor(if (active) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_MAIN)
                    background = ScarletPalette.boxDrawable(
                        fill = if (active) ScarletPalette.KEY_PRESSED else ScarletPalette.BLACK,
                        stroke = if (active) ScarletPalette.CRIMSON else ScarletPalette.BORDER_DIM,
                        strokePx = dpMin1(1f),
                        radiusPx = ScarletPalette.dpF(context, 3f)
                    )
                    setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                    setOnClickListener {
                        if (prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onApplyPreset(id)
                        rebuild()
                    }
                }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (i < items.lastIndex) dp(5f) else 0
                })
            }
            card.addView(chipRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        listContainer.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8f)
        })
    }

    private fun addPromptPresetsRow() {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = ScarletPalette.BORDER_DIM,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        val top = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(context).apply {
            text = "prompt symbol"
            typeface = ScarletPalette.MONO
            textSize = 13f
            setTextColor(ScarletPalette.TEXT_MAIN)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(context).apply {
            text = "[${prefs.promptSymbol}]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        })
        card.addView(top)

        val chipRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, dp(8f), 0, 0)
        }
        val quick = listOf(">", "$", "₹", "λ", "&", "#")
        for ((i, sym) in quick.withIndex()) {
            val active = (prefs.promptSymbol == sym)
            chipRow.addView(TextView(context).apply {
                text = sym
                typeface = ScarletPalette.MONO_BOLD
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTextColor(if (active) ScarletPalette.TEXT_MAIN else ScarletPalette.TEXT_MUTED)
                background = ScarletPalette.boxDrawable(
                    fill = if (active) ScarletPalette.KEY_PRESSED else ScarletPalette.BLACK,
                    stroke = if (active) ScarletPalette.CRIMSON else ScarletPalette.BORDER_DIM,
                    strokePx = dpMin1(1f),
                    radiusPx = ScarletPalette.dpF(context, 3f)
                )
                setPadding(dp(4f), dp(5f), dp(4f), dp(5f))
                setOnClickListener {
                    if (prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    prefs.promptSymbol = sym
                    onSettingsChanged()
                    rebuild()
                }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (i < quick.lastIndex) dp(5f) else 0
            })
        }
        card.addView(chipRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        listContainer.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        })
    }

    private fun addSection(title: String) {
        listContainer.addView(TextView(context).apply {
            text = title
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(12f), 0, dp(6f))
        })
    }

    private fun addBoolRow(title: String, subtitle: String, value: Boolean, onTap: () -> Unit) {
        addOptionRow(
            title = title,
            subtitle = subtitle,
            value = if (value) "ON" else "OFF",
            badgeColor = if (value) ScarletPalette.EMERALD_OK else ScarletPalette.BADGE_OFF,
            onTap = onTap
        )
    }

    private fun addHighlightRow(title: String, subtitle: String, value: String, accentColor: Int, onTap: () -> Unit) {
        val row = buildRowContainer(strokeColor = accentColor, fillColor = ScarletPalette.KEY_PRESSED, onTap = onTap)
        populateRowText(row, title, subtitle, value, accentColor)
        listContainer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8f)
        })
    }

    private fun addOptionRow(title: String, subtitle: String, value: String, badgeColor: Int, onTap: () -> Unit) {
        val row = buildRowContainer(strokeColor = ScarletPalette.BORDER_DIM, fillColor = ScarletPalette.KEY_BG, onTap = onTap)
        populateRowText(row, title, subtitle, value, badgeColor)
        listContainer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        })
    }

    private fun buildRowContainer(strokeColor: Int, fillColor: Int, onTap: () -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ScarletPalette.boxDrawable(
                fill = fillColor,
                stroke = strokeColor,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            )
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setOnClickListener {
                if (prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onTap()
            }
        }

    private fun populateRowText(row: LinearLayout, title: String, subtitle: String, value: String, badgeColor: Int) {
        val left = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        left.addView(TextView(context).apply {
            text = title
            typeface = ScarletPalette.MONO
            textSize = 13f
            setTextColor(ScarletPalette.TEXT_MAIN)
        })
        if (subtitle.isNotEmpty()) {
            left.addView(TextView(context).apply {
                text = subtitle
                typeface = ScarletPalette.MONO
                textSize = 10f
                setTextColor(ScarletPalette.TEXT_MUTED)
                setPadding(0, dp(2f), dp(8f), 0)
            })
        }
        row.addView(left, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(context).apply {
            text = "[$value]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11f
            setTextColor(badgeColor)
        })
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
