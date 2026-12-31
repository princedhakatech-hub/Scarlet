package dev.scarlet.shell

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo

/**
 * System-wide Android InputMethodService hosting the Scarlet Hacker Keyboard.
 * Can be enabled in Android Settings -> System -> Keyboard -> Scarlet Hacker Keyboard
 * for use inside Termux and other apps.
 */
class ScarletImeService : InputMethodService() {
    private var imeView: ScarletImeView? = null

    override fun onCreateInputView(): View {
        val view = ScarletImeView(this, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                currentInputConnection?.commitText(text, 1)
            }

            override fun onBackspace() {
                currentInputConnection?.deleteSurroundingText(1, 0)
            }

            override fun onEnter() {
                val ic = currentInputConnection ?: return
                val action = currentInputEditorInfo?.imeOptions ?: 0
                val actionId = action and EditorInfo.IME_MASK_ACTION
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEARCH ||
                    actionId == EditorInfo.IME_ACTION_SEND ||
                    actionId == EditorInfo.IME_ACTION_DONE
                ) {
                    ic.performEditorAction(actionId)
                } else {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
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
                    else -> if (code.startsWith("CTRL+") && code.length == 6) {
                        val key = KeyEvent.keyCodeFromString("KEYCODE_" + code[5].uppercaseChar())
                        if (key != KeyEvent.KEYCODE_UNKNOWN) {
                            ic.sendKeyEvent(
                                KeyEvent(0, 0, KeyEvent.ACTION_DOWN, key, 0, KeyEvent.META_CTRL_ON)
                            )
                            ic.sendKeyEvent(
                                KeyEvent(0, 0, KeyEvent.ACTION_UP, key, 0, KeyEvent.META_CTRL_ON)
                            )
                        }
                    }
                }
            }

            private fun sendKey(ic: android.view.inputmethod.InputConnection, keyCode: Int) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }
        })
        view.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ScarletPalette.dp(this, 270f)
        )
        view.mode = ScarletImeView.Mode.SHELL
        imeView = view
        return view
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val inputType = info?.inputType ?: 0
        val isPassword = (inputType and EditorInfo.TYPE_MASK_VARIATION) in setOf(
            EditorInfo.TYPE_TEXT_VARIATION_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )
        imeView?.mode = if (isPassword) ScarletImeView.Mode.LOCK else ScarletImeView.Mode.SHELL
    }
}
