package com.shivamnotmee.ks.theme

import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.shivamnotmee.ks.controlcenter.KsEdgeOverlayService
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsIconStyle
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.databinding.ActivityThemeWallpaperBinding
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

class ThemeWallpaperActivity : AppCompatActivity() {

    private lateinit var binding: ActivityThemeWallpaperBinding

    private var selectedMode: KsThemeMode = KsThemeMode.BLACK
    private var selectedPreset: WallpaperPreset = WallpaperPreset.BLACK_AURORA
    private var useCustomPhoto: Boolean = false
    private var blurEnabled: Boolean = false
    private var selectedIconStyle: KsIconStyle = KsIconStyle.CLASSIC
    private var iosIconPackEnabled: Boolean = true
    private var largeIconsEnabled: Boolean = false
    private var glassOpacity: Float = 0.78f
    private var isApplyingWallpaper: Boolean = false

    private var currentPreviewBitmap: Bitmap? = null
    private val previewGeneration = AtomicInteger(0)
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private val presetCards = LinkedHashMap<WallpaperPreset, FrameLayout>()
    private val presetImageViews = ArrayList<ImageView>()
    private val thumbnailBitmaps = ArrayList<Bitmap>()

    private val pickPhotoLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                onCustomPhotoPicked(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityThemeWallpaperBinding.inflate(layoutInflater)
        setContentView(binding.root)

        selectedMode = KsTheme.getThemeMode(this)
        selectedPreset = WallpaperPreset.fromName(KsTheme.getWallpaperPresetName(this))
        useCustomPhoto = KsTheme.isCustomWallpaperEnabled(this) && WallpaperEngine.hasCustomWallpaper(this)
        blurEnabled = KsTheme.isWallpaperBlurEnabled(this)
        selectedIconStyle = KsTheme.getIconStyle(this)
        iosIconPackEnabled = KsTheme.isIosIconPackEnabled(this)
        largeIconsEnabled = KsTheme.isLargeIconsEnabled(this)
        glassOpacity = KsTheme.getGlassOpacity(this)

        setupRoundedPreviewFrame()
        setupMiniPreviewIcons()
        buildPresetGallery()
        setupListeners()

        applyThemeStudioChrome()
        refreshSelectionStates()
        refreshLivePreview()
    }

    override fun onDestroy() {
        previewGeneration.incrementAndGet()
        bgExecutor.shutdownNow()
        binding.ivPreviewWallpaper.setImageDrawable(null)
        currentPreviewBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        currentPreviewBitmap = null

        for (iv in presetImageViews) {
            iv.setImageDrawable(null)
        }
        presetImageViews.clear()
        for (bmp in thumbnailBitmaps) {
            if (!bmp.isRecycled) bmp.recycle()
        }
        thumbnailBitmaps.clear()
        presetCards.clear()
        super.onDestroy()
    }

    private fun runBg(task: () -> Unit) {
        if (bgExecutor.isShutdown || isFinishing || isDestroyed) return
        try {
            bgExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun setupRoundedPreviewFrame() {
        val radiusPx = 22f * resources.displayMetrics.density
        binding.previewPhoneFrame.clipToOutline = true
        binding.previewPhoneFrame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
    }

    private fun setupMiniPreviewIcons() {
        val iconColors = intArrayOf(
            0xFF30D158.toInt(),
            0xFFFF453A.toInt(),
            0xFFBF5AF2.toInt()
        )
        val iconViews = listOf(binding.previewIcon1, binding.previewIcon2, binding.previewIcon3)
        val d = resources.displayMetrics.density
        iconViews.forEachIndexed { idx, v ->
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * d
                setColor(iconColors[idx])
            }
        }

        val dockColors = intArrayOf(
            0xFF34C759.toInt(),
            0xFF0A84FF.toInt(),
            0xFF30D158.toInt(),
            0xFFFF453A.toInt()
        )
        val dockViews = listOf(
            binding.previewDockDot1,
            binding.previewDockDot2,
            binding.previewDockDot3,
            binding.previewDockDot4
        )
        dockViews.forEachIndexed { idx, v ->
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 5f * d
                setColor(dockColors[idx])
            }
        }
    }

