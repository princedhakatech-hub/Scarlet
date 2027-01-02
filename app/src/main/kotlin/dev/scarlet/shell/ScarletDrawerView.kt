package dev.scarlet.shell

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Big UI Upgrade #4: Left-Edge Slide-Out Drawer (Termux-style).
 * Zero clutter on the home screen — swipe right from left edge or run `drawer` to reveal
 * Sessions (+ New), Quick Telemetry, Saved Notes, and direct `[CONFIG]` / `[STATS]` / `[LOCK]` actions.
 */
class ScarletDrawerView(
    context: Context,
    private val actions: SystemActions,
    private val notes: ScarletNotes,
    private val onSelectSession: (Int) -> Unit,
    private val onNewSession: () -> Unit,
    private val onOpenNote: (String) -> Unit,
    private val onOpenConfig: () -> Unit,
    private val onOpenStats: () -> Unit,
    private val onOpenSetup: () -> Unit,
    private val onLockNow: () -> Unit,
    private val onRunCommand: (String) -> Unit = {},
    private val onDismiss: () -> Unit
) : FrameLayout(context) {

    private val panel: LinearLayout
    private val content: LinearLayout
    private val titleView: TextView
    private val topDivider: View

    init {
        // Semi-transparent OLED backdrop tap-to-dismiss
        setBackgroundColor(0xAA000000.toInt())
        setOnClickListener { onDismiss() }

        val drawerWidth = (context.resources.displayMetrics.widthPixels * 0.72f).toInt()
            .coerceIn(dp(230f), dp(310f))

        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ScarletPalette.BLACK)
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.BLACK,
                stroke = ScarletPalette.BORDER_KEY,
                strokePx = dpMin1(1f),
                radiusPx = 0f
            )
            isClickable = true
        }

        titleView = TextView(context).apply {
            text = "SCARLET :: DRAWER"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
            setPadding(dp(16f), dp(16f), dp(16f), dp(12f))
        }
        panel.addView(titleView)
        topDivider = ScarletPalette.dividerLine(context)
        panel.addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        val scroll = ScrollView(context)
        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(20f))
        }
        scroll.addView(content)
        panel.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        addView(panel, LayoutParams(drawerWidth, LayoutParams.MATCH_PARENT, Gravity.START))
    }

    fun populate(sessionCount: Int, activeSessionIdx: Int) {
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        panel.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.BLACK,
            stroke = ScarletPalette.BORDER_KEY,
            strokePx = dpMin1(1f),
            radiusPx = 0f
        )
        content.removeAllViews()

        val bat = actions.batteryPercent()
        val net = actions.networkLabel()
        val statSb = android.text.SpannableStringBuilder("BAT $bat%  ·  $net  ·  RAM ${actions.freeRamGb()}")
        val netStart = statSb.indexOf(net)
        if (netStart >= 0) {
            statSb.setSpan(
                android.text.style.ForegroundColorSpan(if (net == "OFF") ScarletPalette.TEXT_ERR else ScarletPalette.EMERALD_OK),
                netStart, netStart + net.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        content.addView(TextView(context).apply {
            text = statSb
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(0, dp(2f), 0, dp(10f))
        })

        addSection("// SESSIONS")
        for (i in 0 until sessionCount) {
            val active = i == activeSessionIdx
            addItem(if (active) "> [${i + 1}] session ${i + 1}  (active)" else "  [${i + 1}] session ${i + 1}", active) {
                onSelectSession(i)
                onDismiss()
            }
        }
        if (sessionCount < 5) {
            addItem("+ new session", false) {
                onNewSession()
                onDismiss()
            }
        }

        val savedNotes = notes.listNotes().take(5)
        addSection("// NOTES (${savedNotes.size})")
        if (savedNotes.isEmpty()) {
            content.addView(TextView(context).apply {
                text = "  (none — type `note`)"
                typeface = ScarletPalette.MONO
                textSize = 11.5f
                setTextColor(ScarletPalette.TEXT_DIM)
                setPadding(0, dp(4f), 0, dp(6f))
            })
        } else {
            for (n in savedNotes) {
                addItem("  $n", false) {
                    onOpenNote(n)
                    onDismiss()
                }
            }
        }

        addSection("// QUICK TOOLS")
        addItem("[COPY]    copy last output", false) { onDismiss(); onRunCommand("copy last") }
        addItem("[ALIASES] contact nicknames", false) { onDismiss(); onRunCommand("contact list") }
        addItem("[TEMP]    temp unlock timers", false) { onDismiss(); onRunCommand("allow-temp list") }
        addItem("[DF]      storage & RAM", false) { onDismiss(); onRunCommand("df") }
        addItem("[CLEAR]   wipe active tab", false) { onDismiss(); onRunCommand("tab clear") }

        addSection("// ACTIONS")
        addItem("[CONFIG]  control center", false) { onDismiss(); onOpenConfig() }
        addItem("[STATS]   diagnostics", false) { onDismiss(); onOpenStats() }
        addItem("[SETUP]   onboarding", false) { onDismiss(); onOpenSetup() }
        addItem("[LOCK]    engage gate", true) { onDismiss(); onLockNow() }
    }

    private fun addSection(title: String) {
        content.addView(TextView(context).apply {
            text = title
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(14f), 0, dp(4f))
        })
    }

    private fun addItem(label: String, highlight: Boolean, onTap: () -> Unit) {
        content.addView(TextView(context).apply {
            text = label
            typeface = if (highlight) ScarletPalette.MONO_BOLD else ScarletPalette.MONO
            textSize = 12f
            setTextColor(if (highlight) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_MAIN)
            background = if (highlight) ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_PRESSED,
                stroke = ScarletPalette.CRIMSON,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 3f)
            ) else null
            setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
            setOnClickListener { onTap() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(3f)
        })
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
