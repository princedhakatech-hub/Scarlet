package dev.scarlet.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Big UI Upgrade #9: Interactive 4-Step Terminal Onboarding Wizard (`setup`).
 * Probes real Android system states: Default Home, Scarlet Hacker IME enabled,
 * `Install unknown apps` (for in-app updates), and lock length / auto-relock policy.
 */
class ScarletOnboardingView(
    context: Context,
    private val prefs: ScarletPrefs,
    private val actions: SystemActions,
    private val onFinish: () -> Unit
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
            text = "SCARLET :: FIRST-RUN SETUP"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
        header.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(context).apply {
            text = "[SKIP]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(dp(10f), dp(4f), dp(4f), dp(4f))
            setOnClickListener { complete() }
        })
        addView(header)
        topDivider = ScarletPalette.dividerLine(context)
        addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        val scroll = ScrollView(context).apply { setBackgroundColor(ScarletPalette.BLACK) }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(24f))
        }
        scroll.addView(listContainer)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        refresh()
    }

    fun refresh() {
        setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        topDivider.setBackgroundColor(ScarletPalette.BORDER_DIM)
        listContainer.removeAllViews()
        listContainer.addView(TextView(context).apply {
            text = "// optional checklist — tap any step to configure"
            typeface = ScarletPalette.MONO
            textSize = 11.5f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(0, 0, 0, dp(14f))
        })

        val isHome = isDefaultHome()
        val isIme = isScarletImeEnabled()
        val canInstall = runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

        addStep(1, "Default Home Launcher", if (isHome) "OK" else "SET") {
            actions.openHomeSettings()
        }
        addStep(2, "Scarlet Hacker Keyboard (system-wide)", if (isIme) "OK" else "ENABLE") {
            actions.openImeSettings()
        }
        addStep(3, "Install unknown apps (for `update`)", if (canInstall) "OK" else "ALLOW") {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        addStep(4, "Lock string length: ${prefs.challengeLength} chars", "CYCLE") {
            val lengths = listOf(16, 24, 32, 48, 64)
            val idx = lengths.indexOfFirst { it >= prefs.challengeLength }
            val next = if (idx < 0 || lengths[idx] == prefs.challengeLength) {
                lengths[(idx + 1) % lengths.size]
            } else {
                lengths[idx]
            }
            prefs.challengeLength = next
            prefs.regenerateChallenge()
            refresh()
        }
        addStep(5, "Auto-relock policy: ${prefs.relockPolicy.uppercase()}", "CYCLE") {
            val policies = listOf("screen", "5m", "15m", "30m", "off")
            prefs.relockPolicy = policies[(policies.indexOf(prefs.relockPolicy) + 1) % policies.size]
            refresh()
        }

        val doneBtn = TextView(context).apply {
            text = "[ ENTER SCARLET SHELL ]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ScarletPalette.TEXT_MAIN)
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_ACCENT_BG,
                stroke = ScarletPalette.CRIMSON,
                strokePx = dpMin1(1.2f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            setOnClickListener { complete() }
        }
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(20f)
        }
        listContainer.addView(doneBtn, lp)
    }

    private fun complete() {
        prefs.onboardingDone = true
        onFinish()
    }

    private fun isDefaultHome(): Boolean = try {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val res = context.packageManager.resolveActivity(intent, 0)
        res?.activityInfo?.packageName == context.packageName
    } catch (_: Throwable) {
        false
    }

    private fun isScarletImeEnabled(): Boolean = try {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.enabledInputMethodList?.any { it.packageName == context.packageName } == true
    } catch (_: Throwable) {
        false
    }

    private fun addStep(num: Int, title: String, badge: String, onTap: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_BG,
                stroke = if (badge == "OK") ScarletPalette.CRIMSON else ScarletPalette.BORDER_DIM,
                strokePx = dpMin1(1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            setPadding(dp(12f), dp(14f), dp(12f), dp(14f))
            setOnClickListener { onTap() }
        }
        row.addView(TextView(context).apply {
            text = "[$num] $title"
            typeface = ScarletPalette.MONO
            textSize = 12.5f
            setTextColor(ScarletPalette.TEXT_MAIN)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(context).apply {
            text = "[$badge]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 11.5f
            setTextColor(if (badge == "OK") ScarletPalette.TEXT_OK else ScarletPalette.SCARLET_BRIGHT)
        })
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8f)
        }
        listContainer.addView(row, lp)
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
