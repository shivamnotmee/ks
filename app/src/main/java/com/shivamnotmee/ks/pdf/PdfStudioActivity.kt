package com.shivamnotmee.ks.pdf

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.databinding.ActivityPdfStudioBinding
import kotlin.concurrent.thread

/**
 * Inbuilt cache-free PDF Reader, Viewer & Editor using native Android PdfRenderer + PdfDocument.
 * Zero 3rd-party native library bloat; renders 1 page at a time so 2 GB RAM devices stay smooth.
 */
class PdfStudioActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPdfStudioBinding

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var blankPageCount: Int = 0
    private var isBlankDoc: Boolean = false

    private val activePageOrder = mutableListOf<Int>() // maps logical index -> source page index (or -1 for blank)
    private val editStates = mutableMapOf<Int, PageEditState>()
    private var currentLogicalIndex = 0
    private var currentBitmap: Bitmap? = null

    private val openPdfLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openPdfUri(uri)
        }

    private val savePdfLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            if (uri != null) exportEditedPdf(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfStudioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPdfBack.setOnClickListener { finish() }
        binding.btnPdfOpen.setOnClickListener { openPdfLauncher.launch(arrayOf("application/pdf")) }
        binding.btnPickPdfBig.setOnClickListener { openPdfLauncher.launch(arrayOf("application/pdf")) }
        binding.btnPdfNew.setOnClickListener { createBlankDocument() }
        binding.btnPdfSave.setOnClickListener {
            if (activePageOrder.isEmpty()) {
                Toast.makeText(this, "Open or create a PDF first.", Toast.LENGTH_SHORT).show()
            } else {
                savePdfLauncher.launch("KS_Edited_${System.currentTimeMillis() / 1000}.pdf")
            }
        }

        binding.btnPrevPage.setOnClickListener { showPage(currentLogicalIndex - 1) }
        binding.btnNextPage.setOnClickListener { showPage(currentLogicalIndex + 1) }

        binding.toolView.setOnClickListener { selectTool(PdfToolMode.VIEW) }
        binding.toolPen.setOnClickListener { selectTool(PdfToolMode.PEN) }
        binding.toolHighlight.setOnClickListener { selectTool(PdfToolMode.HIGHLIGHTER) }
        binding.toolText.setOnClickListener { selectTool(PdfToolMode.TEXT) }

        binding.toolRotate.setOnClickListener {
            if (activePageOrder.isEmpty()) return@setOnClickListener
            val state = editStates.getOrPut(currentLogicalIndex) { PageEditState() }
            state.rotationDegrees = (state.rotationDegrees + 90) % 360
            showPage(currentLogicalIndex)
        }

        binding.toolFilter.setOnClickListener {
            val next = when (binding.pdfCanvas.readFilter) {
                PdfReadFilter.ORIGINAL -> PdfReadFilter.SEPIA
                PdfReadFilter.SEPIA -> PdfReadFilter.NIGHT_INVERT
                PdfReadFilter.NIGHT_INVERT -> PdfReadFilter.ORIGINAL
            }
            binding.pdfCanvas.readFilter = next
            binding.toolFilter.text = when (next) {
                PdfReadFilter.ORIGINAL -> "Mode"
                PdfReadFilter.SEPIA -> "Sepia"
                PdfReadFilter.NIGHT_INVERT -> "Night"
            }
        }

        binding.toolUndo.setOnClickListener {
            val state = editStates[currentLogicalIndex] ?: return@setOnClickListener
            if (state.undoLast()) {
                binding.pdfCanvas.invalidate()
            }
        }

        binding.toolDeletePage.setOnClickListener {
            if (activePageOrder.size <= 1) {
                Toast.makeText(this, "Cannot delete the only remaining page.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            activePageOrder.removeAt(currentLogicalIndex)
            val shifted = mutableMapOf<Int, PageEditState>()
            for ((idx, st) in editStates) {
                when {
                    idx < currentLogicalIndex -> shifted[idx] = st
                    idx > currentLogicalIndex -> shifted[idx - 1] = st
                }
            }
            editStates.clear()
            editStates.putAll(shifted)
            showPage(currentLogicalIndex.coerceAtMost(activePageOrder.lastIndex))
        }

        binding.pdfCanvas.onPlaceTextRequested = { rx, ry ->
            promptForTextNote(rx, ry)
        }

        val incoming = intent?.data
        if (incoming != null && intent?.action == Intent.ACTION_VIEW) {
            openPdfUri(incoming)
        }
    }

    override fun onDestroy() {
        closeCurrentDocument()
        (application as KsApplication).purgeOwnDiskCache()
        super.onDestroy()
    }

    private fun selectTool(mode: PdfToolMode) {
        binding.pdfCanvas.toolMode = mode
        val activeColor = 0xFF0A84FF.toInt()
        val normalColor = 0xFFFFFFFF.toInt()
        binding.toolView.setTextColor(if (mode == PdfToolMode.VIEW) activeColor else normalColor)
        binding.toolPen.setTextColor(if (mode == PdfToolMode.PEN) activeColor else normalColor)
        binding.toolHighlight.setTextColor(if (mode == PdfToolMode.HIGHLIGHTER) activeColor else normalColor)
        binding.toolText.setTextColor(if (mode == PdfToolMode.TEXT) activeColor else normalColor)
    }

    private fun createBlankDocument() {
        closeCurrentDocument()
        isBlankDoc = true
        blankPageCount = 1
        activePageOrder.clear()
        activePageOrder.add(-1)
        editStates.clear()
        binding.tvPdfTitle.text = "New KS Note.pdf"
        binding.pdfEmptyState.visibility = View.GONE
        showPage(0)
    }

    private fun openPdfUri(uri: Uri) {
        closeCurrentDocument()
        try {
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return
            val r = PdfRenderer(pfd)
            fileDescriptor = pfd
            renderer = r
            isBlankDoc = false
            activePageOrder.clear()
            for (i in 0 until r.pageCount) activePageOrder.add(i)
            editStates.clear()
            binding.tvPdfTitle.text = uri.lastPathSegment ?: "Document.pdf"
            binding.pdfEmptyState.visibility = View.GONE
            showPage(0)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open PDF: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showPage(logicalIdx: Int) {
        if (activePageOrder.isEmpty()) return
        val clamped = logicalIdx.coerceIn(0, activePageOrder.lastIndex)
        currentLogicalIndex = clamped
        binding.tvPageCounter.text = "${clamped + 1} / ${activePageOrder.size}"

        val state = editStates.getOrPut(clamped) { PageEditState() }
        val sourceIdx = activePageOrder[clamped]

        val rawBmp = if (sourceIdx < 0 || renderer == null) {
            // Clean white A4-proportion blank sheet
            Bitmap.createBitmap(840, 1188, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }
        } else {
            renderPdfPage(renderer!!, sourceIdx, maxWidth = 1080)
        }

        val rotated = PdfPageCanvasView.rotateBitmapIfNeeded(rawBmp, state.rotationDegrees)
        currentBitmap?.let { if (!it.isRecycled && it !== rotated) it.recycle() }
        currentBitmap = rotated
        binding.pdfCanvas.bindPage(rotated, state)
    }

    private fun renderPdfPage(r: PdfRenderer, pageIndex: Int, maxWidth: Int): Bitmap {
        r.openPage(pageIndex).use { page ->
            val scale = maxWidth.toFloat() / page.width.coerceAtLeast(1)
            val w = (page.width * scale).toInt().coerceIn(200, 1600)
            val h = (page.height * scale).toInt().coerceIn(200, 2200)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        }
    }

    private fun promptForTextNote(xRatio: Float, yRatio: Float) {
        val input = EditText(this).apply {
            hint = "Enter text note or signature…"
        }
        AlertDialog.Builder(this)
            .setTitle("Add Text to PDF")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val state = editStates.getOrPut(currentLogicalIndex) { PageEditState() }
                    state.notes.add(PdfTextNote(xRatio, yRatio, txt, 0xFF0A84FF.toInt()))
                    state.undoOrder.add(false)
                    binding.pdfCanvas.invalidate()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportEditedPdf(destUri: Uri) {
        Toast.makeText(this, "Exporting PDF…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val outDoc = PdfDocument()
                for (i in activePageOrder.indices) {
                    val srcIdx = activePageOrder[i]
                    val state = editStates[i] ?: PageEditState()
                    val base = if (srcIdx < 0 || renderer == null) {
                        Bitmap.createBitmap(1080, 1528, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                    } else {
                        renderPdfPage(renderer!!, srcIdx, maxWidth = 1240)
                    }
                    val rotated = PdfPageCanvasView.rotateBitmapIfNeeded(base, state.rotationDegrees)
                    val pageInfo = PdfDocument.PageInfo.Builder(rotated.width, rotated.height, i + 1).create()
                    val page = outDoc.startPage(pageInfo)
                    val c: Canvas = page.canvas
                    c.drawBitmap(rotated, 0f, 0f, null)
                    binding.pdfCanvas.drawAnnotations(
                        c,
                        RectF(0f, 0f, rotated.width.toFloat(), rotated.height.toFloat()),
                        state
                    )
                    outDoc.finishPage(page)
                    rotated.recycle()
                }
                contentResolver.openOutputStream(destUri)?.use { out ->
                    outDoc.writeTo(out)
                }
                outDoc.close()
                runOnUiThread {
                    Toast.makeText(this, "Saved edited PDF cleanly!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun closeCurrentDocument() {
        currentBitmap?.let { if (!it.isRecycled) it.recycle() }
        currentBitmap = null
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        renderer = null
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        fileDescriptor = null
    }
}
