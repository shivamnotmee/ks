package com.shivamnotmee.ks.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class KsKeyboardView(
    context: Context,
    private val hapticsEnabled: () -> Boolean,
    private val darkModeEnabled: () -> Boolean,
    private val onKeyTrigger: (KeySpec) -> Unit,
    private val onCursorMove: (deltaSteps: Int) -> Unit
) : View(context) {

    private var layer = KeyboardLayer.ALPHA
    private var shiftOn = false
    private var capsLock = false
    private var keyRects: List<KeyRect> = emptyList()
    private var activeKey: KeyRect? = null
    private var downX = 0f
    private var spaceSlideAccum = 0f
    private var slidingSpace = false

    private var density = resources.displayMetrics.density
    private var keyRadius = 7f * density
    private var shadowOffset = 1.5f * density
    private var popupPad = 4f * density
    private var popupTopOffset = 46f * density
    private var popupBottomOffset = 4f * density
    private var popupRadius = 10f * density
    private var textSizeLong = 13.5f * density
    private var textSizeEmoji = 20f * density
    private var textSizeNormal = 18.5f * density
    private var textSizePopup = 24f * density
    private var spaceSlideStepPx = 14f * density
    private var spaceSlideThresholdPx = 10f * density

    private val repeatHandler = Handler(Looper.getMainLooper())
    private val backspaceRepeater = object : Runnable {
        override fun run() {
            val k = activeKey
            if (isAttachedToWindow && visibility == VISIBLE && k != null && k.spec.action == KeyAction.BACKSPACE) {
                onKeyTrigger(k.spec)
                repeatHandler.postDelayed(this, 65L)
            }
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val popupPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectTmp = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (232 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        density = resources.displayMetrics.density
        keyRadius = 7f * density
        shadowOffset = 1.5f * density
        popupPad = 4f * density
        popupTopOffset = 46f * density
        popupBottomOffset = 4f * density
        popupRadius = 10f * density
        textSizeLong = 13.5f * density
        textSizeEmoji = 20f * density
        textSizeNormal = 18.5f * density
        textSizePopup = 24f * density
        spaceSlideStepPx = 14f * density
        spaceSlideThresholdPx = 10f * density
        rebuildLayout()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            cancelPendingInteractions()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) {
            cancelPendingInteractions()
        }
    }

    override fun onDetachedFromWindow() {
        cancelPendingInteractions()
        super.onDetachedFromWindow()
    }

    fun cancelPendingInteractions() {
        repeatHandler.removeCallbacksAndMessages(null)
        val hadActive = activeKey != null || slidingSpace
        activeKey = null
        slidingSpace = false
        spaceSlideAccum = 0f
        if (hadActive) {
            invalidate()
        }
    }

    fun setLayer(next: KeyboardLayer) {
        layer = next
        rebuildLayout()
        invalidate()
    }

    fun enableAutoShiftAfterSentence() {
        if (layer == KeyboardLayer.ALPHA && !capsLock && !shiftOn) {
            shiftOn = true
            rebuildLayout()
            invalidate()
        }
    }

    private fun rebuildLayout() {
        if (width <= 0 || height <= 0) return
        keyRects = KeyboardLayoutEngine.layoutKeys(
            layer = layer,
            uppercase = shiftOn || capsLock,
            widthPx = width.toFloat(),
            heightPx = height.toFloat(),
            gapPx = 6f * density,
            sidePadPx = 5f * density
        )
    }

    override fun onDraw(canvas: Canvas) {
        val themeMode = com.shivamnotmee.ks.core.KsTheme.getThemeMode(context)
        val wF = width.toFloat()
        val hF = height.toFloat()

        val bgColor: Int
        val shadowColor: Int
        val enterColor: Int
        val pressedColor: Int
        val specialColor: Int
        val normalColor: Int
        val defaultTextColor: Int
        val popupColor: Int

        when (themeMode) {
            com.shivamnotmee.ks.core.KsThemeMode.CREAMY -> {
                bgColor = 0xFFEFE6D5.toInt()
                shadowColor = 0xFFC8B8A2.toInt()
                enterColor = 0xFFC67D4B.toInt()
                pressedColor = 0xFFD9C9B2.toInt()
                specialColor = 0xFFE3D6C1.toInt()
                normalColor = 0xFFFFFDF8.toInt()
                defaultTextColor = 0xFF2B2118.toInt()
                popupColor = 0xFFFFFDF8.toInt()
            }
            com.shivamnotmee.ks.core.KsThemeMode.WHITE -> {
                bgColor = 0xFFD1D3D9.toInt()
                shadowColor = 0xFF8E9099.toInt()
                enterColor = 0xFF007AFF.toInt()
                pressedColor = 0xFFB8BCC6.toInt()
                specialColor = 0xFFADB1BC.toInt()
                normalColor = 0xFFFFFFFF.toInt()
                defaultTextColor = 0xFF111114.toInt()
                popupColor = 0xFFFFFFFF.toInt()
            }
            com.shivamnotmee.ks.core.KsThemeMode.BLACK -> {
                if (darkModeEnabled()) {
                    bgColor = 0xFF151518.toInt()
                    shadowColor = 0xFF09090B.toInt()
                    enterColor = 0xFF0A84FF.toInt()
                    pressedColor = 0xFF5A5A60.toInt()
                    specialColor = 0xFF2B2B30.toInt()
                    normalColor = 0xFF3E3E44.toInt()
                    defaultTextColor = 0xFFFFFFFF.toInt()
                    popupColor = 0xFF52525A.toInt()
                } else {
                    bgColor = 0xFFD1D3D9.toInt()
                    shadowColor = 0xFF8E9099.toInt()
                    enterColor = 0xFF007AFF.toInt()
                    pressedColor = 0xFFB8BCC6.toInt()
                    specialColor = 0xFFADB1BC.toInt()
                    normalColor = 0xFFFFFFFF.toInt()
                    defaultTextColor = 0xFF111114.toInt()
                    popupColor = 0xFFFFFFFF.toInt()
                }
            }
        }

        bgPaint.color = bgColor
        canvas.drawRect(0f, 0f, wF, hF, bgPaint)

        shadowPaint.color = shadowColor

        val count = keyRects.size
        for (i in 0 until count) {
            val k = keyRects[i]
            val isPressed = activeKey === k

            rectTmp.set(k.left, k.top + shadowOffset, k.right, k.bottom + shadowOffset)
            canvas.drawRoundRect(rectTmp, keyRadius, keyRadius, shadowPaint)

            rectTmp.set(k.left, k.top, k.right, k.bottom)
            keyPaint.color = when {
                k.spec.action == KeyAction.ENTER -> enterColor
                isPressed -> pressedColor
                k.spec.isSpecial -> specialColor
                else -> normalColor
            }
            canvas.drawRoundRect(rectTmp, keyRadius, keyRadius, keyPaint)

            textPaint.color = if (k.spec.action == KeyAction.ENTER) 0xFFFFFFFF.toInt() else defaultTextColor
            textPaint.textSize = when {
                k.spec.label.length > 2 -> textSizeLong
                layer == KeyboardLayer.EMOJI -> textSizeEmoji
                else -> textSizeNormal
            }
            val cy = (k.top + k.bottom) * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(k.spec.label, (k.left + k.right) * 0.5f, cy, textPaint)
        }

        // iOS-style floating key preview bubble
        val ak = activeKey
        if (ak != null && ak.spec.action == KeyAction.CHAR && !slidingSpace) {
            rectTmp.set(
                (ak.left - popupPad).coerceAtLeast(4f),
                (ak.top - popupTopOffset).coerceAtLeast(4f),
                (ak.right + popupPad).coerceAtMost(wF - 4f),
                ak.top - popupBottomOffset
            )
            popupPaint.color = popupColor
            canvas.drawRoundRect(rectTmp, popupRadius, popupRadius, popupPaint)
            textPaint.color = defaultTextColor
            textPaint.textSize = textSizePopup
            val py = (rectTmp.top + rectTmp.bottom) * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(ak.spec.label, (rectTmp.left + rectTmp.right) * 0.5f, py, textPaint)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                spaceSlideAccum = 0f
                slidingSpace = false
                repeatHandler.removeCallbacks(backspaceRepeater)
                activeKey = KeyboardLayoutEngine.hitTest(keyRects, event.x, event.y)
                if (activeKey != null && hapticsEnabled()) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                if (activeKey?.spec?.action == KeyAction.BACKSPACE) {
                    repeatHandler.postDelayed(backspaceRepeater, 340L)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val ak = activeKey
                if (ak != null && ak.spec.action == KeyAction.SPACE) {
                    val dx = event.x - downX
                    if (abs(dx) > spaceSlideThresholdPx) slidingSpace = true
                    if (slidingSpace) {
                        spaceSlideAccum += dx
                        downX = event.x
                        val steps = (spaceSlideAccum / spaceSlideStepPx).toInt()
                        if (steps != 0) {
                            spaceSlideAccum -= steps * spaceSlideStepPx
                            onCursorMove(steps)
                        }
                    }
                } else {
                    val hovered = KeyboardLayoutEngine.hitTest(keyRects, event.x, event.y)
                    if (hovered !== activeKey) {
                        repeatHandler.removeCallbacks(backspaceRepeater)
                        activeKey = hovered
                        if (hovered?.spec?.action == KeyAction.BACKSPACE) {
                            repeatHandler.postDelayed(backspaceRepeater, 340L)
                        }
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                repeatHandler.removeCallbacks(backspaceRepeater)
                val ak = activeKey
                activeKey = null
                if (event.actionMasked == MotionEvent.ACTION_UP && ak != null && !slidingSpace) {
                    performClick()
                    handleKeyAction(ak.spec)
                }
                slidingSpace = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleKeyAction(spec: KeySpec) {
        when (spec.action) {
            KeyAction.SHIFT -> {
                if (shiftOn) {
                    capsLock = !capsLock
                    shiftOn = capsLock
                } else {
                    shiftOn = true
                }
                rebuildLayout()
            }
            KeyAction.LAYER_NUMBERS -> setLayer(KeyboardLayer.NUMBERS)
            KeyAction.LAYER_SYMBOLS -> setLayer(KeyboardLayer.SYMBOLS)
            KeyAction.LAYER_ALPHA -> setLayer(KeyboardLayer.ALPHA)
            KeyAction.LAYER_EMOJI -> setLayer(if (layer == KeyboardLayer.EMOJI) KeyboardLayer.ALPHA else KeyboardLayer.EMOJI)
            else -> {
                onKeyTrigger(spec)
                if (spec.action == KeyAction.CHAR && shiftOn && !capsLock && layer == KeyboardLayer.ALPHA) {
                    shiftOn = false
                    rebuildLayout()
                }
            }
        }
    }
}
