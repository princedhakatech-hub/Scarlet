package dev.scarlet.shell

import android.content.Context
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Big UI Upgrade #1: Interactive OLED Scarlet Control Center (`config`).
 * Keeps `settings` strictly for Android System Settings while providing real clickable
 * toggles for every Scarlet setting (theme, locklen, relock, font, kb, preview bar,
 * zen mode, haptics, volume CTRL, export JSON, and system permission links).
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
    private val onRequireGate: (String) -> Unit = {},
    private val onSoundPreview: () -> Unit = {},
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val listContainer: LinearLayout
    private val titleView: TextView
    private val topDivider: android.view.View

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
        }
        titleView = TextView(context).apply {
            text = "SCARLET :: CONTROL CENTER"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
        header.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(context).apply {
            text = "[CLOSE]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
            setPadding(dp(10f), dp(4f), dp(4f), dp(4f))
            setOnClickListener { onClose() }
        })
        addView(header)
        topDivider = ScarletPalette.dividerLine(context)
        addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        val scroll = ScrollView(context).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(24f))
        }
        scroll.addView(listContainer)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        rebuild()
    }

    fun rebuild() {
        setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        listContainer.removeAllViews()

        addSection("// VISUAL & INPUT")
        addOptionRow("theme", prefs.themeId.uppercase()) {
            val themes = listOf("blood", "crimson", "ember", "sunlight", "hud")
            val next = themes[(themes.indexOf(prefs.themeId) + 1) % themes.size]
            prefs.themeId = next
            ScarletPalette.applyTheme(next)
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("prompt symbol (cmd: prompt <any>)", prefs.promptSymbol) {
            val presets = ScarletPrefs.PROMPT_PRESETS
            val idx = presets.indexOf(prefs.promptSymbol)
            prefs.promptSymbol = if (idx < 0) presets[0] else presets[(idx + 1) % presets.size]
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("font scale", prefs.fontScale.uppercase()) {
            val scales = listOf("sm", "md", "lg")
            prefs.fontScale = scales[(scales.indexOf(prefs.fontScale) + 1) % scales.size]
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("keyboard row", prefs.keyboardMode.uppercase()) {
            prefs.keyboardMode = if (prefs.keyboardMode == "shell") "code" else "shell"
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("kb click sound", prefs.kbSound.uppercase()) {
            val presets = ScarletSoundEngine.PRESETS
            val idx = presets.indexOf(prefs.kbSound)
            prefs.kbSound = presets[(idx + 1) % presets.size]
            onSettingsChanged()
            onSoundPreview()
            rebuild()
        }
        addOptionRow("kb key popup", onOff(prefs.kbPopup)) {
            prefs.kbPopup = !prefs.kbPopup
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("hide system status bar", onOff(prefs.immersiveStatusBar)) {
            prefs.immersiveStatusBar = !prefs.immersiveStatusBar
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("live preview bar", onOff(prefs.previewBarEnabled)) {
            prefs.previewBarEnabled = !prefs.previewBarEnabled
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("zen mode", onOff(prefs.zenMode)) {
            prefs.zenMode = !prefs.zenMode
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("haptic feedback", onOff(prefs.hapticsEnabled)) {
            prefs.hapticsEnabled = !prefs.hapticsEnabled
            onSettingsChanged()
            rebuild()
        }
        addOptionRow("vol-down = CTRL", onOff(prefs.volCtrlEnabled)) {
            prefs.volCtrlEnabled = !prefs.volCtrlEnabled
            onSettingsChanged()
            rebuild()
        }

        addSection("// ANTI-DOOMSCROLL LOCK")
        addOptionRow("lock string len", "${prefs.challengeLength} CHARS") {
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
        addOptionRow("auto-relock", prefs.relockPolicy.uppercase()) {
            val policies = listOf("gate", "screen-strict", "screen", "5m", "15m", "30m", "off")
            val idx = policies.indexOf(prefs.relockPolicy)
            val next = policies[(idx + 1) % policies.size]
            if (next == "off" && prefs.relockPolicy != "off") {
                onClose()
                onRequireGate("relock_off")
            } else {
                prefs.relockPolicy = next
                onSettingsChanged()
                rebuild()
            }
        }
        addOptionRow("auto-gate games", onOff(prefs.autoGateGames)) {
            if (prefs.autoGateGames) {
                onClose()
                onRequireGate("disable_auto_gate_games")
            } else {
                prefs.autoGateGames = true
                onSettingsChanged()
                rebuild()
            }
        }
        addActionRow("gated apps (edit: gate/allow)", "[${actions.countGatedInstalled(prefs.getGatedPackages(), prefs.autoGateGames)} HIDDEN]") {
            onClose()
            onRequireGate("show_gates")
        }

        addSection("// SYSTEM & SETUP")
        val availVer = availableUpdateProvider()
        if (availVer != null) {
            addActionRow("update available", "[UPDATE -> $availVer]") {
                onClose()
                onUpdateAction()
            }
        } else {
            addActionRow("check update", "[CHECK]") {
                onClose()
                onUpdateAction()
            }
        }
        addActionRow("run onboarding wizard", "[SETUP]") { onOpenSetup() }
        addActionRow("default home launcher", "[GATED]") {
            onClose()
            onRequireGate("normal_home")
        }
        addActionRow("scarlet hacker keyboard", "[ENABLE]") { actions.openImeSettings() }
        addActionRow("battery optimization", "[CHECK]") { actions.openBatterySettings() }
        addActionRow("export backup (SAF)", "[SAVE]") {
            onClose()
            onExportJson("SAF_EXPORT")
        }
        addActionRow("import backup (SAF)", "[GATED]") {
            onClose()
            onRequireGate("import_backup")
        }
    }

    private fun onOff(v: Boolean): String = if (v) "ON" else "OFF"

    private fun addSection(title: String) {
        listContainer.addView(TextView(context).apply {
            text = title
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(16f), 0, dp(6f))
        })
    }

    private fun addOptionRow(label: String, value: String, onTap: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = ScarletPalette.BORDER_DIM,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            setOnClickListener {
                if (prefs.hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onTap()
            }
        }
        row.addView(TextView(context).apply {
            text = label
            typeface = ScarletPalette.MONO
            textSize = 13f
            setTextColor(ScarletPalette.TEXT_MAIN)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(context).apply {
            text = "[$value]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        })
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        }
        listContainer.addView(row, lp)
    }

    private fun addActionRow(label: String, badge: String, onTap: () -> Unit) {
        addOptionRow(label, badge.trim('[', ']'), onTap)
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
