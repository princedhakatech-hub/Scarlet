package dev.scarlet.shell

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

data class DrawerSessionItem(
    val index: Int,
    val active: Boolean,
    val lineCount: Int,
    val preview: String
)

data class DrawerSnapshot(
    val versionName: String,
    val batteryPct: Int,
    val charging: Boolean,
    val netLabel: String,
    val netSpeed: String,
    val freeRamGb: String,
    val audioBadge: String,
    val ringerBadge: String,
    val hotspotOn: Boolean,
    val wiredOn: Boolean,
    val availableUpdateTag: String?,
    val activePresetId: String,
    val sessions: List<DrawerSessionItem>,
    val pinnedCommands: List<String>,
    val tempUnlockCount: Int,
    val nearestTempCountdown: String,
    val gatedCount: Int,
    val notifEnabled: Boolean,
    val usageEnabled: Boolean,
    val termuxInstalled: Boolean,
    val shizukuInstalled: Boolean,
    val noteCount: Int,
    val noteNames: List<String>,
    val scriptCount: Int,
    val scriptNames: List<String>,
    val recipeCount: Int
)

/**
 * Overhauled slide-out workspace drawer (v0.0.38):
 * - Smooth slide animation + proportional backdrop fade + left-swipe drag-to-close
 * - Cutout-safe header (mini v1 Scarlet Prism) & inset-safe sticky bottom action dock
 * - Live telemetry card, conditional update [INSTALL]|[LOG], tighten-only presets,
 *   sessions manager ([CLR]/[×]), pinned quick cmds, zero-leak status pills & workspace hub
 */
