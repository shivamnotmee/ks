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
    fun undoLast(): Boolean {
        val last = undoOrder.removeLastOrNull() ?: return false
        if (last) {
            strokes.removeLastOrNull()
        } else {
            notes.removeLastOrNull()
        }
        return true
    }
}
