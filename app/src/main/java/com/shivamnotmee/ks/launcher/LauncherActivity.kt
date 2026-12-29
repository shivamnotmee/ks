package com.shivamnotmee.ks.launcher

import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.viewpager2.widget.ViewPager2
import com.shivamnotmee.ks.R
import com.shivamnotmee.ks.cleaner.AppCacheInspector
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.controlcenter.KsEdgeOverlayService
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.databinding.ActivityLauncherBinding
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.theme.ThemeWallpaperActivity
import com.shivamnotmee.ks.theme.WallpaperEngine
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class LauncherActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLauncherBinding
    private lateinit var prefs: KsPrefs
    private var allApps: List<LauncherAppEntry> = emptyList()
    private var currentPalette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK)

    private var loadedWallpaperSignature: String? = null
    private var activeWallpaperBitmap: Bitmap? = null
    private val wallpaperGen = AtomicInteger(0)

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockAndWidgets()
            clockHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLauncherBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = KsPrefs(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.spotlightOverlay.visibility == View.VISIBLE) {
                    closeSpotlight()
                } else if (binding.homePager.currentItem != 0) {
                    binding.homePager.setCurrentItem(0, true)
                }
            }
        })

        binding.btnOpenSetupTop.setOnClickListener {
            startActivity(Intent(this, SetupWizardActivity::class.java))
        }
        binding.widgetClockCard.setOnLongClickListener {
            startActivity(Intent(this, ThemeWallpaperActivity::class.java))
            true
        }
        binding.widgetCleanerCard.setOnClickListener {
            startActivity(Intent(this, CleanerActivity::class.java))
        }
        binding.dynamicNotchPill.setOnClickListener {
            LiquidGlassHelper.springScale(it, 0.94f)
            it.postDelayed({ LiquidGlassHelper.springScale(it, 1.0f) }, 120L)
            startActivity(Intent(this, CleanerActivity::class.java))
        }
        binding.dynamicNotchPill.setOnLongClickListener {
            KsEdgeOverlayService.openControlCenter(this)
            true
        }

        binding.btnSpotlightPill.setOnClickListener { openSpotlight() }
        binding.btnCloseSpotlight.setOnClickListener { closeSpotlight() }
        binding.etSpotlight.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterSpotlight(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.rvSpotlightResults.layoutManager = GridLayoutManager(this, 4)

        applyThemeAndWallpaper()
        loadAppsAsync()
        ensureOverlayServiceRunning()
    }

    override fun onResume() {
        super.onResume()
        applyThemeAndWallpaper()
        updateClockAndWidgets()
        clockHandler.post(clockTicker)
        (application as KsApplication).purgeOwnDiskCache()
        ensureOverlayServiceRunning()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTicker)
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.ivLauncherWallpaper.setImageDrawable(null)
        activeWallpaperBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        activeWallpaperBitmap = null
    }

    private fun applyThemeAndWallpaper() {
        val palette = KsTheme.getPalette(this)
        currentPalette = palette

        KsTheme.applyWindowChrome(this, palette, solidBackground = false)
        binding.launcherRoot.setBackgroundColor(palette.backgroundColor)

        binding.tvNotchLeftTime.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.dynamicNotchPill, palette)
        binding.tvDynamicPillStatus.setTextColor(palette.textPrimary)

        KsTheme.stylePill(binding.btnOpenSetupTop, palette)
        binding.btnOpenSetupTop.setTextColor(palette.accentColor)

        KsTheme.styleGlassCard(binding.widgetClockCard, palette)
        binding.tvWidgetClock.setTextColor(palette.textPrimary)
        binding.tvWidgetBattery.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.widgetCleanerCard, palette)
        binding.tvWidgetRam.setTextColor(palette.textPrimary)
        binding.tvWidgetStorage.setTextColor(palette.accentColor)

        binding.tvPageIndicator.setTextColor(palette.textSecondary)
        KsTheme.styleSearchBar(binding.btnSpotlightPill, palette, radiusDp = 999f)
        binding.btnSpotlightPill.setTextColor(palette.textSecondary)

        KsTheme.styleDock(binding.iosDock, palette)
        styleDockSlotLabel(binding.dockSlot1.root, palette)
        styleDockSlotLabel(binding.dockSlot2.root, palette)
        styleDockSlotLabel(binding.dockSlot3.root, palette)
        styleDockSlotLabel(binding.dockSlot4.root, palette)

        binding.spotlightOverlay.setBackgroundColor(palette.spotlightOverlayColor)
        KsTheme.styleSearchBar(binding.etSpotlight, palette)
        binding.etSpotlight.setTextColor(palette.textPrimary)
        binding.etSpotlight.setHintTextColor(palette.textSecondary)
        binding.btnCloseSpotlight.setTextColor(palette.accentColor)

        (binding.homePager.adapter as? HomePagerAdapter)?.updatePalette(palette)
        if (binding.spotlightOverlay.visibility == View.VISIBLE) {
            filterSpotlight(binding.etSpotlight.text?.toString().orEmpty())
        }

        val sig = KsTheme.wallpaperSignature(this)
        if (sig != loadedWallpaperSignature) {
            loadedWallpaperSignature = sig
            refreshWallpaperBitmapAsync()
        }
    }

    private fun refreshWallpaperBitmapAsync() {
        val gen = wallpaperGen.incrementAndGet()
        if (!KsTheme.isLauncherWallpaperEnabled(this)) {
            binding.ivLauncherWallpaper.setImageDrawable(null)
            activeWallpaperBitmap?.let { if (!it.isRecycled) it.recycle() }
            activeWallpaperBitmap = null
            return
        }

        thread {
            val bmp = WallpaperEngine.loadActiveWallpaper(
                context = this,
                targetWidth = WallpaperEngine.MAX_WIDTH,
                targetHeight = WallpaperEngine.MAX_HEIGHT
            )
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != wallpaperGen.get()) {
                    if (!bmp.isRecycled) bmp.recycle()
                    return@runOnUiThread
                }
                val old = activeWallpaperBitmap
                activeWallpaperBitmap = bmp
                binding.ivLauncherWallpaper.setImageBitmap(bmp)
                if (old != null && old !== bmp && !old.isRecycled) {
                    old.recycle()
                }
            }
        }
    }

    private fun styleDockSlotLabel(slot: View, palette: ThemePalette) {
        val tv = slot.findViewById<TextView>(R.id.tvAppLabel) ?: return
        tv.setTextColor(palette.textPrimary)
        if (palette.isLight) {
            tv.setShadowLayer(1.5f, 0f, 1f, 0x40FFFFFF)
        } else {
            tv.setShadowLayer(2f, 0f, 1f, 0x80000000.toInt())
        }
    }

    private fun ensureOverlayServiceRunning() {
        if (Settings.canDrawOverlays(this) &&
            (prefs.topControlCenterEnabled || prefs.bottomPillEnabled || prefs.notchPillEnabled)
        ) {
            val svc = Intent(this, KsEdgeOverlayService::class.java)
            ContextCompat.startForegroundService(this, svc)
        }
    }

    private fun loadAppsAsync() {
        val iconPx = (54 * resources.displayMetrics.density).toInt()
        thread {
            val loaded = LauncherAppRepository.loadAllApps(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                bindDock(iconPx)
                bindPages(iconPx)
            }
        }
    }

    private fun bindPages(iconPx: Int) {
        val pageSize = 16 // 4x4 airy iOS layout suited for Vivo 1820 screen
        val pages = allApps.chunked(pageSize).ifEmpty { listOf(emptyList()) }
        binding.homePager.adapter = HomePagerAdapter(this, pages, allApps, iconPx, currentPalette) { entry ->
            LauncherAppRepository.launch(this, entry)
        }
        val total = pages.size + 1
        updatePageDots(binding.homePager.currentItem, total)
        binding.homePager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePageDots(position, total)
            }
        })
    }

    private fun updatePageDots(position: Int, total: Int) {
        binding.tvPageIndicator.text = (0 until total).joinToString(" ") { idx ->
            if (idx == position) "●" else "○"
        }
    }

    private fun bindDock(iconPx: Int) {
        val cleaner = allApps.firstOrNull { it.customTarget == CleanerActivity::class.java }
            ?: LauncherAppEntry("KS Cleaner", packageName, null, "Productivity", CleanerActivity::class.java, 0xFF30D158.toInt())
        val pdfStudio = allApps.firstOrNull { it.customTarget == PdfStudioActivity::class.java }
            ?: LauncherAppEntry("KS PDF", packageName, null, "Productivity", PdfStudioActivity::class.java, 0xFFFF453A.toInt())
        val dialer = allApps.firstOrNull {
            it.packageName.contains("dialer") || it.packageName.contains("phone") || it.label.equals("Phone", true)
        } ?: allApps.firstOrNull { it.customTarget == ThemeWallpaperActivity::class.java } ?: cleaner
        val browser = allApps.firstOrNull {
            it.packageName.contains("chrome") || it.packageName.contains("browser") || it.label.contains("Browser", true)
        } ?: allApps.firstOrNull { it.customTarget == SetupWizardActivity::class.java } ?: pdfStudio

        bindDockSlot(binding.dockSlot1.root, dialer, iconPx)
        bindDockSlot(binding.dockSlot2.root, browser, iconPx)
        bindDockSlot(binding.dockSlot3.root, cleaner, iconPx)
        bindDockSlot(binding.dockSlot4.root, pdfStudio, iconPx)
    }

    private fun bindDockSlot(slot: View, entry: LauncherAppEntry, iconPx: Int) {
        slot.findViewById<ImageView>(R.id.ivAppIcon)
            .setImageBitmap(LauncherAppRepository.getSquircleIcon(this, entry, iconPx))
        slot.findViewById<TextView>(R.id.tvAppLabel).text = entry.label
        styleDockSlotLabel(slot, currentPalette)
        slot.setOnClickListener { LauncherAppRepository.launch(this, entry) }
    }

    private fun updateClockAndWidgets() {
        val now = Date()
        val timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        val dateText = SimpleDateFormat("EEE · MMM dd", Locale.getDefault()).format(now).uppercase(Locale.getDefault())
        binding.tvNotchLeftTime.text = timeText
        binding.tvWidgetClock.text = timeText
        binding.tvWidgetDate.text = dateText

        val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        binding.tvWidgetBattery.text = "Battery · $pct%"

        val health = AppCacheInspector.getDeviceHealth(this)
        binding.tvWidgetRam.text = "${FormatUtils.formatBytes(health.availableRamBytes)} RAM"
        binding.tvWidgetStorage.text = "${FormatUtils.formatBytes(health.freeStorageBytes)} Free · Clean ›"
        binding.tvDynamicPillStatus.text = "KS · ${FormatUtils.formatBytes(health.availableRamBytes)} Free"
    }

    private fun openSpotlight() {
        binding.spotlightOverlay.visibility = View.VISIBLE
        binding.etSpotlight.setText("")
        filterSpotlight("")
        binding.etSpotlight.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(binding.etSpotlight, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSpotlight() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etSpotlight.windowToken, 0)
        binding.spotlightOverlay.visibility = View.GONE
    }

    private fun filterSpotlight(query: String) {
        val q = query.trim().lowercase(Locale.getDefault())
        val filtered = if (q.isEmpty()) {
            allApps.take(16)
        } else {
            allApps.filter { it.label.lowercase(Locale.getDefault()).contains(q) }.take(24)
        }
        val iconPx = (54 * resources.displayMetrics.density).toInt()
        binding.rvSpotlightResults.adapter = AppGridAdapter(this, filtered, iconPx, currentPalette) { entry ->
            closeSpotlight()
            LauncherAppRepository.launch(this, entry)
        }
    }
}
