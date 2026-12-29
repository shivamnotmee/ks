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

    private val pageRect = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFakeBoldText = true
    }
    private val tmpPath = Path()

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
        zoomScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    private fun updateFilterPaint() {
        bitmapPaint.colorFilter = when (readFilter) {
            PdfReadFilter.ORIGINAL -> null
            PdfReadFilter.NIGHT_INVERT -> ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
            PdfReadFilter.SEPIA -> ColorMatrixColorFilter(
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
    }

    private fun computePageRect() {
        val bmp = pageBitmap ?: return
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val pad = 16f * resources.displayMetrics.density
        val availW = (vw - pad * 2f).coerceAtLeast(10f)
        val availH = (vh - pad * 2f).coerceAtLeast(10f)

        val scale = min(availW / bmp.width, availH / bmp.height) * zoomScale
        val rw = bmp.width * scale
        val rh = bmp.height * scale
        val cx = vw / 2f + panX
        val cy = vh / 2f + panY
        pageRect.set(cx - rw / 2f, cy - rh / 2f, cx + rw / 2f, cy + rh / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = pageBitmap ?: return
        computePageRect()
        canvas.drawBitmap(bmp, null, pageRect, bitmapPaint)
        drawAnnotations(canvas, pageRect, editState)
    }

    fun drawAnnotations(canvas: Canvas, rect: RectF, state: PageEditState) {
        val baseDim = max(rect.width(), rect.height())
        for (stroke in state.strokes) {
            if (stroke.points.isEmpty()) continue
            strokePaint.color = stroke.color
            strokePaint.alpha = if (stroke.isHighlighter) 96 else 255
            strokePaint.strokeWidth = max(2f, baseDim * stroke.strokeWidthRatio)
            tmpPath.reset()
            val first = stroke.points.first()
            tmpPath.moveTo(rect.left + first.x * rect.width(), rect.top + first.y * rect.height())
            for (i in 1 until stroke.points.size) {
                val pt = stroke.points[i]
                tmpPath.lineTo(rect.left + pt.x * rect.width(), rect.top + pt.y * rect.height())
            }
            if (stroke.points.size == 1) {
                tmpPath.lineTo(
                    rect.left + first.x * rect.width() + 0.5f,
                    rect.top + first.y * rect.height() + 0.5f
                )
            }
            canvas.drawPath(tmpPath, strokePaint)
        }

        for (note in state.notes) {
            textPaint.color = note.color
            textPaint.textSize = max(14f, rect.height() * note.textSizeRatio)
            val tx = rect.left + note.xRatio * rect.width()
            val ty = rect.top + note.yRatio * rect.height()
            canvas.drawText(note.text, tx, ty, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pageBitmap == null) return false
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
        val nx = ((event.x - pageRect.left) / pageRect.width()).coerceIn(0f, 1f)
        val ny = ((event.y - pageRect.top) / pageRect.height()).coerceIn(0f, 1f)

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
