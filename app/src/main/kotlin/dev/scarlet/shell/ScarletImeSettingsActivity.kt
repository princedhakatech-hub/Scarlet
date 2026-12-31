package dev.scarlet.shell

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Dedicated settings screen referenced by res/xml/method.xml so opening
 * "Scarlet Hacker Keyboard" settings never dumps the user onto the Home launcher.
 */
class ScarletImeSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(ScarletPalette.BLACK)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ScarletPalette.BLACK)
            setPadding(ScarletPalette.dp(context, 24f), ScarletPalette.dp(context, 48f), ScarletPalette.dp(context, 24f), ScarletPalette.dp(context, 24f))
        }

        root.addView(TextView(this).apply {
            text = "SCARLET_IME :: SETTINGS"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 15f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
            setPadding(0, 0, 0, ScarletPalette.dp(context, 12f))
        })

        root.addView(ScarletPalette.dividerLine(this), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ScarletPalette.dpMin1(this, 1f)
        ))

        root.addView(TextView(this).apply {
            text = "\n" +
                "modes:\n" +
                "  • LOCK   no-paste, no-autocorrect, true-case keys\n" +
                "  • SHELL  ESC / TAB / CTRL / | / > / ← → ↑ ↓\n" +
                "  • CODE   { } [ ] =  + SYM pages 1 & 2\n\n" +
                "tips:\n" +
                "  • tap KB key in system apps to toggle SHELL/CODE\n" +
                "  • double-tap SHFT for CAPS lock\n" +
                "  • hold BKSP / arrows to repeat\n" +
                "  • slide across [____] spacebar to move cursor"
            typeface = ScarletPalette.MONO
            textSize = 13f
            setLineSpacing(ScarletPalette.dpF(context, 4f), 1f)
            setTextColor(ScarletPalette.TEXT_MAIN)
            setPadding(0, ScarletPalette.dp(context, 12f), 0, ScarletPalette.dp(context, 24f))
        })

        val openBtn = TextView(this).apply {
            text = "[ OPEN ANDROID KEYBOARD SETTINGS ]"
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(ScarletPalette.TEXT_MAIN)
            background = ScarletPalette.boxDrawable(
                fill = ScarletPalette.KEY_ACCENT_BG,
                stroke = ScarletPalette.CRIMSON,
                strokePx = ScarletPalette.dpMin1(context, 1f),
                radiusPx = ScarletPalette.dpF(context, 2f)
            )
            setPadding(ScarletPalette.dp(context, 16f), ScarletPalette.dp(context, 14f), ScarletPalette.dp(context, 16f), ScarletPalette.dp(context, 14f))
            setOnClickListener {
                runCatching {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                }
            }
        }
        root.addView(openBtn)

        val closeBtn = TextView(this).apply {
            text = "[ CLOSE ]"
            typeface = ScarletPalette.MONO
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(ScarletPalette.TEXT_MUTED)
            setPadding(0, ScarletPalette.dp(context, 18f), 0, 0)
            setOnClickListener { finish() }
        }
        root.addView(closeBtn)

        setContentView(root)
    }
}
