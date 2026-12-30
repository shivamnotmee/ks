package com.shivamnotmee.ks.keyboard

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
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
        val cls = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        val initialLayer = if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) {
            KeyboardLayer.NUMBERS
        } else {
            KeyboardLayer.ALPHA
        }
        val initialShift = initialLayer == KeyboardLayer.ALPHA && shouldAutoCapitalize(info)
        keyboardView?.resetForNewInput(initialLayer, initialShift)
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
        keyboardView?.resetForNewInput(KeyboardLayer.ALPHA, false)
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (newSelStart != newSelEnd || (oldSelStart >= 0 && newSelStart != oldSelStart + 1)) {
            lastSpaceTapElapsedMs = 0L
        }
        if (newSelStart != oldSelStart || newSelEnd != oldSelEnd) {
            syncAutoShiftFromEditor()
        }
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
                val doubleSpaceReady = prefs.doubleSpacePeriodEnabled &&
                    isDoubleSpaceAllowed(currentInputEditorInfo) &&
                    now - lastSpaceTapElapsedMs <= DOUBLE_SPACE_WINDOW_MS &&
                    ic.getSelectedText(0).isNullOrEmpty()
                if (doubleSpaceReady) {
                    val before = ic.getTextBeforeCursor(2, 0)
                    if (before != null && before.length == 2 && before[1] == ' ' && isWordCharForPeriod(before[0])) {
                        ic.beginBatchEdit()
                        val deleted = ic.deleteSurroundingText(1, 0)
                        if (deleted) {
                            ic.commitText(". ", 1)
                        } else {
                            ic.commitText(spec.code, 1)
                        }
                        ic.endBatchEdit()
                        lastSpaceTapElapsedMs = 0L
                        if (deleted && shouldAutoCapitalizeAfterSentence(currentInputEditorInfo)) {
                            keyboardView?.enableAutoShiftAfterSentence()
                        }
                        return
                    }
                }
                lastSpaceTapElapsedMs = now
                ic.commitText(spec.code, 1)
                syncAutoShiftFromEditor()
            }
            KeyAction.CHAR -> {
                lastSpaceTapElapsedMs = 0L
                ic.commitText(spec.code, 1)
                val inputType = currentInputEditorInfo?.inputType ?: 0
                if ((inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) {
                    syncAutoShiftFromEditor()
                }
            }
            KeyAction.BACKSPACE -> {
                lastSpaceTapElapsedMs = 0L
                val selected = ic.getSelectedText(0)
                if (selected.isNullOrEmpty()) {
                    ic.deleteSurroundingText(1, 0)
                } else {
                    ic.commitText("", 1)
                }
                syncAutoShiftFromEditor()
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
                    if (shouldAutoCapitalizeAfterSentence(currentInputEditorInfo)) {
                        keyboardView?.enableAutoShiftAfterSentence()
                    }
                }
            }
            KeyAction.SWITCH_IME -> {
                lastSpaceTapElapsedMs = 0L
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
            else -> {
                lastSpaceTapElapsedMs = 0L
            }
        }
    }

    private fun isTextCapEligible(info: EditorInfo?): Boolean {
        val editor = info ?: return false
        val inputType = editor.inputType
        if (inputType == InputType.TYPE_NULL) return false
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun shouldAutoCapitalizeAfterSentence(info: EditorInfo?): Boolean {
        if (!isTextCapEligible(info)) return false
        val inputType = info?.inputType ?: 0
        return (inputType and (
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            )) != 0
    }

    private fun shouldAutoCapitalize(info: EditorInfo?): Boolean {
        if (!isTextCapEligible(info)) return false
        val inputType = info?.inputType ?: return false
        val capsFlags = inputType and (
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            )
        if (capsFlags == 0) return false
        val ic = currentInputConnection ?: return (inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0
        if (ic.getCursorCapsMode(inputType) != 0) return true
        val before = ic.getTextBeforeCursor(2, 0)
        return (inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0 &&
            before != null && (before.isEmpty() || before.endsWith('\n'))
    }

    private fun syncAutoShiftFromEditor() {
        val info = currentInputEditorInfo ?: return
        if (!isTextCapEligible(info)) return
        val capsFlags = info.inputType and (
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            )
        if (capsFlags == 0) return
        keyboardView?.setShiftEnabled(shouldAutoCapitalize(info))
    }

    private fun isDoubleSpaceAllowed(info: EditorInfo?): Boolean {
        val editor = info ?: return true
        val inputType = editor.inputType
        if (inputType == InputType.TYPE_NULL) return true
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun isWordCharForPeriod(ch: Char): Boolean {
        return ch.isLetterOrDigit() || ch == ')' || ch == ']'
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
