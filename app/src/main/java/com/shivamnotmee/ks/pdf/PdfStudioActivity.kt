package com.shivamnotmee.ks.pdf

import android.app.ActivityManager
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
import android.provider.OpenableColumns
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.databinding.ActivityPdfStudioBinding
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Inbuilt cache-free PDF Reader, Viewer & Editor using native Android PdfRenderer + PdfDocument.
 * Zero 3rd-party native library bloat; renders 1 page at a time so 2 GB RAM devices stay smooth.
 */
class PdfStudioActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPdfStudioBinding

    private val rendererLock = Any()
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    private val activePageOrder = mutableListOf<Int>() // maps logical index -> source page index (or -1 for blank)
    private val editStates = mutableMapOf<Int, PageEditState>()
    private var currentLogicalIndex = 0
    private var currentBitmap: Bitmap? = null

    private val pdfExecutor = Executors.newSingleThreadExecutor()
    private val renderGeneration = AtomicInteger(0)
    private var isLowRamDevice = false

    private val openPdfLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                openPdfUri(uri)
            }
        }

    private val savePdfLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            if (uri != null) exportEditedPdf(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfStudioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        isLowRamDevice = (am?.isLowRamDevice == true) || (memInfo.totalMem in 1L..2_600_000_000L)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })

        binding.btnPdfBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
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

        binding.toolAddPage.setOnClickListener { insertBlankPage() }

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = intent.data
        if (incoming != null && intent.action == Intent.ACTION_VIEW) {
            openPdfUri(incoming)
        }
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
    }

    private fun applyTheme() {
        val palette = com.shivamnotmee.ks.core.KsTheme.getPalette(this)
        com.shivamnotmee.ks.core.KsTheme.applyWindowChrome(this, palette, solidBackground = true)
        binding.root.setBackgroundColor(palette.backgroundColor)
        com.shivamnotmee.ks.core.KsTheme.styleGlassCard(binding.pdfEmptyState, palette, 24f)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnPdfBack, palette)
        binding.btnPdfBack.setTextColor(palette.accentColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnPdfOpen, palette)
        binding.btnPdfOpen.setTextColor(palette.accentColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnPdfNew, palette)
        binding.btnPdfNew.setTextColor(palette.positiveColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnPdfSave, palette)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnPickPdfBig, palette)
        binding.btnPickPdfBig.setTextColor(palette.accentColor)
        binding.tvPdfTitle.setTextColor(palette.textPrimary)
        binding.tvPageCounter.setTextColor(palette.textPrimary)
        selectTool(binding.pdfCanvas.toolMode)
    }

    override fun onDestroy() {
        renderGeneration.incrementAndGet()
        binding.pdfCanvas.bindPage(null, PageEditState())
        pdfExecutor.shutdownNow()
        closeCurrentDocument()
        (application as KsApplication).purgeOwnDiskCacheAsync()
        super.onDestroy()
    }

    private fun selectTool(mode: PdfToolMode) {
        val palette = com.shivamnotmee.ks.core.KsTheme.getPalette(this)
        binding.pdfCanvas.toolMode = mode
        val activeColor = palette.accentColor
        val normalColor = palette.textPrimary
        binding.toolView.setTextColor(if (mode == PdfToolMode.VIEW) activeColor else normalColor)
        binding.toolPen.setTextColor(if (mode == PdfToolMode.PEN) activeColor else normalColor)
        binding.toolHighlight.setTextColor(if (mode == PdfToolMode.HIGHLIGHTER) activeColor else normalColor)
        binding.toolText.setTextColor(if (mode == PdfToolMode.TEXT) activeColor else normalColor)
    }

    private fun createBlankDocument() {
        closeCurrentDocument()
        activePageOrder.clear()
        activePageOrder.add(-1)
        editStates.clear()
        binding.tvPdfTitle.text = "New KS Note.pdf"
        binding.pdfEmptyState.visibility = View.GONE
        showPage(0)
    }

    private fun insertBlankPage() {
        if (activePageOrder.isEmpty()) {
            createBlankDocument()
            return
        }
        val insertIdx = (currentLogicalIndex + 1).coerceIn(0, activePageOrder.size)
        activePageOrder.add(insertIdx, -1)
        val shifted = mutableMapOf<Int, PageEditState>()
        for ((idx, st) in editStates) {
            if (idx >= insertIdx) {
                shifted[idx + 1] = st
            } else {
                shifted[idx] = st
            }
        }
        editStates.clear()
        editStates.putAll(shifted)
        showPage(insertIdx)
    }

    private fun resolveDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Document.pdf"
    }

    private fun openPdfUri(uri: Uri) {
        renderGeneration.incrementAndGet()
        closeCurrentDocument()
        binding.tvPdfTitle.text = "Opening…"
        pdfExecutor.execute {
            var pfd: ParcelFileDescriptor? = null
            var newRenderer: PdfRenderer? = null
            try {
                pfd = contentResolver.openFileDescriptor(uri, "r")
                if (pfd == null) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        Toast.makeText(this, "Could not open PDF file descriptor.", Toast.LENGTH_LONG).show()
                    }
                    return@execute
                }
                newRenderer = PdfRenderer(pfd)
                val pageCount = newRenderer.pageCount
                val title = resolveDisplayName(uri)
                synchronized(rendererLock) {
                    closeRendererLocked()
                    fileDescriptor = pfd
                    renderer = newRenderer
                }
                pfd = null
                newRenderer = null
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        closeCurrentDocument()
                        return@runOnUiThread
                    }
                    activePageOrder.clear()
                    for (i in 0 until pageCount) activePageOrder.add(i)
                    editStates.clear()
                    binding.tvPdfTitle.text = title
                    binding.pdfEmptyState.visibility = View.GONE
                    showPage(0)
                }
            } catch (e: Exception) {
                try {
                    newRenderer?.close()
                } catch (_: Exception) {
                }
                try {
                    pfd?.close()
                } catch (_: Exception) {
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.tvPdfTitle.text = "KS PDF Studio"
                    Toast.makeText(this, "Could not open PDF: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showPage(logicalIdx: Int) {
        if (activePageOrder.isEmpty()) return
        val clamped = logicalIdx.coerceIn(0, activePageOrder.lastIndex)
        currentLogicalIndex = clamped
        binding.tvPageCounter.text = "${clamped + 1} / ${activePageOrder.size}"

        val state = editStates.getOrPut(clamped) { PageEditState() }
        val sourceIdx = activePageOrder[clamped]
        val rotation = state.rotationDegrees
        val gen = renderGeneration.incrementAndGet()

        val previewMaxWidth = if (isLowRamDevice) 840 else 1080
        val previewMaxHeight = if (isLowRamDevice) 1400 else 1920

        pdfExecutor.execute {
            if (gen != renderGeneration.get()) return@execute
            val rawBmp = if (sourceIdx < 0) {
                createBlankSheetBitmap(lowRam = isLowRamDevice, forExport = false)
            } else {
                synchronized(rendererLock) {
                    val r = renderer
                    if (r == null) {
                        createBlankSheetBitmap(lowRam = isLowRamDevice, forExport = false)
                    } else {
                        renderPdfPageLocked(r, sourceIdx, previewMaxWidth, previewMaxHeight)
                    }
                }
            }

            if (rawBmp == null) return@execute
            val rotated = PdfPageCanvasView.rotateBitmapIfNeeded(rawBmp, rotation)

            runOnUiThread {
                if (isFinishing || isDestroyed || gen != renderGeneration.get()) {
                    if (!rotated.isRecycled) rotated.recycle()
                    return@runOnUiThread
                }
                binding.pdfCanvas.bindPage(rotated, state)
                val old = currentBitmap
                currentBitmap = rotated
                if (old != null && old !== rotated && !old.isRecycled) {
                    old.recycle()
                }
            }
        }
    }

    private fun createBlankSheetBitmap(lowRam: Boolean, forExport: Boolean): Bitmap {
        val w = if (forExport) {
            if (lowRam) 960 else 1080
        } else {
            if (lowRam) 720 else 840
        }
        val h = if (forExport) {
            if (lowRam) 1358 else 1528
        } else {
            if (lowRam) 1018 else 1188
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).apply {
            eraseColor(Color.WHITE)
        }
    }

    private fun renderPdfPageLocked(
        r: PdfRenderer,
        pageIndex: Int,
        maxWidth: Int,
        maxHeight: Int
    ): Bitmap? {
        if (pageIndex < 0 || pageIndex >= r.pageCount) return null
        r.openPage(pageIndex).use { page ->
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val scale = minOf(maxWidth.toFloat() / pw, maxHeight.toFloat() / ph)
            val w = (pw * scale).toInt().coerceIn(200, maxWidth)
            val h = (ph * scale).toInt().coerceIn(200, maxHeight)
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
        val pageOrderSnapshot = activePageOrder.toList()
        val statesSnapshot = HashMap<Int, PageEditState>(pageOrderSnapshot.size)
        for (i in pageOrderSnapshot.indices) {
            statesSnapshot[i] = editStates[i]?.deepCopy() ?: PageEditState()
        }
        val exportMaxW = if (isLowRamDevice) 1080 else 1240
        val exportMaxH = if (isLowRamDevice) 1680 else 1960

        Toast.makeText(this, "Exporting PDF…", Toast.LENGTH_SHORT).show()
        pdfExecutor.execute {
            val scratch = PdfPageCanvasView.AnnotationScratch()
            val outDoc = PdfDocument()
            try {
                for (i in pageOrderSnapshot.indices) {
                    val srcIdx = pageOrderSnapshot[i]
                    val state = statesSnapshot[i] ?: PageEditState()
                    val base = if (srcIdx < 0) {
                        createBlankSheetBitmap(lowRam = isLowRamDevice, forExport = true)
                    } else {
                        synchronized(rendererLock) {
                            val r = renderer
                            if (r == null) {
                                createBlankSheetBitmap(lowRam = isLowRamDevice, forExport = true)
                            } else {
                                renderPdfPageLocked(r, srcIdx, exportMaxW, exportMaxH)
                                    ?: createBlankSheetBitmap(lowRam = isLowRamDevice, forExport = true)
                            }
                        }
                    }
                    val rotated = PdfPageCanvasView.rotateBitmapIfNeeded(base, state.rotationDegrees)
                    val pageInfo = PdfDocument.PageInfo.Builder(rotated.width, rotated.height, i + 1).create()
                    val page = outDoc.startPage(pageInfo)
                    val c: Canvas = page.canvas
                    c.drawBitmap(rotated, 0f, 0f, null)
                    binding.pdfCanvas.drawAnnotations(
                        c,
                        RectF(0f, 0f, rotated.width.toFloat(), rotated.height.toFloat()),
                        state,
                        scratch
                    )
                    outDoc.finishPage(page)
                    rotated.recycle()
                }
                contentResolver.openOutputStream(destUri)?.use { out ->
                    outDoc.writeTo(out)
                } ?: throw IllegalStateException("Unable to open output stream")
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "Saved edited PDF cleanly!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                try {
                    outDoc.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun closeCurrentDocument() {
        val old = currentBitmap
        currentBitmap = null
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
        synchronized(rendererLock) {
            closeRendererLocked()
        }
    }

    private fun closeRendererLocked() {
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
