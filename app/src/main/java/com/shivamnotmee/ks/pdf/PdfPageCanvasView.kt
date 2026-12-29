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
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive PDF Page Viewer & Editor Canvas.
 * Supports pinch-to-zoom/pan in VIEW mode, and normalized Ink/Highlighter/Text annotations in EDIT modes.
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
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activeStroke: InkStroke? = null

    private val density = resources.displayMetrics.density
    private val pagePadPx = 16f * density
    private val pageRect = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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
            zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1f, 4f)
            if (zoomScale <= 1.01f) {
                zoomScale = 1f
                panX = 0f
                panY = 0f
            }
            invalidate()
            return true
        }
    })

    fun bindPage(bitmap: Bitmap?, state: PageEditState) {
        pageBitmap = bitmap
        editState = state
        activeStroke = null
        zoomScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    private fun updateFilterPaint() {
        bitmapPaint.colorFilter = when (readFilter) {
            PdfReadFilter.ORIGINAL -> null
            PdfReadFilter.NIGHT_INVERT -> nightFilter
            PdfReadFilter.SEPIA -> sepiaFilter
        }
    }

    private fun computePageRect() {
        val bmp = pageBitmap ?: return
        if (bmp.isRecycled) return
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
        drawAnnotations(canvas, pageRect, editState, uiScratch)
    }

    fun drawAnnotations(
        canvas: Canvas,
        rect: RectF,
        state: PageEditState,
        scratch: AnnotationScratch = uiScratch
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

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = pageBitmap ?: return false
        if (bmp.isRecycled) return false
        scaleDetector.onTouchEvent(event)

        if (toolMode == PdfToolMode.VIEW) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!scaleDetector.isInProgress && zoomScale > 1.02f) {
                        panX += event.x - lastTouchX
                        panY += event.y - lastTouchY
                        lastTouchX = event.x
                        lastTouchY = event.y
                        invalidate()
                    }
                    return true
                }
            }
            return true
        }

        computePageRect()
        val w = pageRect.width().coerceAtLeast(1f)
        val h = pageRect.height().coerceAtLeast(1f)
        val nx = ((event.x - pageRect.left) / w).coerceIn(0f, 1f)
        val ny = ((event.y - pageRect.top) / h).coerceIn(0f, 1f)

        when (toolMode) {
            PdfToolMode.PEN, PdfToolMode.HIGHLIGHTER -> {
                val isHl = toolMode == PdfToolMode.HIGHLIGHTER
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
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
                        activeStroke?.points?.add(NormalizedPoint(nx, ny))
                        invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        activeStroke = null
                        invalidate()
                    }
                }
                return true
            }
            PdfToolMode.TEXT -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                    onPlaceTextRequested?.invoke(nx, ny)
                }
                return true
            }
            else -> return false
        }
    }

    companion object {
        fun rotateBitmapIfNeeded(src: Bitmap, degrees: Int): Bitmap {
            val norm = ((degrees % 360) + 360) % 360
            if (norm == 0) return src
            val m = Matrix().apply { postRotate(norm.toFloat()) }
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (rotated !== src) src.recycle()
            return rotated
        }
    }
}
