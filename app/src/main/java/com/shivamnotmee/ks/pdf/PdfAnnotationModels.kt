package com.shivamnotmee.ks.pdf

enum class PdfToolMode {
    VIEW,
    PEN,
    HIGHLIGHTER,
    TEXT
}

enum class PdfReadFilter {
    ORIGINAL,
    SEPIA,
    NIGHT_INVERT
}

data class NormalizedPoint(val x: Float, val y: Float)

data class InkStroke(
    val points: MutableList<NormalizedPoint>,
    val color: Int,
    val strokeWidthRatio: Float,
    val isHighlighter: Boolean
)

data class PdfTextNote(
    val xRatio: Float,
    val yRatio: Float,
    val text: String,
    val color: Int,
    val textSizeRatio: Float = 0.028f
)

data class PageEditState(
    var rotationDegrees: Int = 0,
    val strokes: MutableList<InkStroke> = mutableListOf(),
    val notes: MutableList<PdfTextNote> = mutableListOf(),
    val undoOrder: MutableList<Boolean> = mutableListOf() // true=stroke, false=note
) {
    fun rotateClockwise90() {
        rotationDegrees = (rotationDegrees + 90) % 360
        for (i in strokes.indices) {
            val pts = strokes[i].points
            for (j in pts.indices) {
                val p = pts[j]
                pts[j] = NormalizedPoint(
                    x = (1f - p.y).coerceIn(0f, 1f),
                    y = p.x.coerceIn(0f, 1f)
                )
            }
        }
        for (i in notes.indices) {
            val n = notes[i]
            notes[i] = n.copy(
                xRatio = (1f - n.yRatio).coerceIn(0f, 1f),
                yRatio = n.xRatio.coerceIn(0f, 1f)
            )
        }
    }

    fun undoLast(): Boolean {
        val last = undoOrder.removeLastOrNull() ?: return false
        if (last) {
            strokes.removeLastOrNull()
        } else {
            notes.removeLastOrNull()
        }
        return true
    }

    fun deepCopy(): PageEditState {
        val copiedStrokes = MutableList(strokes.size) { idx ->
            val s = strokes[idx]
            InkStroke(
                points = s.points.toMutableList(),
                color = s.color,
                strokeWidthRatio = s.strokeWidthRatio,
                isHighlighter = s.isHighlighter
            )
        }
        return PageEditState(
            rotationDegrees = rotationDegrees,
            strokes = copiedStrokes,
            notes = notes.toMutableList(),
            undoOrder = undoOrder.toMutableList()
        )
    }
}
