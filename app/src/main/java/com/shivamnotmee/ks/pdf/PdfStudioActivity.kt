package com.shivamnotmee.ks.pdf

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.databinding.ActivityPdfStudioBinding
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Inbuilt cache-free PDF Reader, Viewer & Editor using native Android PdfRenderer + PdfDocument.
 * Zero 3rd-party native library bloat; renders 1 page at a time so 2 GB RAM devices stay smooth.
 */
@SuppressLint("SetTextI18n")
class PdfStudioActivity : AppCompatActivity() {

    private data class InkColorOption(val label: String, val color: Int)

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

    @Volatile
    private var isExporting = false

    private val inkColors = listOf(
        InkColorOption("Blue", 0xFF0A84FF.toInt()),
        InkColorOption("Red", 0xFFFF3B30.toInt()),
        InkColorOption("Black", 0xFF111114.toInt()),
        InkColorOption("Green", 0xFF248A3D.toInt())
    )
    private var inkColorIndex = 0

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
            } else if (isExporting) {
                Toast.makeText(this, "Export already in progress…", Toast.LENGTH_SHORT).show()
            } else {
                savePdfLauncher.launch("KS_Edited_${System.currentTimeMillis() / 1000}.pdf")
            }
        }

        binding.btnPrevPage.setOnClickListener {
            if (activePageOrder.isNotEmpty() && currentLogicalIndex > 0) {
                showPage(currentLogicalIndex - 1)
            }
        }
        binding.btnNextPage.setOnClickListener {
            if (activePageOrder.isNotEmpty() && currentLogicalIndex < activePageOrder.lastIndex) {
                showPage(currentLogicalIndex + 1)
            }
        }

        binding.toolView.setOnClickListener { selectTool(PdfToolMode.VIEW) }
        binding.toolPen.setOnClickListener { selectTool(PdfToolMode.PEN) }
        binding.toolHighlight.setOnClickListener { selectTool(PdfToolMode.HIGHLIGHTER) }
        binding.toolText.setOnClickListener { selectTool(PdfToolMode.TEXT) }

        binding.toolColor.setOnClickListener {
            inkColorIndex = (inkColorIndex + 1) % inkColors.size
            val chosen = inkColors[inkColorIndex]
            binding.pdfCanvas.activeColor = chosen.color
            if (binding.pdfCanvas.toolMode == PdfToolMode.VIEW ||
                binding.pdfCanvas.toolMode == PdfToolMode.HIGHLIGHTER
            ) {
                selectTool(PdfToolMode.PEN)
            } else {
                updateColorButton(KsTheme.getPalette(this))
            }
        }

        binding.toolRotate.setOnClickListener {
            if (activePageOrder.isEmpty()) return@setOnClickListener
            val state = editStates.getOrPut(currentLogicalIndex) { PageEditState() }
            state.rotateClockwise90()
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
            if (activePageOrder.isEmpty()) return@setOnClickListener
            val state = editStates[currentLogicalIndex] ?: return@setOnClickListener
            if (state.undoLast()) {
                binding.pdfCanvas.invalidate()
            }
        }

        binding.toolAddPage.setOnClickListener { insertBlankPage() }

        binding.toolDeletePage.setOnClickListener {
            if (activePageOrder.isEmpty()) return@setOnClickListener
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

        binding.pdfCanvas.activeColor = inkColors[inkColorIndex].color
        applyTheme()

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
        val palette = KsTheme.getPalette(this)
        KsTheme.applyWindowChrome(this, palette, solidBackground = true)
        binding.root.setBackgroundColor(palette.backgroundColor)

        KsTheme.styleGlassCard(binding.pdfTopBar, palette, 0f)
        KsTheme.styleGlassCard(binding.pdfBottomBar, palette, 0f)
        KsTheme.styleGlassCard(binding.pdfEmptyState, palette, 24f)
        binding.tvPdfEmptyTitle.setTextColor(palette.textPrimary)
        binding.tvPdfEmptySubtitle.setTextColor(palette.textSecondary)

        KsTheme.stylePill(binding.btnPdfBack, palette)
        binding.btnPdfBack.setTextColor(palette.accentColor)
        KsTheme.stylePill(binding.btnPdfOpen, palette)
        binding.btnPdfOpen.setTextColor(palette.accentColor)
        KsTheme.stylePill(binding.btnPdfNew, palette)
        binding.btnPdfNew.setTextColor(palette.positiveColor)
        KsTheme.stylePill(binding.btnPdfSave, palette)
        binding.btnPdfSave.setTextColor(if (palette.isLight) 0xFFC96000.toInt() else 0xFFFF9F0A.toInt())
        KsTheme.stylePill(binding.btnPickPdfBig, palette)
        binding.btnPickPdfBig.setTextColor(palette.accentColor)

        binding.tvPdfTitle.setTextColor(palette.textPrimary)

        KsTheme.stylePill(binding.btnPrevPage, palette)
        binding.btnPrevPage.setTextColor(palette.textPrimary)
        binding.tvPageCounter.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnNextPage, palette)
        binding.btnNextPage.setTextColor(palette.textPrimary)

        KsTheme.stylePill(binding.toolRotate, palette)
        binding.toolRotate.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.toolFilter, palette)
        binding.toolFilter.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.toolUndo, palette)
        binding.toolUndo.setTextColor(if (palette.isLight) 0xFFC96000.toInt() else 0xFFFF9F0A.toInt())
        KsTheme.stylePill(binding.toolAddPage, palette)
        binding.toolAddPage.setTextColor(palette.positiveColor)
        KsTheme.stylePill(binding.toolDeletePage, palette)
        binding.toolDeletePage.setTextColor(if (palette.isLight) 0xFFD70015.toInt() else 0xFFFF453A.toInt())

        updateColorButton(palette)
        selectTool(binding.pdfCanvas.toolMode)
    }

    private fun updateColorButton(palette: ThemePalette) {
        val chosen = inkColors[inkColorIndex]
        val d = resources.displayMetrics.density
        val dotSize = (10 * d).toInt().coerceAtLeast(8)
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(chosen.color)
            setStroke((1 * d).toInt().coerceAtLeast(1), palette.strokeColor)
            setSize(dotSize, dotSize)
        }
        KsTheme.stylePill(binding.toolColor, palette)
        binding.toolColor.text = chosen.label
        binding.toolColor.setTextColor(palette.textPrimary)
        binding.toolColor.compoundDrawablePadding = (5 * d).toInt()
        binding.toolColor.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null)
    }

    override fun onDestroy() {
        renderGeneration.incrementAndGet()
        binding.pdfCanvas.bindPage(null, PageEditState())
        pdfExecutor.shutdownNow()
        closeCurrentDocument()
        (application as KsApplication).purgeOwnDiskCacheAsync()
        super.onDestroy()
    }

    private fun runPdfBg(task: () -> Unit): Boolean {
        if (isFinishing || isDestroyed || pdfExecutor.isShutdown || pdfExecutor.isTerminated) {
            return false
        }
        return try {
            pdfExecutor.execute(task)
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    private fun selectTool(mode: PdfToolMode) {
        val palette = KsTheme.getPalette(this)
        binding.pdfCanvas.toolMode = mode
        val pills = listOf(
            PdfToolMode.VIEW to binding.toolView,
            PdfToolMode.PEN to binding.toolPen,
            PdfToolMode.HIGHLIGHTER to binding.toolHighlight,
            PdfToolMode.TEXT to binding.toolText
        )
        for ((pillMode, view) in pills) {
            val active = pillMode == mode
            KsTheme.stylePill(
                view = view,
                palette = palette,
                fillColor = if (active) palette.searchBarColor else palette.pillColor,
                strokeColor = if (active) palette.accentColor else palette.strokeColor
            )
            view.setTextColor(if (active) palette.accentColor else palette.textPrimary)
        }
        updateColorButton(palette)
    }

    private fun resetToEmptyState() {
        binding.pdfCanvas.bindPage(null, PageEditState())
        activePageOrder.clear()
        editStates.clear()
        currentLogicalIndex = 0
        binding.tvPdfTitle.text = "KS PDF Studio"
        binding.tvPageCounter.text = "0 / 0"
        binding.pdfEmptyState.visibility = View.VISIBLE
    }

    private fun createBlankDocument() {
        renderGeneration.incrementAndGet()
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
        activePageOrder.clear()
        editStates.clear()
        currentLogicalIndex = 0
        binding.tvPdfTitle.text = "Opening…"
        binding.tvPageCounter.text = "0 / 0"

        val queued = runPdfBg {
            var pfd: ParcelFileDescriptor? = null
            var newRenderer: PdfRenderer? = null
            try {
                pfd = contentResolver.openFileDescriptor(uri, "r")
                if (pfd == null) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        resetToEmptyState()
                        Toast.makeText(this, "Could not open PDF file descriptor.", Toast.LENGTH_LONG).show()
                    }
                    return@runPdfBg
                }
                newRenderer = PdfRenderer(pfd)
                val pageCount = newRenderer.pageCount
                if (pageCount <= 0) {
                    try {
                        newRenderer.close()
                    } catch (_: Exception) {
                    }
                    try {
                        pfd.close()
                    } catch (_: Exception) {
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        resetToEmptyState()
                        Toast.makeText(this, "This PDF contains no readable pages.", Toast.LENGTH_LONG).show()
                    }
                    return@runPdfBg
                }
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
            } catch (t: Throwable) {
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
                    resetToEmptyState()
                    Toast.makeText(this, "Could not open PDF: ${t.localizedMessage ?: "invalid file"}", Toast.LENGTH_LONG).show()
                }
            }
        }
        if (!queued) {
            resetToEmptyState()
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

        runPdfBg {
            if (gen != renderGeneration.get()) return@runPdfBg
            var rawBmp: Bitmap? = null
            var rotated: Bitmap? = null
            var renderFailed = false
            try {
                rawBmp = if (sourceIdx < 0) {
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
                if (rawBmp == null) {
                    renderFailed = true
                    rawBmp = createBlankSheetBitmap(lowRam = isLowRamDevice, forExport = false)
                }
                if (gen != renderGeneration.get()) {
                    if (!rawBmp.isRecycled) rawBmp.recycle()
                    return@runPdfBg
                }
                rotated = PdfPageCanvasView.rotateBitmapIfNeeded(rawBmp, rotation)
                if (rotated !== rawBmp && !rawBmp.isRecycled) {
                    rawBmp.recycle()
                }
                rawBmp = null
                val finalBmp = rotated
                rotated = null
                runOnUiThread {
                    if (isFinishing || isDestroyed || gen != renderGeneration.get()) {
                        if (!finalBmp.isRecycled) finalBmp.recycle()
                        return@runOnUiThread
                    }
                    binding.pdfCanvas.bindPage(finalBmp, state)
                    val old = currentBitmap
                    currentBitmap = finalBmp
                    if (old != null && old !== finalBmp && !old.isRecycled) {
                        old.recycle()
                    }
                    if (renderFailed) {
                        Toast.makeText(this, "Page ${clamped + 1} could not be rendered cleanly.", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Throwable) {
                rotated?.let { if (!it.isRecycled) it.recycle() }
                rawBmp?.let { if (!it.isRecycled) it.recycle() }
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
        return try {
            renderPageBitmapAtScale(r, pageIndex, maxWidth, maxHeight)
        } catch (_: OutOfMemoryError) {
            (application as? KsApplication)?.iconCache?.evictAll()
            System.gc()
            try {
                renderPageBitmapAtScale(
                    r,
                    pageIndex,
                    (maxWidth / 2).coerceAtLeast(320),
                    (maxHeight / 2).coerceAtLeast(480)
                )
            } catch (_: Throwable) {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun renderPageBitmapAtScale(
        r: PdfRenderer,
        pageIndex: Int,
        maxWidth: Int,
        maxHeight: Int
    ): Bitmap? {
        r.openPage(pageIndex).use { page ->
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val scale = minOf(maxWidth.toFloat() / pw, maxHeight.toFloat() / ph)
            val w = (pw * scale).toInt().coerceIn(200, maxWidth)
            val h = (ph * scale).toInt().coerceIn(200, maxHeight)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bmp
            } catch (t: Throwable) {
                if (!bmp.isRecycled) bmp.recycle()
                throw t
            }
        }
    }

    private fun promptForTextNote(xRatio: Float, yRatio: Float) {
        currentFocus?.clearFocus()
        binding.pdfCanvas.clearFocus()

        val builder = AlertDialog.Builder(this)
        val dialogCtx = builder.context
        val d = resources.displayMetrics.density
        val padH = (20 * d).toInt()
        val padV = (10 * d).toInt()

        val container = FrameLayout(dialogCtx).apply {
            setPadding(padH, padV, padH, padV)
        }
        val input = EditText(dialogCtx).apply {
            hint = "Enter text note or signature…"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        }
        container.addView(input)

        val commitNote = {
            val txt = input.text.toString().replace('\n', ' ').trim()
            if (txt.isNotEmpty() && activePageOrder.isNotEmpty()) {
                val state = editStates.getOrPut(currentLogicalIndex) { PageEditState() }
                state.notes.add(PdfTextNote(xRatio, yRatio, txt, binding.pdfCanvas.activeColor))
                state.undoOrder.add(false)
                binding.pdfCanvas.invalidate()
            }
        }

        val dialog = builder
            .setTitle("Add Text to PDF")
            .setView(container)
            .setPositiveButton("Add") { _, _ -> commitNote() }
            .setNegativeButton("Cancel", null)
            .create()

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitNote()
                dialog.dismiss()
                true
            } else {
                false
            }
        }

        dialog.setOnShowListener {
            dialog.window?.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
            input.requestFocus()
            input.post {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }

        dialog.setOnDismissListener {
            input.clearFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(input.windowToken, 0)
        }

        dialog.show()
    }

    private fun exportEditedPdf(destUri: Uri) {
        if (isExporting) return
        val pageOrderSnapshot = activePageOrder.toList()
        if (pageOrderSnapshot.isEmpty()) return
        val statesSnapshot = HashMap<Int, PageEditState>(pageOrderSnapshot.size)
        for (i in pageOrderSnapshot.indices) {
            statesSnapshot[i] = editStates[i]?.deepCopy() ?: PageEditState()
        }
        val exportMaxW = if (isLowRamDevice) 960 else 1240
        val exportMaxH = if (isLowRamDevice) 1440 else 1960

        isExporting = true
        Toast.makeText(this, "Exporting PDF…", Toast.LENGTH_SHORT).show()
        val queued = runPdfBg {
            if (isLowRamDevice) {
                (application as? KsApplication)?.iconCache?.evictAll()
            }
            val scratch = PdfPageCanvasView.AnnotationScratch()
            val outDoc = PdfDocument()
            try {
                for (i in pageOrderSnapshot.indices) {
                    val srcIdx = pageOrderSnapshot[i]
                    val state = statesSnapshot[i] ?: PageEditState()
                    var base: Bitmap? = null
                    var rotated: Bitmap? = null
                    try {
                        base = if (srcIdx < 0) {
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
                        rotated = PdfPageCanvasView.rotateBitmapIfNeeded(base, state.rotationDegrees)
                        if (rotated !== base && !base.isRecycled) {
                            base.recycle()
                        }
                        val pageInfo = PdfDocument.PageInfo.Builder(rotated.width, rotated.height, i + 1).create()
                        val page = outDoc.startPage(pageInfo)
                        val c: Canvas = page.canvas
                        c.drawBitmap(rotated, 0f, 0f, null)
                        PdfPageCanvasView.drawAnnotations(
                            c,
                            RectF(0f, 0f, rotated.width.toFloat(), rotated.height.toFloat()),
                            state,
                            scratch
                        )
                        outDoc.finishPage(page)
                    } finally {
                        rotated?.let { if (!it.isRecycled) it.recycle() }
                        base?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
                contentResolver.openOutputStream(destUri)?.use { out ->
                    outDoc.writeTo(out)
                } ?: throw IllegalStateException("Unable to open output stream")
                runOnUiThread {
                    isExporting = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "Saved edited PDF cleanly!", Toast.LENGTH_LONG).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    isExporting = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        this,
                        "Export failed: ${t.localizedMessage ?: "Low memory"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                isExporting = false
                try {
                    outDoc.close()
                } catch (_: Exception) {
                }
            }
        }
        if (!queued) {
            isExporting = false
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
