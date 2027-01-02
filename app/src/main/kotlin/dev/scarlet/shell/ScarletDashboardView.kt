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
    private val onRunCommand: (String) -> Unit = {},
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

        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))
        val footer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ScarletPalette.KEY_BG)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        listOf(
            "REFRESH" to { refresh() },
            "STORAGE (DF)" to { onClose(); onRunCommand("df") },
            "CLEAN CACHE" to { onClose(); onRunCommand("storage clean") }
        ).forEachIndexed { i, (label, act) ->
            footer.addView(TextView(context).apply {
                text = "[$label]"
                typeface = ScarletPalette.MONO_BOLD
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(if (i == 0) ScarletPalette.EMERALD_OK else ScarletPalette.TEXT_BODY)
                setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
                setOnClickListener { act() }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(footer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun refresh() {
        setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        val bat = actions.batteryPercent()
        val batBar = blockBar(bat / 100f, 12)

        var ramRatio = 0f
        var ramLabel = "?G"
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val used = (mi.totalMem - mi.availMem).coerceAtLeast(0L)
                ramRatio = if (mi.totalMem > 0L) used.toFloat() / mi.totalMem.toFloat() else 0f
                val usedGb = used / (1024.0 * 1024.0 * 1024.0)
                val totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
                ramLabel = String.format(java.util.Locale.US, "%.1f/%.1fG", usedGb, totalGb)
            }
        }
        val ramBar = blockBar(ramRatio, 12)

        val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val ver = pkg?.versionName ?: "?"
        val code = pkg?.longVersionCode ?: 0L
        val certPrefix = actions.appCertSha256().take(16)
        val selfTest = ScarletNative.selfTest()
        val net = actions.networkLabel()
        val nativeOk = ScarletNative.isNativeReady

        val sb = android.text.SpannableStringBuilder()
        fun header(t: String) {
            val s = sb.length
            sb.append("$t\n")
            sb.setSpan(android.text.style.ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), s, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), s, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        fun row(k: String, v: String, vColor: Int = ScarletPalette.TEXT_MAIN) {
            val ks = sb.length
            sb.append("  ${k.padEnd(10)}")
            sb.setSpan(android.text.style.ForegroundColorSpan(ScarletPalette.TEXT_MUTED), ks, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val vs = sb.length
            sb.append("$v\n")
            sb.setSpan(android.text.style.ForegroundColorSpan(vColor), vs, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        header("// SYSTEM TELEMETRY")
        row("battery", "$batBar  $bat%", if (bat in 1..15) ScarletPalette.TEXT_ERR else ScarletPalette.EMERALD_OK)
        row("ram used", "$ramBar  $ramLabel", if (ramRatio > 0.85f) ScarletPalette.AMBER_WARN else ScarletPalette.TEXT_BODY)
        row("network", "$net   ·   uptime ${actions.uptimeLabel()}", if (net == "OFF") ScarletPalette.TEXT_ERR else ScarletPalette.EMERALD_OK)
        row("android", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})", ScarletPalette.TEXT_BODY)
        row("torch", if (actions.isTorchOn) "ON" else "OFF", if (actions.isTorchOn) ScarletPalette.AMBER_WARN else ScarletPalette.BADGE_OFF)
        sb.append('\n')
        header("// BLOOD CORE HEALTH")
        row("status", if (nativeOk) "NATIVE ACTIVE" else "FALLBACK", if (nativeOk) ScarletPalette.EMERALD_OK else ScarletPalette.AMBER_WARN)
        row("version", ScarletNative.coreVersion, ScarletPalette.TEXT_BODY)
        val selfTestShort = if (selfTest.startsWith("[ok]")) "[ok] blood self-test passed" else selfTest
        row("selftest", selfTestShort, if (selfTest.startsWith("[ok]")) ScarletPalette.EMERALD_OK else ScarletPalette.TEXT_ERR)
        row("last trap", ScarletNative.lastTrapSummary ?: "none", ScarletPalette.TEXT_MUTED)
        sb.append('\n')
        header("// APP & ANTI-DOOMSCROLL")
        row("build", "SCARLET v$ver (code $code)")
        row("cert", "$certPrefix...", ScarletPalette.TEXT_MUTED)
        row("apps", "${actions.indexedAppCount()} indexed", ScarletPalette.TEXT_BODY)
        row("sessions", "${sessionCountProvider()} open   ·   notes ${notes.count()} saved", ScarletPalette.TEXT_BODY)
        row("unlocks", "${prefs.unlockCount} total   ·   len ${prefs.challengeLength} chars", ScarletPalette.TEXT_BODY)
        row("relock", "${prefs.relockPolicy}   ·   theme ${prefs.themeId}", ScarletPalette.TEXT_BODY)
        bodyView.text = sb
    }

    private fun blockBar(ratio: Float, width: Int): String {
        val filled = (ratio.coerceIn(0f, 1f) * width).toInt().coerceIn(0, width)
        return "[" + "█".repeat(filled) + "░".repeat(width - filled) + "]"
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
