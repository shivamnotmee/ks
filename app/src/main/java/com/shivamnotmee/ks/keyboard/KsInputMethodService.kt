package com.shivamnotmee.ks.keyboard

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.shivamnotmee.ks.core.KsPrefs

/**
 * Built-in KS iOS-style InputMethodService compiled inside the same APK.
 * Zero internet permission, zero disk cache, ~3 MB RAM active footprint.
 */
class KsInputMethodService : InputMethodService() {

    private lateinit var prefs: KsPrefs
    private var keyboardView: KsKeyboardView? = null

    override fun onCreate() {
        super.onCreate()
        prefs = KsPrefs(this)
    }

    override fun onCreateInputView(): View {
        val view = KsKeyboardView(
            context = this,
            hapticsEnabled = { prefs.keyboardHaptics },
            darkModeEnabled = { prefs.keyboardDarkMode },
            onKeyTrigger = { spec -> handleKey(spec) },
            onCursorMove = { steps -> moveCursor(steps) }
        )
        keyboardView = view
        return view
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        keyboardView?.setLayer(KeyboardLayer.ALPHA)
    }

    private fun handleKey(spec: KeySpec) {
        val ic = currentInputConnection ?: return
        when (spec.action) {
            KeyAction.CHAR, KeyAction.SPACE -> ic.commitText(spec.code, 1)
            KeyAction.BACKSPACE -> {
                val selected = ic.getSelectedText(0)
                if (selected.isNullOrEmpty()) {
                    ic.deleteSurroundingText(1, 0)
                } else {
                    ic.commitText("", 1)
                }
            }
            KeyAction.ENTER -> {
                val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
                    ?: EditorInfo.IME_ACTION_UNSPECIFIED
                if (action == EditorInfo.IME_ACTION_SEARCH ||
                    action == EditorInfo.IME_ACTION_GO ||
                    action == EditorInfo.IME_ACTION_SEND ||
                    action == EditorInfo.IME_ACTION_DONE
                ) {
                    ic.performEditorAction(action)
                } else {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
            KeyAction.SWITCH_IME -> {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
            else -> {}
        }
    }

    private fun moveCursor(steps: Int) {
        val ic = currentInputConnection ?: return
        val keyCode = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val count = kotlin.math.abs(steps).coerceAtMost(8)
        repeat(count) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
