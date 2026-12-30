package com.shivamnotmee.ks.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class LauncherActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLauncherBinding
    private lateinit var prefs: KsPrefs
    private var allApps: List<LauncherAppEntry> = emptyList()
    private var spotlightResults: List<LauncherAppEntry> = emptyList()
    private var currentPalette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK)

    private var loadedWallpaperSignature: String? = null
    private var activeWallpaperBitmap: Bitmap? = null
    private val wallpaperGen = AtomicInteger(0)
    private val appsLoadGen = AtomicInteger(0)
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private var packageReceiverRegistered = false

    private val clockHandler = Handler(Looper.getMainLooper())
    private val reloadAppsRunnable = Runnable { loadAppsAsync() }
    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockAndWidgets()
            clockHandler.postDelayed(this, 15_000L)
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_PACKAGE_ADDED ||
                action == Intent.ACTION_PACKAGE_REMOVED ||
                action == Intent.ACTION_PACKAGE_CHANGED ||
                action == Intent.ACTION_PACKAGE_REPLACED
            ) {
                val pkg = intent.data?.schemeSpecificPart
                if (!pkg.isNullOrEmpty()) {
                    val cache = (applicationContext as? KsApplication)?.iconCache
                    if (cache != null) {
                        val prefix = "$pkg/"
                        for (k in cache.snapshot().keys) {
                            if (k.startsWith(prefix)) {
                                cache.remove(k)
                            }
                        }
                    }
                }
                clockHandler.removeCallbacks(reloadAppsRunnable)
                clockHandler.postDelayed(reloadAppsRunnable, 250L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLauncherBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = KsPrefs(this)

        KsTheme.applySafeSystemBarPadding(
            binding.launcherContent,
            extraTopDp = 4f,
            extraBottomDp = 12f
        )
        KsTheme.applySafeSystemBarPadding(
            binding.spotlightOverlay,
            extraTopDp = 12f,
            extraBottomDp = 12f,
            extraHorizontalDp = 18f
        )
        ViewCompat.setOnApplyWindowInsetsListener(binding.rvSpotlightResults) { v, insets ->
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, maxOf(imeBottom, navBottom))
            insets
        }

        val pagerCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val total = binding.homePager.adapter?.itemCount ?: 1
                updatePageDots(position, total)
            }
        }
        pageChangeCallback = pagerCallback
        binding.homePager.registerOnPageChangeCallback(pagerCallback)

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
            it.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    LiquidGlassHelper.springScale(it, 1.0f)
                }
            }, 120L)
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
        binding.etSpotlight.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                val topMatch = spotlightResults.firstOrNull()
                if (topMatch != null) {
                    closeSpotlight()
                    LauncherAppRepository.launch(this, topMatch)
                } else {
                    closeSpotlight()
                }
                true
            } else {
                false
            }
        }

        binding.rvSpotlightResults.layoutManager = GridLayoutManager(this, 4)

        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, packageReceiver, pkgFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        packageReceiverRegistered = true

        applyThemeAndWallpaper()
        loadAppsAsync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (binding.spotlightOverlay.visibility == View.VISIBLE) {
            closeSpotlight()
        }
        if ((binding.homePager.adapter?.itemCount ?: 0) > 0 && binding.homePager.currentItem != 0) {
            binding.homePager.setCurrentItem(0, true)
        }
    }

    override fun onResume() {
        super.onResume()
        applyThemeAndWallpaper()
        updateClockAndWidgets()
        clockHandler.removeCallbacks(clockTicker)
        clockHandler.post(clockTicker)
        (application as? KsApplication)?.purgeOwnDiskCacheAsync()
        ensureOverlayServiceRunning()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTicker)
        if (binding.spotlightOverlay.visibility == View.VISIBLE) {
            closeSpotlight()
        }
    }

    override fun onDestroy() {
        wallpaperGen.incrementAndGet()
        appsLoadGen.incrementAndGet()
        clockHandler.removeCallbacksAndMessages(null)
        bgExecutor.shutdownNow()
        if (packageReceiverRegistered) {
            try {
                unregisterReceiver(packageReceiver)
            } catch (_: IllegalArgumentException) {
            }
            packageReceiverRegistered = false
        }
        pageChangeCallback?.let {
            binding.homePager.unregisterOnPageChangeCallback(it)
        }
        pageChangeCallback = null
        binding.homePager.adapter = null
        binding.rvSpotlightResults.adapter = null
        binding.ivLauncherWallpaper.setImageDrawable(null)
        activeWallpaperBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        activeWallpaperBitmap = null
        super.onDestroy()
    }

    private fun runBg(task: () -> Unit) {
        if (bgExecutor.isShutdown || isFinishing || isDestroyed) return
        try {
            bgExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun applyThemeAndWallpaper() {
        val palette = KsTheme.getPalette(this)
        currentPalette = palette

        KsTheme.applyWindowChrome(this, palette, solidBackground = false)
        binding.launcherRoot.setBackgroundColor(palette.backgroundColor)

        binding.tvNotchLeftTime.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.dynamicNotchPill, palette)
        binding.dynamicPillDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.positiveColor)
        }
        binding.tvDynamicPillStatus.setTextColor(palette.textPrimary)

        KsTheme.stylePill(binding.btnOpenSetupTop, palette)
        binding.btnOpenSetupTop.setTextColor(palette.accentColor)

        KsTheme.styleGlassCard(binding.widgetClockCard, palette)
        binding.tvWidgetDate.setTextColor(if (palette.isLight) 0xFFD70015.toInt() else 0xFFFF453A.toInt())
        binding.tvWidgetClock.setTextColor(palette.textPrimary)
        binding.tvWidgetBattery.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.widgetCleanerCard, palette)
        binding.tvWidgetCleanerTitle.setTextColor(palette.positiveColor)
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

        val appCtx = applicationContext
        runBg {
            val bmp = WallpaperEngine.loadActiveWallpaper(
                context = appCtx,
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
            (prefs.topControlCenterEnabled || prefs.bottomPillEnabled || prefs.notchPillEnabled || prefs.edgeGesturesEnabled)
        ) {
            try {
                val svc = Intent(this, KsEdgeOverlayService::class.java)
                ContextCompat.startForegroundService(this, svc)
            } catch (_: Exception) {
            }
        }
    }

    private fun loadAppsAsync() {
        val gen = appsLoadGen.incrementAndGet()
        val iconPx = (50 * resources.displayMetrics.density).roundToInt().coerceAtLeast(16)
        val appCtx = applicationContext
        runBg {
            val loaded = LauncherAppRepository.loadAllApps(appCtx)
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != appsLoadGen.get()) return@runOnUiThread
                allApps = loaded
                bindDock(iconPx)
                bindPages(iconPx)
                if (binding.spotlightOverlay.visibility == View.VISIBLE) {
                    filterSpotlight(binding.etSpotlight.text?.toString().orEmpty())
                }
            }
        }
    }

    private fun bindPages(iconPx: Int) {
        val pageSize = 16 // 4x4 airy iOS layout suited for Vivo 1820 screen
        val pages = allApps.chunked(pageSize).ifEmpty { listOf(emptyList()) }
        val prevPage = binding.homePager.currentItem
        binding.homePager.adapter = HomePagerAdapter(this, pages, allApps, iconPx, currentPalette) { entry ->
            LauncherAppRepository.launch(this, entry)
        }
        val total = pages.size + 1
        val targetPage = prevPage.coerceIn(0, (total - 1).coerceAtLeast(0))
        if (binding.homePager.currentItem != targetPage) {
            binding.homePager.setCurrentItem(targetPage, false)
        }
        updatePageDots(targetPage, total)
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
            it.label.equals("Phone", true) || it.packageName.contains("dialer") || it.packageName.endsWith(".phone")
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
        slot.contentDescription = entry.label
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

        val batIntent = try {
            ContextCompat.registerReceiver(
                this,
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
            null
        }
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        binding.tvWidgetBattery.text = "Battery · $pct%"

        val appCtx = applicationContext
        runBg {
            val health = AppCacheInspector.getDeviceHealth(appCtx)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.tvWidgetRam.text = "${FormatUtils.formatBytes(health.availableRamBytes)} RAM"
                binding.tvWidgetStorage.text = "${FormatUtils.formatBytes(health.freeStorageBytes)} Free · Clean ›"
                binding.tvDynamicPillStatus.text = "KS · ${FormatUtils.formatBytes(health.availableRamBytes)} Free"
            }
        }
    }

    private fun openSpotlight() {
        binding.spotlightOverlay.visibility = View.VISIBLE
        binding.etSpotlight.setText("")
        filterSpotlight("")
        binding.etSpotlight.post {
            if (isFinishing || isDestroyed || binding.spotlightOverlay.visibility != View.VISIBLE) {
                return@post
            }
            binding.etSpotlight.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(binding.etSpotlight, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun closeSpotlight() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        binding.etSpotlight.windowToken?.let { token ->
            imm?.hideSoftInputFromWindow(token, 0)
        }
        binding.etSpotlight.clearFocus()
        binding.spotlightOverlay.visibility = View.GONE
    }

    private fun filterSpotlight(query: String) {
        val q = query.trim().lowercase(Locale.getDefault())
        val filtered = if (q.isEmpty()) {
            allApps.take(16)
        } else {
            allApps.filter { it.label.lowercase(Locale.getDefault()).contains(q) }.take(24)
        }
        spotlightResults = filtered
        val iconPx = (50 * resources.displayMetrics.density).roundToInt().coerceAtLeast(16)
        binding.rvSpotlightResults.adapter = AppGridAdapter(this, filtered, iconPx, currentPalette) { entry ->
            closeSpotlight()
            LauncherAppRepository.launch(this, entry)
        }
    }
}
