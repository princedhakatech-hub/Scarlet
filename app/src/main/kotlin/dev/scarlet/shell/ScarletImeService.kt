package dev.scarlet.shell

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout

/**
 * System-wide Android InputMethodService hosting the Scarlet Hacker Keyboard.
 * Plan 1 upgrades:
 * - Selection-aware backspace (`getSelectedText` check)
 * - Respects `IME_FLAG_NO_ENTER_ACTION` for multiline apps (Termux/notes/messages)
 * - Dynamic Enter action keycap (`GO`, `SRCH`, `SEND`, `DONE`, `NEXT`, `RET`/`EXEC`)
 * - Resets stuck modifiers cleanly on `onFinishInputView`
 * - Bottom gesture-bar / navigation-bar `WindowInsets` padding
 * - Punctuation `CTRL` combos (`CTRL+[`, `CTRL+]`, `CTRL+/`)
 * - `KB` mode cycle button (SHELL <-> CODE) system-wide
 */
class ScarletImeService : InputMethodService() {
    private var imeView: ScarletImeView? = null
    private var container: FrameLayout? = null
    private var soundEngine: ScarletSoundEngine? = null
    private var manualMode: ScarletImeView.Mode = ScarletImeView.Mode.SHELL

    override fun onCreateInputView(): View {
        val wrap = FrameLayout(this).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }

        val engine = ScarletSoundEngine(this)
        val prefs = ScarletPrefs(this)
        engine.setPreset(prefs.kbSound)
        soundEngine = engine

        val view = ScarletImeView(this, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                currentInputConnection?.commitText(text, 1)
            }

            override fun onBackspace() {
                val ic = currentInputConnection ?: return
                val selected = ic.getSelectedText(0)
                if (!selected.isNullOrEmpty()) {
                    ic.commitText("", 1)
                } else {
                    ic.deleteSurroundingText(1, 0)
                }
            }

            override fun onEnter() {
                val ic = currentInputConnection ?: return
                val imeOpts = currentInputEditorInfo?.imeOptions ?: 0
                val noEnterAction = (imeOpts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
                val actionId = imeOpts and EditorInfo.IME_MASK_ACTION
                if (!noEnterAction && (
                        actionId == EditorInfo.IME_ACTION_GO ||
                            actionId == EditorInfo.IME_ACTION_SEARCH ||
                            actionId == EditorInfo.IME_ACTION_SEND ||
                            actionId == EditorInfo.IME_ACTION_DONE ||
                            actionId == EditorInfo.IME_ACTION_NEXT
                        )
                ) {
                    ic.performEditorAction(actionId)
                } else {
                    sendKey(ic, KeyEvent.KEYCODE_ENTER)
                }
            }

            override fun onSpecial(code: String) {
                val ic = currentInputConnection ?: return
                when (code) {
                    "ESC" -> sendKey(ic, KeyEvent.KEYCODE_ESCAPE)
                    "TAB" -> sendKey(ic, KeyEvent.KEYCODE_TAB)
                    "UP" -> sendKey(ic, KeyEvent.KEYCODE_DPAD_UP)
                    "DOWN" -> sendKey(ic, KeyEvent.KEYCODE_DPAD_DOWN)
                    "LEFT" -> sendKey(ic, KeyEvent.KEYCODE_DPAD_LEFT)
                    "RIGHT" -> sendKey(ic, KeyEvent.KEYCODE_DPAD_RIGHT)
                    "HIDE" -> requestHideSelf(0)
                    "KB_CYCLE" -> {
                        manualMode = if (manualMode == ScarletImeView.Mode.SHELL) {
                            ScarletImeView.Mode.CODE
                        } else {
                            ScarletImeView.Mode.SHELL
                        }
                        imeView?.mode = manualMode
                    }
                    else -> if (code.startsWith("CTRL+") && code.length == 6) {
                        sendCtrlCombo(ic, code[5])
                    }
                }
            }

            private fun sendKey(ic: InputConnection, keyCode: Int) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }

            private fun sendCtrlCombo(ic: InputConnection, ch: Char) {
                val keyCode = when (ch) {
                    '[' -> KeyEvent.KEYCODE_LEFT_BRACKET
                    ']' -> KeyEvent.KEYCODE_RIGHT_BRACKET
                    '\\' -> KeyEvent.KEYCODE_BACKSLASH
                    '/' -> KeyEvent.KEYCODE_SLASH
                    '-' -> KeyEvent.KEYCODE_MINUS
                    else -> KeyEvent.keyCodeFromString("KEYCODE_" + ch.uppercaseChar())
                }
                if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                    ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, keyCode, 0, KeyEvent.META_CTRL_ON))
                    ic.sendKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, keyCode, 0, KeyEvent.META_CTRL_ON))
                }
            }
        }).apply {
            mode = manualMode
            showModeCycleKey = true
            showHideKey = true
            hapticsEnabled = prefs.hapticsEnabled
            popupEnabled = prefs.kbPopup
            soundEngine = engine
        }

        val kbHeight = ScarletPalette.recommendedKeyboardHeightPx(this)
        wrap.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kbHeight))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wrap.setOnApplyWindowInsetsListener { v, insets ->
                val nav = insets.getInsets(WindowInsets.Type.navigationBars())
                v.setPadding(nav.left, 0, nav.right, nav.bottom)
                WindowInsets.CONSUMED
            }
        }

        imeView = view
        container = wrap
        return wrap
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val view = imeView ?: return
        val inputType = info?.inputType ?: 0
        val variation = inputType and EditorInfo.TYPE_MASK_VARIATION
        val isPassword = variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
        val noPersonalized = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0

        val prefs = ScarletPrefs(this)
        soundEngine?.setPreset(prefs.kbSound)
        view.hapticsEnabled = prefs.hapticsEnabled
        view.popupEnabled = prefs.kbPopup

        val lockInput = isPassword || noPersonalized
        view.isSystemPasswordMode = lockInput
        view.mode = if (lockInput) ScarletImeView.Mode.LOCK else manualMode

        val imeOpts = info?.imeOptions ?: 0
        val noEnterAction = (imeOpts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val actionId = imeOpts and EditorInfo.IME_MASK_ACTION
        view.enterLabelOverride = if (noEnterAction) null else when (actionId) {
            EditorInfo.IME_ACTION_GO -> "GO"
            EditorInfo.IME_ACTION_SEARCH -> "SRCH"
            EditorInfo.IME_ACTION_SEND -> "SEND"
            EditorInfo.IME_ACTION_DONE -> "DONE"
            EditorInfo.IME_ACTION_NEXT -> "NEXT"
            else -> null
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        imeView?.resetTransientModifiers()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        imeView?.dismissPopupImmediate()
        soundEngine?.release()
        soundEngine = null
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false
}
