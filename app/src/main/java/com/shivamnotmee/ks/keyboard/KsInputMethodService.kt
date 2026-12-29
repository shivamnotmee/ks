package com.shivamnotmee.ks.keyboard

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.shivamnotmee.ks.core.KsPrefs
import kotlin.math.abs

/**
 * Built-in KS iOS-style InputMethodService compiled inside the same APK.
 * Zero internet permission, zero disk cache, ~3 MB RAM active footprint.
 */
class KsInputMethodService : InputMethodService() {

    companion object {
        private const val DOUBLE_SPACE_WINDOW_MS = 380L

        @Volatile
        var isKeyboardVisible: Boolean = false
            private set
    }

    private lateinit var prefs: KsPrefs
    private var keyboardView: KsKeyboardView? = null
    private var lastSpaceTapElapsedMs: Long = 0L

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
        isKeyboardVisible = true
        lastSpaceTapElapsedMs = 0L
        keyboardView?.cancelPendingInteractions()
        keyboardView?.setLayer(KeyboardLayer.ALPHA)
    }

    override fun onWindowShown() {
        super.onWindowShown()
        isKeyboardVisible = true
    }

    override fun onWindowHidden() {
        isKeyboardVisible = false
        lastSpaceTapElapsedMs = 0L
        keyboardView?.cancelPendingInteractions()
        super.onWindowHidden()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        isKeyboardVisible = false
        lastSpaceTapElapsedMs = 0L
        keyboardView?.cancelPendingInteractions()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        isKeyboardVisible = false
        keyboardView?.cancelPendingInteractions()
        keyboardView = null
        super.onDestroy()
    }

    private fun handleKey(spec: KeySpec) {
        val ic = currentInputConnection ?: return
        when (spec.action) {
            KeyAction.SPACE -> {
                val now = SystemClock.elapsedRealtime()
                if (prefs.doubleSpacePeriodEnabled && now - lastSpaceTapElapsedMs <= DOUBLE_SPACE_WINDOW_MS) {
                    val before = ic.getTextBeforeCursor(2, 0)
                    if (before != null && before.length == 2 && before[1] == ' ' && isWordCharForPeriod(before[0])) {
                        ic.beginBatchEdit()
                        ic.deleteSurroundingText(1, 0)
                        ic.commitText(". ", 1)
                        ic.endBatchEdit()
                        lastSpaceTapElapsedMs = 0L
                        keyboardView?.enableAutoShiftAfterSentence()
                        return
                    }
                }
                lastSpaceTapElapsedMs = now
                ic.commitText(spec.code, 1)
            }
            KeyAction.CHAR -> {
                lastSpaceTapElapsedMs = 0L
                ic.commitText(spec.code, 1)
            }
            KeyAction.BACKSPACE -> {
                lastSpaceTapElapsedMs = 0L
                val selected = ic.getSelectedText(0)
                if (selected.isNullOrEmpty()) {
                    ic.deleteSurroundingText(1, 0)
                } else {
                    ic.commitText("", 1)
                }
            }
            KeyAction.ENTER -> {
                lastSpaceTapElapsedMs = 0L
                val imeOpts = currentInputEditorInfo?.imeOptions ?: 0
                val action = imeOpts and EditorInfo.IME_MASK_ACTION
                val noEnterAction = (imeOpts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
                if (!noEnterAction && (
                        action == EditorInfo.IME_ACTION_SEARCH ||
                            action == EditorInfo.IME_ACTION_GO ||
                            action == EditorInfo.IME_ACTION_SEND ||
                            action == EditorInfo.IME_ACTION_DONE ||
                            action == EditorInfo.IME_ACTION_NEXT
                        )
                ) {
                    ic.performEditorAction(action)
                } else {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
            KeyAction.SWITCH_IME -> {
                lastSpaceTapElapsedMs = 0L
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
            else -> {
                lastSpaceTapElapsedMs = 0L
            }
        }
    }

    private fun isWordCharForPeriod(ch: Char): Boolean {
        return ch.isLetterOrDigit() || ch == ')' || ch == ']' || ch == '"' || ch == '\''
    }

    private fun moveCursor(steps: Int) {
        lastSpaceTapElapsedMs = 0L
        val ic = currentInputConnection ?: return
        val keyCode = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val count = abs(steps).coerceAtMost(8)
        repeat(count) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