    private fun setupListeners() {
        binding.btnBackTheme.setOnClickListener { finish() }

        binding.pillThemeBlack.setOnClickListener { onThemePillClicked(KsThemeMode.BLACK, it) }
        binding.pillThemeWhite.setOnClickListener { onThemePillClicked(KsThemeMode.WHITE, it) }
        binding.pillThemeCreamy.setOnClickListener { onThemePillClicked(KsThemeMode.CREAMY, it) }

        binding.btnPickCustomPhoto.setOnClickListener {
            pickPhotoLauncher.launch("image/*")
        }

        binding.btnClearCustomPhoto.setOnClickListener {
            useCustomPhoto = false
            selectedPreset = WallpaperPreset.defaultFor(selectedMode)
            refreshSelectionStates()
            refreshLivePreview()
        }

        binding.swSoftBlur.isChecked = blurEnabled
        binding.swSoftBlur.setOnCheckedChangeListener { _, checked ->
            blurEnabled = checked
            refreshLivePreview()
        }

        binding.chipIconClassic.setOnClickListener { onIconStyleClicked(KsIconStyle.CLASSIC) }
        binding.chipIconDark.setOnClickListener { onIconStyleClicked(KsIconStyle.DARK) }
        binding.chipIconClear.setOnClickListener { onIconStyleClicked(KsIconStyle.CLEAR) }
        binding.chipIconTinted.setOnClickListener { onIconStyleClicked(KsIconStyle.TINTED) }

        binding.swIosIconPack.isChecked = iosIconPackEnabled
        binding.swIosIconPack.setOnCheckedChangeListener { _, checked ->
            iosIconPackEnabled = checked
        }

        binding.swLargeIcons.isChecked = largeIconsEnabled
        binding.swLargeIcons.setOnCheckedChangeListener { _, checked ->
            largeIconsEnabled = checked
            binding.tvPreviewAppLabel.visibility = if (checked) View.GONE else View.VISIBLE
        }
        binding.tvPreviewAppLabel.visibility = if (largeIconsEnabled) View.GONE else View.VISIBLE

        binding.seekGlassOpacity.progress = ((glassOpacity - 0.25f) * 100f).toInt().coerceIn(0, 70)
        binding.seekGlassOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                glassOpacity = (0.25f + progress / 100f).coerceIn(0.25f, 0.96f)
                if (fromUser) applyThemeStudioChrome()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.btnApplyLauncher.setOnClickListener {
            if (isApplyingWallpaper) return@setOnClickListener
            persistSelection()
            Toast.makeText(
                this,
                "Applied ${selectedMode.displayName} theme & ${selectedIconStyle.displayName} icons",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }

        binding.btnSetPhoneWallpaper.setOnClickListener {
            applyPhoneSystemWallpaper()
        }
    }

    private fun onIconStyleClicked(style: KsIconStyle) {
        selectedIconStyle = style
        refreshSelectionStates()
    }

    private fun onThemePillClicked(mode: KsThemeMode, view: View) {
        LiquidGlassHelper.springScale(view, 0.94f)
        view.postDelayed({
            if (!isFinishing && !isDestroyed) {
                LiquidGlassHelper.springScale(view, 1.0f)
            }
        }, 110L)

        selectedMode = mode
        if (!useCustomPhoto && selectedPreset.themeMode != mode) {
            selectedPreset = WallpaperPreset.defaultFor(mode)
        }
        applyThemeStudioChrome()
        refreshSelectionStates()
        refreshLivePreview()
    }

    private fun buildPresetGallery() {
        val d = resources.displayMetrics.density
        val cardRadius = 14f * d
        val presets = WallpaperPreset.entries
        binding.wallpaperRowsContainer.removeAllViews()
        presetCards.clear()
        for (iv in presetImageViews) {
            iv.setImageDrawable(null)
        }
        presetImageViews.clear()
        for (bmp in thumbnailBitmaps) {
            if (!bmp.isRecycled) bmp.recycle()
        }
        thumbnailBitmaps.clear()

        // 2 rows of 3 cards
        for (rowIdx in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = (10 * d).toInt()
                }
            }

            for (colIdx in 0 until 3) {
                val index = rowIdx * 3 + colIdx
                if (index >= presets.size) break
                val preset = presets[index]

                val container = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, (124 * d).toInt(), 1f).apply {
                        if (colIdx > 0) marginStart = (6 * d).toInt()
                        if (colIdx < 2) marginEnd = (6 * d).toInt()
                    }
                    clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, cardRadius)
                        }
                    }
                }

                val iv = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                container.addView(iv)
                presetImageViews.add(iv)

                val badgeColor = if (preset.themeMode == KsThemeMode.BLACK) 0xCC0E0E14.toInt() else 0xD9FFFFFF.toInt()
                val textColor = if (preset.themeMode == KsThemeMode.BLACK) 0xFFFFFFFF.toInt() else 0xFF1A1A1E.toInt()
                val label = TextView(this).apply {
                    text = preset.title
                    textSize = 11f
                    paint.isFakeBoldText = true
                    gravity = Gravity.CENTER
                    setTextColor(textColor)
                    setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(badgeColor)
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM
                    )
                }
                container.addView(label)

                val borderOverlay = View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                container.addView(borderOverlay)

                container.setOnClickListener {
                    LiquidGlassHelper.springScale(it, 0.94f)
                    it.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            LiquidGlassHelper.springScale(it, 1.0f)
                        }
                    }, 110L)
                    useCustomPhoto = false
                    selectedPreset = preset
                    selectedMode = preset.themeMode
                    applyThemeStudioChrome()
                    refreshSelectionStates()
                    refreshLivePreview()
                }

                presetCards[preset] = container
                row.addView(container)

                // Render low-RAM thumbnail sequentially off UI thread
                runBg {
                    val thumb = WallpaperEngine.renderPresetBitmap(preset, 140, 230)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            thumbnailBitmaps.add(thumb)
                            iv.setImageBitmap(thumb)
                        } else if (!thumb.isRecycled) {
                            thumb.recycle()
                        }
                    }
                }
            }
            binding.wallpaperRowsContainer.addView(row)
        }
    }

    private fun onCustomPhotoPicked(uri: Uri) {
        binding.btnPickCustomPhoto.isEnabled = false
        binding.btnPickCustomPhoto.text = "Processing photo…"
        val appCtx = applicationContext
        runBg {
            val saved = WallpaperEngine.saveCustomPhotoFromUri(appCtx, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnPickCustomPhoto.isEnabled = true
                binding.btnPickCustomPhoto.text = "Pick Custom Photo"
                if (saved) {
                    useCustomPhoto = true
                    refreshSelectionStates()
                    refreshLivePreview()
                    Toast.makeText(this, "Custom wallpaper ready", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Could not decode selected image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun refreshLivePreview() {
        val gen = previewGeneration.incrementAndGet()
        val presetSnapshot = selectedPreset
        val customSnapshot = useCustomPhoto
        val blurSnapshot = blurEnabled
        val appCtx = applicationContext

        runBg {
            val bmp = WallpaperEngine.loadActiveWallpaper(
                context = appCtx,
                targetWidth = 300,
                targetHeight = 460,
                overridePreset = presetSnapshot,
                overrideUseCustom = customSnapshot,
                overrideBlur = blurSnapshot
            )
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != previewGeneration.get()) {
                    if (!bmp.isRecycled) bmp.recycle()
                    return@runOnUiThread
                }
                val old = currentPreviewBitmap
                currentPreviewBitmap = bmp
                binding.ivPreviewWallpaper.setImageBitmap(bmp)
                if (old != null && old !== bmp && !old.isRecycled) {
                    old.recycle()
                }
            }
        }
    }

    private fun applyThemeStudioChrome() {
        val palette: ThemePalette = KsTheme.paletteFor(selectedMode)
        KsTheme.applyWindowChrome(this, palette, solidBackground = true)

        binding.themeStudioRoot.setBackgroundColor(palette.backgroundColor)
        KsTheme.stylePill(binding.btnBackTheme, palette)
        binding.btnBackTheme.setTextColor(palette.accentColor)
        binding.tvStudioTitle.setTextColor(palette.textPrimary)
        binding.tvStudioSubtitle.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.cardPreviewWrapper, palette)
        KsTheme.styleGlassCard(binding.previewPhoneFrame, palette, radiusDp = 22f)
        KsTheme.styleGlassCard(binding.cardThemeSelector, palette)
        KsTheme.styleGlassCard(binding.cardWallpaperGallery, palette)
        KsTheme.styleGlassCard(binding.cardIconCustomization, palette)

        // Mini preview chrome
        val previewPalette = palette.copy(
            glassCardColor = KsTheme.applyAlphaRatio(palette.glassCardColor, glassOpacity),
            dockColor = KsTheme.applyAlphaRatio(palette.dockColor, (glassOpacity - 0.06f).coerceIn(0.22f, 0.96f))
        )
        KsTheme.stylePill(binding.previewNotchPill, previewPalette)
        binding.tvPreviewPillText.setTextColor(palette.textPrimary)
        KsTheme.styleGlassCard(binding.previewWidgetCard, previewPalette, radiusDp = 12f)
        binding.tvPreviewWidgetTime.setTextColor(palette.textPrimary)
        binding.tvPreviewWidgetSub.setTextColor(palette.textSecondary)
        binding.tvPreviewAppLabel.setTextColor(palette.textPrimary)
        if (palette.isLight) {
            binding.tvPreviewAppLabel.setShadowLayer(1.5f, 0f, 1f, 0x40FFFFFF)
        } else {
            binding.tvPreviewAppLabel.setShadowLayer(2f, 0f, 1f, 0x80000000.toInt())
        }
        KsTheme.styleDock(binding.previewDock, previewPalette, radiusDp = 14f)

        binding.tvPreviewCaption.setTextColor(palette.textSecondary)
        binding.tvPreviewCaption.text = "Live Preview · ${selectedMode.displayName} (${selectedMode.subtitle})"

        binding.tvAppearanceHeader.setTextColor(palette.textPrimary)
        binding.tvGalleryHeader.setTextColor(palette.textPrimary)
        binding.tvActiveWallpaperBadge.setTextColor(palette.accentColor)
        binding.tvIconCustomHeader.setTextColor(palette.textPrimary)
        binding.tvGlassOpacityLabel.setTextColor(palette.textSecondary)
        KsTheme.styleSwitch(binding.swIosIconPack, palette)
        KsTheme.styleSwitch(binding.swLargeIcons, palette)

        KsTheme.stylePill(binding.btnPickCustomPhoto, palette)
        binding.btnPickCustomPhoto.setTextColor(palette.accentColor)

        KsTheme.stylePill(binding.btnClearCustomPhoto, palette)
        binding.btnClearCustomPhoto.setTextColor(palette.textPrimary)

        KsTheme.styleSwitch(binding.swSoftBlur, palette)
        binding.tvBlurHint.setTextColor(palette.textSecondary)

        KsTheme.stylePill(
            binding.btnApplyLauncher,
            palette,
            fillColor = palette.accentColor,
            strokeColor = palette.accentColor
        )
        binding.btnApplyLauncher.setTextColor(0xFFFFFFFF.toInt())

        KsTheme.stylePill(binding.btnSetPhoneWallpaper, palette)
        binding.btnSetPhoneWallpaper.setTextColor(palette.accentColor)

        // Style the 3 swatches
        styleThemeSwatch(binding.swatchBlack, 0xFF000000.toInt(), 0xFF3A3A44.toInt())
        styleThemeSwatch(binding.swatchWhite, 0xFFFFFFFF.toInt(), 0x40000000)
        styleThemeSwatch(binding.swatchCreamy, 0xFFF6EFE2.toInt(), 0x668B6F4E)

        binding.tvLabelBlack.setTextColor(palette.textPrimary)
        binding.tvSubBlack.setTextColor(palette.textSecondary)
        binding.tvLabelWhite.setTextColor(palette.textPrimary)
        binding.tvSubWhite.setTextColor(palette.textSecondary)
        binding.tvLabelCreamy.setTextColor(palette.textPrimary)
        binding.tvSubCreamy.setTextColor(palette.textSecondary)
        refreshSelectionStates()
    }

    private fun styleThemeSwatch(view: View, fillColor: Int, borderColor: Int) {
        val d = resources.displayMetrics.density
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke((1.5f * d).toInt().coerceAtLeast(1), borderColor)
        }
    }

    private fun refreshSelectionStates() {
        val palette = KsTheme.paletteFor(selectedMode)
        val pills = mapOf(
            KsThemeMode.BLACK to binding.pillThemeBlack,
            KsThemeMode.WHITE to binding.pillThemeWhite,
            KsThemeMode.CREAMY to binding.pillThemeCreamy
        )
        for ((mode, view) in pills) {
            val isSelected = mode == selectedMode
            val fill = if (isSelected) palette.searchBarColor else palette.pillColor
            val stroke = if (isSelected) palette.accentColor else palette.strokeColor
            val strokeW = if (isSelected) 2f else 1f
            KsTheme.styleChip(view, fill, stroke, radiusDp = 18f, strokeWidthDp = strokeW)
        }

        val iconChips = mapOf(
            KsIconStyle.CLASSIC to binding.chipIconClassic,
            KsIconStyle.DARK to binding.chipIconDark,
            KsIconStyle.CLEAR to binding.chipIconClear,
            KsIconStyle.TINTED to binding.chipIconTinted
        )
        for ((style, chip) in iconChips) {
            val active = style == selectedIconStyle
            val fill = if (active) palette.accentColor else palette.pillColor
            val stroke = if (active) palette.accentColor else palette.strokeColor
            KsTheme.styleChip(chip, fill, stroke, radiusDp = 12f, strokeWidthDp = 1.2f)
            chip.setTextColor(if (active) 0xFFFFFFFF.toInt() else palette.textPrimary)
        }

        val d = resources.displayMetrics.density
        for ((preset, card) in presetCards) {
            val borderOverlay = card.getChildAt(2)
            val isSelected = !useCustomPhoto && preset == selectedPreset
            borderOverlay.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0x00000000)
                cornerRadius = 14f * d
                if (isSelected) {
                    setStroke((2.5f * d).toInt().coerceAtLeast(2), palette.accentColor)
                } else {
                    setStroke((1f * d).toInt().coerceAtLeast(1), palette.strokeColor)
                }
            }
        }

        binding.btnClearCustomPhoto.visibility = if (useCustomPhoto) View.VISIBLE else View.GONE
        binding.tvActiveWallpaperBadge.text = if (useCustomPhoto) {
            if (blurEnabled) "Custom Photo · Blur" else "Custom Photo"
        } else {
            if (blurEnabled) "${selectedPreset.title} · Blur" else selectedPreset.title
        }
    }

    private fun persistSelection() {
        KsTheme.setThemeMode(this, selectedMode)
        KsTheme.setWallpaperPresetName(this, selectedPreset.name)
        KsTheme.setCustomWallpaperEnabled(this, useCustomPhoto)
        KsTheme.setWallpaperBlurEnabled(this, blurEnabled)
        KsTheme.setIconStyle(this, selectedIconStyle)
        KsTheme.setIosIconPackEnabled(this, iosIconPackEnabled)
        KsTheme.setLargeIconsEnabled(this, largeIconsEnabled)
        KsTheme.setGlassOpacity(this, glassOpacity)
        KsTheme.setLauncherWallpaperEnabled(this, true)
        KsTheme.bumpWallpaperVersion(this)
        (application as? KsApplication)?.apply {
            iconCache.evictAll()
            purgeOwnDiskCacheAsync()
        }
        if (Settings.canDrawOverlays(this)) {
            KsEdgeOverlayService.refreshOverlays(this)
        }
    }

    private fun applyPhoneSystemWallpaper() {
        if (isApplyingWallpaper) return
        isApplyingWallpaper = true
        persistSelection()
        binding.btnApplyLauncher.isEnabled = false
        binding.btnSetPhoneWallpaper.isEnabled = false
        binding.btnSetPhoneWallpaper.text = "Applying Phone Wallpaper…"

        val presetSnapshot = selectedPreset
        val customSnapshot = useCustomPhoto
        val blurSnapshot = blurEnabled
        val appCtx = applicationContext

        runBg {
            val fullBitmap = WallpaperEngine.loadActiveWallpaper(
                context = appCtx,
                targetWidth = WallpaperEngine.MAX_WIDTH,
                targetHeight = WallpaperEngine.MAX_HEIGHT,
                overridePreset = presetSnapshot,
                overrideUseCustom = customSnapshot,
                overrideBlur = blurSnapshot
            )
            val result = WallpaperEngine.applyToSystemWallpaper(appCtx, fullBitmap)
            if (!fullBitmap.isRecycled) {
                fullBitmap.recycle()
            }
            runOnUiThread {
                isApplyingWallpaper = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnApplyLauncher.isEnabled = true
                binding.btnSetPhoneWallpaper.isEnabled = true
                binding.btnSetPhoneWallpaper.text = "Set as Phone Wallpaper"
                if (result.isSuccess) {
                    Toast.makeText(
                        this,
                        "Phone & KS Launcher wallpaper updated!",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    val err = result.exceptionOrNull()?.localizedMessage ?: "Permission required"
                    Toast.makeText(
                        this,
                        "System wallpaper failed ($err) — applied to KS Launcher",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}
