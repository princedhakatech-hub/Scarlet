package dev.scarlet.shell

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Big UI Upgrade #10: Visual ASCII/Monospace Diagnostics & Stats Dashboard (`stats` / `diag`).
 */
class ScarletDashboardView(
    context: Context,
    private val prefs: ScarletPrefs,
    private val actions: SystemActions,
    private val notes: ScarletNotes,
    private val sessionCountProvider: () -> Int,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val bodyView: TextView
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
            text = "SCARLET :: DIAGNOSTICS & STATS"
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

        val scroll = ScrollView(context).apply { setBackgroundColor(ScarletPalette.BLACK) }
        bodyView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 12.5f
            setLineSpacing(dp(5f).toFloat(), 1f)
            setPadding(dp(16f), dp(16f), dp(16f), dp(24f))
            setTextColor(ScarletPalette.TEXT_MAIN)
            setTextIsSelectable(true)
        }
        scroll.addView(bodyView)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun refresh() {
        setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        val bat = actions.batteryPercent()
        val batBar = ScarletPalette.asciiBar(bat / 100f, 14)

        var ramRatio = 0f
        var ramLabel = "?G"
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val used = (mi.totalMem - mi.availMem).coerceAtLeast(0L)
                ramRatio = if (mi.totalMem > 0L) used.toFloat() / mi.totalMem.toFloat() else 0f
                val availGb = mi.availMem / (1024.0 * 1024.0 * 1024.0)
                val totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
                ramLabel = String.format(java.util.Locale.US, "%.1f / %.1f GB free", availGb, totalGb)
            }
        }
        val ramBar = ScarletPalette.asciiBar(ramRatio, 14)

        val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val ver = pkg?.versionName ?: "?"
        val code = pkg?.longVersionCode ?: 0L
        val certPrefix = actions.appCertSha256().take(16)
        val selfTest = ScarletNative.selfTest()

        bodyView.text = buildString {
            appendLine("// SYSTEM TELEMETRY")
            appendLine("  battery   $batBar  $bat%")
            appendLine("  ram used  $ramBar  $ramLabel")
            appendLine("  network   ${actions.networkLabel()}   |   uptime ${actions.uptimeLabel()}")
            appendLine("  android   ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("  torch     ${if (actions.isTorchOn) "ON" else "OFF"}")
            appendLine()
            appendLine("// BLOOD CORE HEALTH")
            appendLine("  status    ${if (ScarletNative.isNativeReady) "NATIVE ACTIVE" else "FALLBACK"}")
            appendLine("  version   ${ScarletNative.coreVersion}")
            appendLine("  selftest  $selfTest")
            appendLine("  last trap ${ScarletNative.lastTrapSummary ?: "none"}")
            appendLine()
            appendLine("// APP & ANTI-DOOMSCROLL")
            appendLine("  build     SCARLET v$ver (code $code)")
            appendLine("  cert      $certPrefix...")
            appendLine("  apps      ${actions.indexedAppCount()} indexed")
            appendLine("  sessions  ${sessionCountProvider()} open   |   notes ${notes.count()} saved")
            appendLine("  unlocks   ${prefs.unlockCount} total   |   len ${prefs.challengeLength} chars")
            appendLine("  relock    ${prefs.relockPolicy}   |   theme ${prefs.themeId}")
        }
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