class ScarletDrawerView(
    context: Context,
    private val onSelectSession: (Int) -> Unit,
    private val onNewSession: () -> Unit,
    private val onClearSession: (Int) -> Unit,
    private val onCloseSession: (Int) -> Unit,
    private val onApplyPreset: (String) -> Unit,
    private val onOpenNote: (String) -> Unit,
    private val onOpenConfig: () -> Unit,
    private val onOpenStats: () -> Unit,
    private val onOpenGuide: () -> Unit,
    private val onOpenChangelog: () -> Unit,
    private val onInstallUpdate: () -> Unit,
    private val onLockNow: () -> Unit,
    private val onRunCommand: (String) -> Unit = {},
    private val onDismiss: () -> Unit = {}
) : FrameLayout(context) {

    private val drawerWidthPx: Int = (context.resources.displayMetrics.widthPixels * 0.78f).toInt()
        .coerceIn(dp(260f), dp(324f))
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val flingThresholdPxPerSec = dpF(600f)

    private val backdrop: View
    private val panel: LinearLayout
    private val headerRow: LinearLayout
    private val headerLogo: ImageView
    private val titleView: TextView
    private val closeBtn: TextView
    private val topDivider: View
    private val scrollView: ScrollView
    private val content: LinearLayout
    private val footerDivider: View
    private val footerRow: LinearLayout

    private var openState = false
    private var animatingDismiss = false
    private var activeAnimator: ValueAnimator? = null
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var dragStartTx = 0f
    private var velocityTracker: VelocityTracker? = null

    init {
        isClickable = true

        backdrop = View(context).apply {
            setBackgroundColor(0xB8000000.toInt())
            alpha = 0f
            setOnClickListener { dismissAnimated() }
        }
        addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        panel = object : LinearLayout(context) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        dragStartTx = translationX
                        dragging = false
                        velocityTracker?.recycle()
                        velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        velocityTracker?.addMovement(ev)
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (dx < -touchSlop && abs(dx) > abs(dy) * 1.35f) {
                            dragging = true
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        velocityTracker?.recycle()
                        velocityTracker = null
                    }
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        dragStartTx = translationX
                        velocityTracker?.recycle()
                        velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        velocityTracker?.addMovement(ev)
                        val dx = ev.rawX - downX
                        if (!dragging && dx < -touchSlop && abs(dx) > abs(ev.rawY - downY) * 1.2f) {
                            dragging = true
                        }
                        if (dragging) {
                            val clamped = (dragStartTx + dx).coerceIn(-drawerWidthPx.toFloat(), 0f)
                            translationX = clamped
                            backdrop.alpha = (1f + clamped / drawerWidthPx.toFloat()).coerceIn(0f, 1f)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        var vx = 0f
                        velocityTracker?.let {
                            it.addMovement(ev)
                            it.computeCurrentVelocity(1000)
                            vx = it.xVelocity
                            it.recycle()
                        }
                        velocityTracker = null
                        if (dragging) {
                            dragging = false
                            val shouldClose = abs(translationX) > drawerWidthPx * 0.30f || vx < -flingThresholdPxPerSec
                            if (shouldClose) dismissAnimated() else snapOpenAnimated()
                            return true
                        }
                        return true
                    }
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            translationX = -drawerWidthPx.toFloat()
        }

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(10f), dp(10f))
        }
        headerLogo = ImageView(context).apply {
            setImageResource(R.drawable.scarlet_prism_art)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        titleView = TextView(context).apply {
            text = "SCARLET"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8f), 0, dp(8f), 0)
        }
        closeBtn = TextView(context).apply {
            text = "[×]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12f
            contentDescription = "Close drawer"
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener { dismissAnimated() }
        }
        headerRow.addView(headerLogo, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        headerRow.addView(titleView, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(closeBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        panel.addView(headerRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        topDivider = ScarletPalette.dividerLine(context)
        panel.addView(topDivider, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(14f))
        }
        scrollView.addView(content)
        panel.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        footerDivider = ScarletPalette.dividerLine(context)
        panel.addView(footerDivider, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(8f), dp(8f), dp(10f))
        }
        panel.addView(footerRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(panel, LayoutParams(drawerWidthPx, LayoutParams.MATCH_PARENT, Gravity.START))

        setOnApplyWindowInsetsListener { _, insets ->
            val topInset: Int
            val botInset: Int
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                topInset = bars.top
                botInset = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                botInset = insets.systemWindowInsetBottom
            }
            headerRow.setPadding(dp(14f), dp(12f) + topInset, dp(10f), dp(10f))
            footerRow.setPadding(dp(8f), dp(8f), dp(8f), dp(10f) + botInset)
            insets
        }
    }

    fun isDrawerOpen(): Boolean = openState && !animatingDismiss && visibility == View.VISIBLE

    fun showAnimated(snapshot: DrawerSnapshot) {
        activeAnimator?.cancel()
        animatingDismiss = false
        openState = true
        populate(snapshot)
        visibility = View.VISIBLE
        requestApplyInsets()

        if (!ScarletPalette.animationsEnabled(context)) {
            panel.translationX = 0f
            backdrop.alpha = 1f
            return
        }
        val startTx = if (panel.translationX < 0f && panel.translationX > -drawerWidthPx.toFloat()) {
            panel.translationX
        } else {
            -drawerWidthPx.toFloat()
        }
        val startAlpha = backdrop.alpha.coerceIn(0f, 1f)
        panel.translationX = startTx
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 170L
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                panel.translationX = startTx + (0f - startTx) * f
                backdrop.alpha = startAlpha + (1f - startAlpha) * f
            }
            start()
        }
    }

    fun dismissAnimated(onDone: (() -> Unit)? = null) {
        if (visibility != View.VISIBLE && !openState) {
            onDone?.invoke()
            return
        }
        activeAnimator?.cancel()
        openState = false
        animatingDismiss = true

        val finish: () -> Unit = {
            animatingDismiss = false
            visibility = View.GONE
            panel.translationX = -drawerWidthPx.toFloat()
            backdrop.alpha = 0f
            onDone?.invoke()
            onDismiss()
        }

        if (!ScarletPalette.animationsEnabled(context)) {
            finish()
            return
        }
        val startTx = panel.translationX
        val endTx = -drawerWidthPx.toFloat()
        val startAlpha = backdrop.alpha
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 150L
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                panel.translationX = startTx + (endTx - startTx) * f
                backdrop.alpha = startAlpha * (1f - f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) finish()
                }
            })
            start()
        }
    }

    private fun snapOpenAnimated() {
        activeAnimator?.cancel()
        if (!ScarletPalette.animationsEnabled(context)) {
            panel.translationX = 0f
            backdrop.alpha = 1f
            return
        }
        val startTx = panel.translationX
        val startAlpha = backdrop.alpha
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 120L
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                panel.translationX = startTx * (1f - f)
                backdrop.alpha = startAlpha + (1f - startAlpha) * f
            }
            start()
        }
    }

    fun populate(snap: DrawerSnapshot) {
        panel.background = ScarletPalette.boxDrawable(
            fill = ScarletPalette.BLACK,
            stroke = ScarletPalette.BORDER_KEY,
            strokePx = dpMin1(1f),
            radiusPx = 0f
        )
        headerRow.setBackgroundColor(ScarletPalette.KEY_BG)
        titleView.text = "SCARLET v${snap.versionName}"
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        closeBtn.setTextColor(ScarletPalette.TEXT_MUTED)
        closeBtn.background = pressDrawable(Color.TRANSPARENT, Color.TRANSPARENT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        footerDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        footerRow.setBackgroundColor(ScarletPalette.KEY_BG)

        content.removeAllViews()

        // 1. Tappable Live Telemetry Card -> stats dashboard
        val bolt = if (snap.charging) "⚡" else ""
        val speedPart = if (snap.netLabel != "OFF" && snap.netSpeed.isNotBlank()) " (${snap.netSpeed})" else ""
        val line1 = SpannableStringBuilder("BAT ${snap.batteryPct}%$bolt · ${snap.netLabel}$speedPart · RAM ${snap.freeRamGb}")
        val netStart = line1.indexOf(snap.netLabel)
        if (netStart >= 0) {
            line1.setSpan(
                ForegroundColorSpan(if (snap.netLabel == "OFF") ScarletPalette.TEXT_ERR else ScarletPalette.EMERALD_OK),
                netStart, netStart + snap.netLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        val badges = buildList {
            if (snap.hotspotOn) add("AP")
            if (snap.audioBadge.isNotBlank()) add(snap.audioBadge)
            if (snap.wiredOn) add("HP")
            if (snap.ringerBadge.isNotBlank()) add(snap.ringerBadge)
        }.joinToString("  ")

        val teleCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = pressDrawable(ScarletPalette.KEY_BG, ScarletPalette.BORDER_DIM)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            contentDescription = "Open stats dashboard"
            setOnClickListener { dismissAnimated { onOpenStats() } }
        }
        teleCard.addView(TextView(context).apply {
            text = line1
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        teleCard.addView(TextView(context).apply {
            text = if (badges.isNotEmpty()) "$badges   ·   tap for stats" else "tap for stats dashboard"
            typeface = ScarletPalette.MONO
            textSize = 9.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(0, dp(3f), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        content.addView(teleCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6f)
        })

        // 2. Conditional Update Banner (only when update available)
        if (!snap.availableUpdateTag.isNullOrBlank()) {
            val upRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ScarletPalette.boxDrawable(
                    fill = ScarletPalette.KEY_PRESSED,
                    stroke = ScarletPalette.AMBER_WARN,
                    strokePx = dpMin1(1f),
                    radiusPx = dpF(3f)
                )
                setPadding(dp(8f), dp(6f), dp(6f), dp(6f))
            }
            upRow.addView(TextView(context).apply {
                text = "UPDATE ${snap.availableUpdateTag}"
                typeface = ScarletPalette.MONO_BOLD
                textSize = 10f
                setTextColor(ScarletPalette.AMBER_WARN)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            upRow.addView(miniPill("INSTALL", ScarletPalette.AMBER_WARN, ScarletPalette.AMBER_WARN) {
                dismissAnimated { onInstallUpdate() }
            }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(4f)
            })
            upRow.addView(miniPill("LOG", ScarletPalette.TEXT_MAIN, ScarletPalette.BORDER_KEY) {
                dismissAnimated { onOpenChangelog() }
            })
            content.addView(upRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            })
        }

        // 3. // PRESETS (safe, non-blocking, tighten-only workspace presets)
        addSection("// PRESETS")
        val presetRow1 = listOf("normal" to "NORMAL", "comm" to "COMM", "dev" to "DEV (KB)")
        val presetRow2 = listOf("night" to "NIGHT", "minimal" to "MINIMAL")
        addPresetChipRow(presetRow1, snap.activePresetId)
        addPresetChipRow(presetRow2, snap.activePresetId)

        // 4. // SESSIONS (N/5) with inline [CLR] & [×]
        val sessHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, dp(4f))
        }
        sessHeader.addView(TextView(context).apply {
            text = "// SESSIONS (${snap.sessions.size}/5)"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10f
            setTextColor(ScarletPalette.TEXT_DIM)
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (snap.sessions.size < 5) {
            sessHeader.addView(miniPill("+ NEW", ScarletPalette.SCARLET_BRIGHT, ScarletPalette.CRIMSON) {
                dismissAnimated { onNewSession() }
            })
        }
        content.addView(sessHeader)

        for (s in snap.sessions) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pressDrawable(
                    fill = if (s.active) ScarletPalette.KEY_PRESSED else Color.TRANSPARENT,
                    stroke = if (s.active) ScarletPalette.CRIMSON else ScarletPalette.BORDER_DIM
                )
                setPadding(dp(8f), dp(6f), dp(6f), dp(6f))
            }
            val mainTap = TextView(context).apply {
                val mark = if (s.active) ">" else " "
                text = "$mark [${s.index + 1}] ${s.preview} · ${s.lineCount}L"
                typeface = if (s.active) ScarletPalette.MONO_BOLD else ScarletPalette.MONO
                textSize = 10.5f
                setTextColor(if (s.active) ScarletPalette.TEXT_MAIN else ScarletPalette.TEXT_BODY)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener { dismissAnimated { onSelectSession(s.index) } }
            }
            row.addView(mainTap, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(miniPill("CLR", ScarletPalette.TEXT_MUTED, ScarletPalette.BORDER_DIM, "Clear session ${s.index + 1}") {
                dismissAnimated { onClearSession(s.index) }
            })
            if (snap.sessions.size > 1) {
                row.addView(miniPill("×", ScarletPalette.TEXT_ERR, ScarletPalette.BORDER_DIM, "Close session ${s.index + 1}") {
                    dismissAnimated { onCloseSession(s.index) }
                }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4f)
                })
            }
            content.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            })
        }

        // 5. // PINNED (2-column compact chip grid, max 6)
        addSection("// PINNED")
        val pins = snap.pinnedCommands.take(ScarletPrefs.MAX_PINNED_DRAWER_CMDS)
        var pi = 0
        while (pi < pins.size) {
            val pairRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val cmdA = pins[pi]
            pairRow.addView(gridChip(cmdA, ScarletPalette.TEXT_MAIN, ScarletPalette.BORDER_DIM) {
                dismissAnimated { onRunCommand(cmdA) }
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) })
            if (pi + 1 < pins.size) {
                val cmdB = pins[pi + 1]
                pairRow.addView(gridChip(cmdB, ScarletPalette.TEXT_MAIN, ScarletPalette.BORDER_DIM) {
                    dismissAnimated { onRunCommand(cmdB) }
                }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            } else {
                pairRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            }
            content.addView(pairRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            })
            pi += 2
        }

        // 6. // STATUS (2-column pills, zero hidden app names ever!)
        addSection("// STATUS")
        val tempLabel = if (snap.tempUnlockCount > 0 && snap.nearestTempCountdown.isNotBlank()) {
            "TEMP: ${snap.tempUnlockCount} (${snap.nearestTempCountdown})"
        } else {
            "TEMP: ${snap.tempUnlockCount}"
        }
        val statusPairs = listOf(
            Triple(tempLabel, if (snap.tempUnlockCount > 0) ScarletPalette.AMBER_WARN else ScarletPalette.TEXT_MUTED, "allow-temp list"),
            Triple("GATED: ${snap.gatedCount}", ScarletPalette.TEXT_ERR, "gates"),
            Triple(if (snap.notifEnabled) "MSGS: ON" else "MSGS: SETUP", if (snap.notifEnabled) ScarletPalette.EMERALD_OK else ScarletPalette.AMBER_WARN, if (snap.notifEnabled) "msgs" else "notif setup"),
            Triple(if (snap.usageEnabled) "USAGE: ON" else "USAGE: SETUP", if (snap.usageEnabled) ScarletPalette.EMERALD_OK else ScarletPalette.AMBER_WARN, if (snap.usageEnabled) "usage" else "usage setup"),
            Triple(if (snap.termuxInstalled) "TERMUX: OK" else "TERMUX: SETUP", if (snap.termuxInstalled) ScarletPalette.EMERALD_OK else ScarletPalette.TEXT_MUTED, if (snap.termuxInstalled) "tx status" else "tx setup"),
            Triple(if (snap.shizukuInstalled) "SHIZUKU: OK" else "SHIZUKU: OFF", if (snap.shizukuInstalled) ScarletPalette.EMERALD_OK else ScarletPalette.TEXT_MUTED, if (snap.shizukuInstalled) "sh status" else "sh setup")
        )
        var si = 0
        while (si < statusPairs.size) {
            val sr = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val (lA, cA, cmdA) = statusPairs[si]
            sr.addView(gridChip(lA, cA, ScarletPalette.BORDER_DIM) {
                dismissAnimated { onRunCommand(cmdA) }
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) })
            if (si + 1 < statusPairs.size) {
                val (lB, cB, cmdB) = statusPairs[si + 1]
                sr.addView(gridChip(lB, cB, ScarletPalette.BORDER_DIM) {
                    dismissAnimated { onRunCommand(cmdB) }
                }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
            content.addView(sr, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            })
            si += 2
        }

        // 7. // WORKSPACE (Notes / Scripts / Recipes / Files)
        addSection("// WORKSPACE")

        // Notes (up to 8 recent + [+ NEW])
        addWorkspaceRowHeader("Notes (${snap.noteCount})", listOf("+ NEW" to { dismissAnimated { onRunCommand("note") } }))
        if (snap.noteNames.isEmpty()) {
            content.addView(TextView(context).apply {
                text = "  (none — tap + NEW or run `note`)"
                typeface = ScarletPalette.MONO
                textSize = 10f
                setTextColor(ScarletPalette.TEXT_DIM)
                setPadding(0, dp(2f), 0, dp(6f))
            })
        } else {
            val shown = snap.noteNames.take(8)
            var ni = 0
            while (ni < shown.size) {
                val nr = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val nA = shown[ni]
                nr.addView(gridChip(nA, ScarletPalette.TEXT_BODY, ScarletPalette.BORDER_DIM) {
                    dismissAnimated { onOpenNote(nA) }
                }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) })
                if (ni + 1 < shown.size) {
                    val nB = shown[ni + 1]
                    nr.addView(gridChip(nB, ScarletPalette.TEXT_BODY, ScarletPalette.BORDER_DIM) {
                        dismissAnimated { onOpenNote(nB) }
                    }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                } else {
                    nr.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                }
                content.addView(nr, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(3f)
                })
                ni += 2
            }
        }

        // Scripts (.scar, up to 5 + [ALL])
        addWorkspaceRowHeader("Scripts (${snap.scriptCount})", listOf("ALL" to { dismissAnimated { onRunCommand("script list") } }))
        for (sc in snap.scriptNames.take(5)) {
            val sr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pressDrawable(ScarletPalette.KEY_BG, ScarletPalette.BORDER_DIM)
                setPadding(dp(8f), dp(5f), dp(6f), dp(5f))
            }
            sr.addView(TextView(context).apply {
                text = sc
                typeface = ScarletPalette.MONO
                textSize = 10.5f
                setTextColor(ScarletPalette.TEXT_BODY)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            sr.addView(miniPill("RUN", ScarletPalette.EMERALD_OK, ScarletPalette.BORDER_DIM) {
                dismissAnimated { onRunCommand("script run $sc") }
            })
            content.addView(sr, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(3f)
            })
        }

        // Recipes (comm-only seeded by default)
        addWorkspaceRowHeader(
            "Recipes (${snap.recipeCount})",
            listOf(
                "LS" to { dismissAnimated { onRunCommand("cmd ls") } },
                "CATS" to { dismissAnimated { onRunCommand("cmd cats") } }
            )
        )

        // Files
        addWorkspaceRowHeader(
            "Files",
            listOf(
                "ALL" to { dismissAnimated { onRunCommand("files") } },
                "DL" to { dismissAnimated { onRunCommand("files dl") } }
            )
        )

        // 8. Sticky Bottom Footer Dock (always reachable, outside ScrollView!)
        footerRow.removeAllViews()
        val dockItems = listOf(
            Triple("GUIDE", false) { dismissAnimated { onOpenGuide() } },
            Triple("CONFIG", false) { dismissAnimated { onOpenConfig() } },
            Triple("LOG", false) { dismissAnimated { onOpenChangelog() } },
            Triple("LOCK", true) { dismissAnimated { onLockNow() } }
        )
        for ((idx, item) in dockItems.withIndex()) {
            val (lbl, isLock, action) = item
            val btn = TextView(context).apply {
                text = lbl
                typeface = ScarletPalette.MONO_BOLD
                textSize = 10f
                gravity = Gravity.CENTER
                contentDescription = if (isLock) "Engage lock gate" else lbl
                setTextColor(if (isLock) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_MAIN)
                background = pressDrawable(
                    fill = if (isLock) ScarletPalette.KEY_PRESSED else ScarletPalette.BLACK,
                    stroke = if (isLock) ScarletPalette.CRIMSON else ScarletPalette.BORDER_DIM
                )
                setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                setOnClickListener { action() }
            }
            footerRow.addView(btn, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < dockItems.lastIndex) marginEnd = dp(5f)
            })
        }
    }

    private fun addPresetChipRow(items: List<Pair<String, String>>, activeId: String) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((idx, pair) in items.withIndex()) {
            val (id, label) = pair
            val active = activeId == id
            val chip = TextView(context).apply {
                text = if (active) "$label*" else label
                typeface = ScarletPalette.MONO_BOLD
                textSize = 10f
                gravity = Gravity.CENTER
                contentDescription = "Apply $label preset"
                setTextColor(if (active) ScarletPalette.SCARLET_BRIGHT else ScarletPalette.TEXT_MAIN)
                background = pressDrawable(
                    fill = if (active) ScarletPalette.KEY_PRESSED else ScarletPalette.KEY_BG,
                    stroke = if (active) ScarletPalette.CRIMSON else ScarletPalette.BORDER_DIM
                )
                setPadding(dp(4f), dp(7f), dp(4f), dp(7f))
                setOnClickListener { dismissAnimated { onApplyPreset(id) } }
            }
            row.addView(chip, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < items.lastIndex) marginEnd = dp(4f)
            })
        }
        content.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4f)
        })
    }

    private fun addWorkspaceRowHeader(label: String, pills: List<Pair<String, () -> Unit>>) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(4f))
        }
        row.addView(TextView(context).apply {
            text = label
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        for ((idx, pair) in pills.withIndex()) {
            val (pLabel, onTap) = pair
            row.addView(miniPill(pLabel, ScarletPalette.TEXT_MAIN, ScarletPalette.BORDER_DIM, onTap = onTap),
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    if (idx < pills.lastIndex) marginEnd = dp(4f)
                }
            )
        }
        content.addView(row)
    }

    private fun addSection(title: String) {
        content.addView(TextView(context).apply {
            text = title
            typeface = ScarletPalette.MONO_BOLD
            textSize = 10f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, dp(12f), 0, dp(4f))
        })
    }

    private fun gridChip(label: String, textColor: Int, strokeColor: Int, onTap: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            typeface = ScarletPalette.MONO
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textColor)
            background = pressDrawable(ScarletPalette.KEY_BG, strokeColor)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            setOnClickListener { onTap() }
        }

    private fun miniPill(
        label: String,
        textColor: Int,
        strokeColor: Int,
        desc: String? = null,
        onTap: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = ScarletPalette.MONO_BOLD
        textSize = 9.5f
        setTextColor(textColor)
        contentDescription = desc ?: label
        background = pressDrawable(ScarletPalette.BLACK, strokeColor)
        setPadding(dp(6f), dp(3f), dp(6f), dp(3f))
        setOnClickListener { onTap() }
    }

    private fun pressDrawable(fill: Int, stroke: Int): Drawable = StateListDrawable().apply {
        val radius = dpF(3f)
        val strokePx = dpMin1(1f)
        addState(
            intArrayOf(android.R.attr.state_pressed),
            ScarletPalette.boxDrawable(ScarletPalette.KEY_PRESSED, ScarletPalette.BORDER_KEY, strokePx, radius)
        )
        addState(
            intArrayOf(android.R.attr.state_focused),
            ScarletPalette.boxDrawable(ScarletPalette.KEY_PRESSED, ScarletPalette.BORDER_KEY, strokePx, radius)
        )
        addState(
            intArrayOf(),
            ScarletPalette.boxDrawable(fill, stroke, strokePx, radius)
        )
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpF(v: Float): Float = ScarletPalette.dpF(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
