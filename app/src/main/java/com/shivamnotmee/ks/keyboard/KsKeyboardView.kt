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

    private val repeatHandler = Handler(Looper.getMainLooper())
    private val backspaceRepeater = object : Runnable {
        override fun run() {
            val k = activeKey
            if (k != null && k.spec.action == KeyAction.BACKSPACE) {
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
        rebuildLayout()
    }

    fun setLayer(next: KeyboardLayer) {
        layer = next
        rebuildLayout()
        invalidate()
    }

    private fun rebuildLayout() {
        if (width <= 0 || height <= 0) return
        val d = resources.displayMetrics.density
        keyRects = KeyboardLayoutEngine.layoutKeys(
            layer = layer,
            uppercase = shiftOn || capsLock,
            widthPx = width.toFloat(),
            heightPx = height.toFloat(),
            gapPx = 6f * d,
            sidePadPx = 5f * d
        )
    }

    override fun onDraw(canvas: Canvas) {
        val dark = darkModeEnabled()
        val d = resources.displayMetrics.density
        val radius = 7f * d

        bgPaint.color = if (dark) 0xFF151518.toInt() else 0xFFD1D3D9.toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        for (k in keyRects) {
            val isPressed = activeKey == k
            rectTmp.set(k.left, k.top + 1.5f * d, k.right, k.bottom + 1.5f * d)
            shadowPaint.color = if (dark) 0xFF09090B.toInt() else 0xFF8E9099.toInt()
            canvas.drawRoundRect(rectTmp, radius, radius, shadowPaint)

            rectTmp.set(k.left, k.top, k.right, k.bottom)
            keyPaint.color = when {
                k.spec.action == KeyAction.ENTER -> 0xFF0A84FF.toInt()
                isPressed -> if (dark) 0xFF5A5A60.toInt() else 0xFFB8BCC6.toInt()
                k.spec.isSpecial -> if (dark) 0xFF2B2B30.toInt() else 0xFFADB1BC.toInt()
                else -> if (dark) 0xFF3E3E44.toInt() else 0xFFFFFFFF.toInt()
            }
            canvas.drawRoundRect(rectTmp, radius, radius, keyPaint)

            textPaint.color = when {
                k.spec.action == KeyAction.ENTER -> 0xFFFFFFFF.toInt()
                dark -> 0xFFFFFFFF.toInt()
                else -> 0xFF111114.toInt()
            }
            textPaint.textSize = when {
                k.spec.label.length > 2 -> 13.5f * d
                layer == KeyboardLayer.EMOJI -> 20f * d
                else -> 18.5f * d
            }
            val cy = (k.top + k.bottom) / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(k.spec.label, (k.left + k.right) / 2f, cy, textPaint)
        }

        // iOS-style floating key preview bubble
        val ak = activeKey
        if (ak != null && ak.spec.action == KeyAction.CHAR && !slidingSpace) {
            val pad = 4f * d
            rectTmp.set(
                (ak.left - pad).coerceAtLeast(4f),
                (ak.top - 46f * d).coerceAtLeast(4f),
                (ak.right + pad).coerceAtMost(width - 4f),
                ak.top - 4f * d
            )
            popupPaint.color = if (dark) 0xFF52525A.toInt() else 0xFFFFFFFF.toInt()
            canvas.drawRoundRect(rectTmp, 10f * d, 10f * d, popupPaint)
            textPaint.color = if (dark) 0xFFFFFFFF.toInt() else 0xFF111114.toInt()
            textPaint.textSize = 24f * d
            val py = (rectTmp.top + rectTmp.bottom) / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(ak.spec.label, (rectTmp.left + rectTmp.right) / 2f, py, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val d = resources.displayMetrics.density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                spaceSlideAccum = 0f
                slidingSpace = false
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
                    if (abs(dx) > 10f * d) slidingSpace = true
                    if (slidingSpace) {
                        spaceSlideAccum += dx
                        downX = event.x
                        val stepPx = 14f * d
                        val steps = (spaceSlideAccum / stepPx).toInt()
                        if (steps != 0) {
                            spaceSlideAccum -= steps * stepPx
                            onCursorMove(steps)
                        }
                    }
                } else {
                    val hovered = KeyboardLayoutEngine.hitTest(keyRects, event.x, event.y)
                    if (hovered != activeKey) {
                        repeatHandler.removeCallbacks(backspaceRepeater)
                        activeKey = hovered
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
