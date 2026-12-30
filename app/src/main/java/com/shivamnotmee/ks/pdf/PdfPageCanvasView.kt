package com.shivamnotmee.ks.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive PDF Page Viewer & Editor Canvas.
 * Supports double-tap & pinch-to-zoom/pan in VIEW mode, and normalized Ink/Highlighter/Text annotations in EDIT modes.
 */
class PdfPageCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    class AnnotationScratch {
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFakeBoldText = true
        }
        val path = Path()
    }

    var toolMode: PdfToolMode = PdfToolMode.VIEW
    var activeColor: Int = 0xFF0A84FF.toInt()
    var readFilter: PdfReadFilter = PdfReadFilter.ORIGINAL
        set(value) {
            field = value
            updateFilterPaint()
            invalidate()
        }

    var onPlaceTextRequested: ((xRatio: Float, yRatio: Float) -> Unit)? = null

    private var pageBitmap: Bitmap? = null
    private var editState: PageEditState = PageEditState()

    private var zoomScale = 1f
    private var panX = 0f
    private var panY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activeStroke: InkStroke? = null

    private val density = resources.displayMetrics.density
    private val pagePadPx = 16f * density
    private val pageRect = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, density)
        color = 0x33808088
    }
    private val uiScratch = AnnotationScratch()

    private val nightFilter by lazy(LazyThreadSafetyMode.NONE) {
        ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    private val sepiaFilter by lazy(LazyThreadSafetyMode.NONE) {
        ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    0.95f, 0f, 0f, 0f, 12f,
                    0f, 0.88f, 0f, 0f, 6f,
                    0f, 0f, 0.72f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (toolMode != PdfToolMode.VIEW) return false
            val oldScale = zoomScale
            val newScale = (oldScale * detector.scaleFactor).coerceIn(1f, 4f)
            if (newScale <= 1.01f) {
                zoomScale = 1f
                panX = 0f
                panY = 0f
            } else if (width > 0 && height > 0) {
                val ratio = newScale / oldScale
                val fx = detector.focusX - width * 0.5f
                val fy = detector.focusY - height * 0.5f
                zoomScale = newScale
                panX = (panX - fx) * ratio + fx
                panY = (panY - fy) * ratio + fy
                clampPan()
            } else {
                zoomScale = newScale
            }
            invalidate()
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (toolMode != PdfToolMode.VIEW) return false
            val bmp = pageBitmap ?: return false
            if (bmp.isRecycled || width <= 0 || height <= 0) return false
            val oldScale = zoomScale
            if (oldScale > 1.15f) {
                zoomScale = 1f
                panX = 0f
                panY = 0f
            } else {
                val targetScale = 2.25f
                val ratio = targetScale / oldScale
                val fx = e.x - width * 0.5f
                val fy = e.y - height * 0.5f
                zoomScale = targetScale
                panX = (panX - fx) * ratio + fx
                panY = (panY - fy) * ratio + fy
                clampPan()
            }
            invalidate()
            return true
        }
    })

    fun bindPage(bitmap: Bitmap?, state: PageEditState) {
        pageBitmap = bitmap
        editState = state
        activeStroke = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        zoomScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clampPan()
    }

    private fun updateFilterPaint() {
        bitmapPaint.colorFilter = when (readFilter) {
            PdfReadFilter.ORIGINAL -> null
            PdfReadFilter.NIGHT_INVERT -> nightFilter
            PdfReadFilter.SEPIA -> sepiaFilter
        }
    }

    private fun clampPan() {
        val bmp = pageBitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val availW = (vw - pagePadPx * 2f).coerceAtLeast(10f)
        val availH = (vh - pagePadPx * 2f).coerceAtLeast(10f)
        val baseScale = min(availW / bmp.width, availH / bmp.height)
        val rw = bmp.width * baseScale * zoomScale
        val rh = bmp.height * baseScale * zoomScale
        val maxPanX = max(0f, (rw - availW) * 0.5f)
        val maxPanY = max(0f, (rh - availH) * 0.5f)
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun computePageRect() {
        val bmp = pageBitmap ?: return
        if (bmp.isRecycled) return
        clampPan()
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val availW = (vw - pagePadPx * 2f).coerceAtLeast(10f)
        val availH = (vh - pagePadPx * 2f).coerceAtLeast(10f)

        val scale = min(availW / bmp.width, availH / bmp.height) * zoomScale
        val rw = bmp.width * scale
        val rh = bmp.height * scale
        val cx = vw * 0.5f + panX
        val cy = vh * 0.5f + panY
        pageRect.set(cx - rw * 0.5f, cy - rh * 0.5f, cx + rw * 0.5f, cy + rh * 0.5f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = pageBitmap ?: return
        if (bmp.isRecycled) return
        computePageRect()
        canvas.drawBitmap(bmp, null, pageRect, bitmapPaint)
        canvas.drawRect(pageRect, pageBorderPaint)
        drawAnnotations(canvas, pageRect, editState, uiScratch)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = pageBitmap ?: return false
        if (bmp.isRecycled) return false
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        if (toolMode == PdfToolMode.VIEW) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = event.getPointerId(0)
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val idx = event.actionIndex
                    activePointerId = event.getPointerId(idx)
                    lastTouchX = event.getX(idx)
                    lastTouchY = event.getY(idx)
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = event.getX(idx)
                        val y = event.getY(idx)
                        if (!scaleDetector.isInProgress && zoomScale > 1.02f) {
                            panX += x - lastTouchX
                            panY += y - lastTouchY
                            clampPan()
                            invalidate()
                        }
                        lastTouchX = x
                        lastTouchY = y
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val pointerIndex = event.actionIndex
                    val pointerId = event.getPointerId(pointerIndex)
                    if (pointerId == activePointerId) {
                        val newIndex = if (pointerIndex == 0) 1 else 0
                        if (newIndex < event.pointerCount) {
                            activePointerId = event.getPointerId(newIndex)
                            lastTouchX = event.getX(newIndex)
                            lastTouchY = event.getY(newIndex)
                        } else {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
            }
            return true
        }

        computePageRect()
        val w = pageRect.width().coerceAtLeast(1f)
        val h = pageRect.height().coerceAtLeast(1f)

        when (toolMode) {
            PdfToolMode.PEN, PdfToolMode.HIGHLIGHTER -> {
                val isHl = toolMode == PdfToolMode.HIGHLIGHTER
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        activePointerId = event.getPointerId(0)
                        val nx = ((event.x - pageRect.left) / w).coerceIn(0f, 1f)
                        val ny = ((event.y - pageRect.top) / h).coerceIn(0f, 1f)
                        val s = InkStroke(
                            points = mutableListOf(NormalizedPoint(nx, ny)),
                            color = if (isHl) 0xFFFFD60A.toInt() else activeColor,
                            strokeWidthRatio = if (isHl) 0.022f else 0.0055f,
                            isHighlighter = isHl
                        )
                        activeStroke = s
                        editState.strokes.add(s)
                        editState.undoOrder.add(true)
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val idx = event.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            val nx = ((event.getX(idx) - pageRect.left) / w).coerceIn(0f, 1f)
                            val ny = ((event.getY(idx) - pageRect.top) / h).coerceIn(0f, 1f)
                            val pts = activeStroke?.points
                            val lastPt = pts?.lastOrNull()
                            if (pts != null && (lastPt == null || abs(nx - lastPt.x) > 0.001f || abs(ny - lastPt.y) > 0.001f)) {
                                pts.add(NormalizedPoint(nx, ny))
                                invalidate()
                            }
                        }
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        if (event.getPointerId(event.actionIndex) == activePointerId) {
                            activeStroke = null
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        activeStroke = null
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        invalidate()
                        performClick()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        activeStroke = null
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        invalidate()
                    }
                }
                return true
            }
            PdfToolMode.TEXT -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        activePointerId = event.getPointerId(0)
                    }
                    MotionEvent.ACTION_UP -> {
                        val idx = event.findPointerIndex(activePointerId)
                        val px = if (idx >= 0) event.getX(idx) else event.x
                        val py = if (idx >= 0) event.getY(idx) else event.y
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        val nx = ((px - pageRect.left) / w).coerceIn(0f, 1f)
                        val ny = ((py - pageRect.top) / h).coerceIn(0f, 1f)
                        performClick()
                        onPlaceTextRequested?.invoke(nx, ny)
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                }
                return true
            }
            else -> return false
        }
    }

    companion object {
        fun drawAnnotations(
            canvas: Canvas,
            rect: RectF,
            state: PageEditState,
            scratch: AnnotationScratch
        ) {
            val rectW = rect.width()
            val rectH = rect.height()
            val baseDim = max(rectW, rectH)
            val strokePaint = scratch.strokePaint
            val textPaint = scratch.textPaint
            val path = scratch.path

            val strokeCount = state.strokes.size
            for (i in 0 until strokeCount) {
                val stroke = state.strokes[i]
                val pts = stroke.points
                if (pts.isEmpty()) continue
                strokePaint.color = stroke.color
                strokePaint.alpha = if (stroke.isHighlighter) 96 else 255
                strokePaint.strokeWidth = max(2f, baseDim * stroke.strokeWidthRatio)
                path.reset()
                val first = pts[0]
                path.moveTo(rect.left + first.x * rectW, rect.top + first.y * rectH)
                val ptCount = pts.size
                for (j in 1 until ptCount) {
                    val pt = pts[j]
                    path.lineTo(rect.left + pt.x * rectW, rect.top + pt.y * rectH)
                }
                if (ptCount == 1) {
                    path.lineTo(
                        rect.left + first.x * rectW + 0.5f,
                        rect.top + first.y * rectH + 0.5f
                    )
                }
                canvas.drawPath(path, strokePaint)
            }

            val noteCount = state.notes.size
            for (i in 0 until noteCount) {
                val note = state.notes[i]
                textPaint.color = note.color
                textPaint.textSize = max(14f, rectH * note.textSizeRatio)
                val tx = rect.left + note.xRatio * rectW
                val ty = rect.top + note.yRatio * rectH
                canvas.drawText(note.text, tx, ty, textPaint)
            }
        }

        fun rotateBitmapIfNeeded(src: Bitmap, degrees: Int): Bitmap {
            val norm = ((degrees % 360) + 360) % 360
            if (norm == 0) return src
            val m = Matrix().apply { postRotate(norm.toFloat()) }
            return try {
                val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
                if (rotated !== src && !src.isRecycled) src.recycle()
                rotated
            } catch (_: OutOfMemoryError) {
                src
            }
        }
    }
}
