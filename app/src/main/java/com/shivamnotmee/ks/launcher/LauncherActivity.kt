package com.shivamnotmee.ks.launcher

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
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
import android.widget.Toast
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
import com.shivamnotmee.ks.lockscreen.KsLockScreenActivity
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.theme.ThemeWallpaperActivity
import com.shivamnotmee.ks.theme.WallpaperEngine
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import com.shivamnotmee.ks.voice.VoiceAssistantActivity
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
    private var homePages: MutableList<MutableList<LauncherAppEntry>> = mutableListOf()
    private var spotlightResults: List<LauncherAppEntry> = emptyList()
    private var currentPalette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK)

    private var editMode = false
    private var selectedEditPage = -1
    private var selectedEditIndex = -1
    private var selectedAppKey: String? = null

    private var islandTorchOn = false
    private var loadedWallpaperSignature: String? = null
    private var loadedIconSignature: String? = null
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

        KsTheme.applySafeSystemBarPadding(binding.launcherContent, extraTopDp = 4f, extraBottomDp = 10f)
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
                when {
                    binding.spotlightOverlay.visibility == View.VISIBLE -> closeSpotlight()
                    editMode -> exitEditMode()
                    binding.dynamicIslandCard.visibility == View.VISIBLE ->
                        binding.dynamicIslandCard.visibility = View.GONE
                    binding.homePager.currentItem != 0 -> binding.homePager.setCurrentItem(0, true)
                }
            }
        })

        setupButtonsAndDynamicIsland()
        setupEditControls()
        setupSpotlight()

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

    private fun setupButtonsAndDynamicIsland() {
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
        binding.widgetCleanerCard.setOnLongClickListener {
            enterEditMode(null, -1, -1)
            true
        }

        binding.dynamicNotchPill.setOnClickListener {
            LiquidGlassHelper.springScale(it, 0.94f)
            it.postDelayed({
                if (!isFinishing && !isDestroyed) LiquidGlassHelper.springScale(it, 1.0f)
            }, 120L)
            val show = binding.dynamicIslandCard.visibility != View.VISIBLE
            binding.dynamicIslandCard.visibility = if (show) View.VISIBLE else View.GONE
        }
        binding.dynamicNotchPill.setOnLongClickListener {
            KsEdgeOverlayService.openControlCenter(this)
            true
        }

        binding.islandBtnVoice.setOnClickListener {
            binding.dynamicIslandCard.visibility = View.GONE
            startActivity(Intent(this, VoiceAssistantActivity::class.java))
        }
        binding.islandBtnClean.setOnClickListener {
            binding.dynamicIslandCard.visibility = View.GONE
            startActivity(Intent(this, CleanerActivity::class.java))
        }
        binding.islandBtnLock.setOnClickListener {
            binding.dynamicIslandCard.visibility = View.GONE
            startActivity(Intent(this, KsLockScreenActivity::class.java))
        }
        binding.islandBtnTorch.setOnClickListener {
            toggleIslandTorch()
        }
        binding.btnVoicePillHome.setOnClickListener {
            startActivity(Intent(this, VoiceAssistantActivity::class.java))
        }
    }

    private fun setupEditControls() {
        binding.btnEditDone.setOnClickListener { exitEditMode() }
        binding.btnEditCustomize.setOnClickListener {
            startActivity(Intent(this, ThemeWallpaperActivity::class.java))
        }
        binding.btnEditPages.setOnClickListener { showManagePagesDialog() }
        binding.btnMoveLeft.setOnClickListener { nudgeSelectedApp(-1) }
        binding.btnMoveRight.setOnClickListener { nudgeSelectedApp(1) }
        binding.btnMovePage.setOnClickListener { showMoveToPageDialog() }
        binding.btnMoveDock.setOnClickListener { pinSelectedToDockDialog() }
    }

    private fun setupSpotlight() {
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
    }

    private fun toggleIslandTorch() {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            islandTorchOn = !islandTorchOn
            cm.setTorchMode(id, islandTorchOn)
            binding.islandBtnTorch.text = if (islandTorchOn) "🔦 On" else "🔦 Torch"
        } catch (_: Exception) {
            Toast.makeText(this, "Flashlight unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (binding.spotlightOverlay.visibility == View.VISIBLE) {
            closeSpotlight()
        }
        if (editMode) {
            exitEditMode()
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

    private fun currentIconSizePx(): Int {
        val dp = if (KsTheme.isLargeIconsEnabled(this)) 58f else 50f
        return (dp * resources.displayMetrics.density).roundToInt().coerceAtLeast(16)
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

        KsTheme.styleGlassCard(binding.dynamicIslandCard, palette, 22f)
        binding.tvIslandHeader.setTextColor(palette.textPrimary)
        listOf(binding.islandBtnVoice, binding.islandBtnClean, binding.islandBtnTorch, binding.islandBtnLock).forEach {
            KsTheme.stylePill(it, palette)
            it.setTextColor(palette.textPrimary)
        }

        KsTheme.stylePill(binding.btnOpenSetupTop, palette)
        binding.btnOpenSetupTop.setTextColor(palette.accentColor)

        KsTheme.stylePill(binding.btnEditPages, palette)
        binding.btnEditPages.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnEditCustomize, palette)
        binding.btnEditCustomize.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnEditDone, palette)
        binding.btnEditDone.setTextColor(palette.accentColor)

        KsTheme.styleGlassCard(binding.editMoveBar, palette, 18f)
        binding.btnMoveLeft.setTextColor(palette.textPrimary)
        binding.btnMoveRight.setTextColor(palette.textPrimary)
        binding.btnMovePage.setTextColor(palette.accentColor)
        binding.btnMoveDock.setTextColor(palette.positiveColor)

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
        KsTheme.styleSearchBar(binding.btnVoicePillHome, palette, radiusDp = 999f)

        KsTheme.styleDock(binding.iosDock, palette)
        val iconSig = "${KsTheme.getIconStyle(this).name}|${KsTheme.isIosIconPackEnabled(this)}|${KsTheme.isLargeIconsEnabled(this)}|${palette.mode.name}"
        if (loadedIconSignature != iconSig && allApps.isNotEmpty()) {
            loadedIconSignature = iconSig
            val iconPx = currentIconSizePx()
            bindDock(iconPx)
            (binding.homePager.adapter as? HomePagerAdapter)?.updateEditState(
                editMode, selectedAppKey, KsTheme.isLargeIconsEnabled(this), iconPx
            )
        } else {
            styleDockSlotLabel(binding.dockSlot1.root, palette)
            styleDockSlotLabel(binding.dockSlot2.root, palette)
            styleDockSlotLabel(binding.dockSlot3.root, palette)
            styleDockSlotLabel(binding.dockSlot4.root, palette)
        }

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
        if (KsTheme.isLargeIconsEnabled(this)) {
            tv.visibility = View.GONE
            return
        }
        tv.visibility = View.VISIBLE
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
        val iconPx = currentIconSizePx()
        val appCtx = applicationContext
        runBg {
            val loaded = LauncherAppRepository.loadAllApps(appCtx)
            val savedPages = HomeLayoutStore.loadSavedPageKeys(appCtx)
            val hidden = HomeLayoutStore.loadHiddenKeys(appCtx)
            val builtPages = HomeLayoutStore.buildPages(loaded, savedPages, hidden)
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != appsLoadGen.get()) return@runOnUiThread
                allApps = loaded
                homePages = builtPages
                bindDock(iconPx)
                bindPages(iconPx)
                if (binding.spotlightOverlay.visibility == View.VISIBLE) {
                    filterSpotlight(binding.etSpotlight.text?.toString().orEmpty())
                }
            }
        }
    }

    private fun bindPages(iconPx: Int) {
        if (homePages.isEmpty()) homePages.add(mutableListOf())
        val prevPage = binding.homePager.currentItem
        val hideLabels = KsTheme.isLargeIconsEnabled(this)
        binding.homePager.adapter = HomePagerAdapter(
            context = this,
            pages = homePages,
            allApps = allApps,
            iconSizePx = iconPx,
            palette = currentPalette,
            editMode = editMode,
            selectedKey = selectedAppKey,
            hideLabels = hideLabels,
            onAppClick = { pageIdx, idxInPage, entry ->
                if (!editMode || pageIdx < 0) {
                    LauncherAppRepository.launch(this, entry)
                } else {
                    handleAppClickInEditMode(pageIdx, idxInPage, entry)
                }
            },
            onAppLongClick = { pageIdx, idxInPage, entry ->
                if (pageIdx >= 0) {
                    enterEditMode(entry, pageIdx, idxInPage)
                }
            },
            onDeleteClick = { pageIdx, idxInPage, entry ->
                if (pageIdx >= 0) {
                    promptDeleteOrRemoveApp(pageIdx, idxInPage, entry)
                }
            }
        )
        val total = homePages.size + 1
        val targetPage = prevPage.coerceIn(0, (total - 1).coerceAtLeast(0))
        if (binding.homePager.currentItem != targetPage) {
            binding.homePager.setCurrentItem(targetPage, false)
        }
        updatePageDots(targetPage, total)
    }

    private fun enterEditMode(initialEntry: LauncherAppEntry?, pageIdx: Int, idxInPage: Int) {
        editMode = true
        binding.homeEditBar.visibility = View.VISIBLE
        binding.widgetsRow.visibility = View.GONE
        if (initialEntry != null && pageIdx >= 0 && idxInPage >= 0) {
            selectedEditPage = pageIdx
            selectedEditIndex = idxInPage
            selectedAppKey = HomeLayoutStore.appKey(initialEntry)
            binding.editMoveBar.visibility = View.VISIBLE
        } else {
            selectedEditPage = -1
            selectedEditIndex = -1
            selectedAppKey = null
            binding.editMoveBar.visibility = View.GONE
        }
        (binding.homePager.adapter as? HomePagerAdapter)?.updateEditState(
            true, selectedAppKey, KsTheme.isLargeIconsEnabled(this), currentIconSizePx()
        )
    }

    private fun exitEditMode() {
        editMode = false
        selectedEditPage = -1
        selectedEditIndex = -1
        selectedAppKey = null
        binding.homeEditBar.visibility = View.GONE
        binding.editMoveBar.visibility = View.GONE
        binding.widgetsRow.visibility = View.VISIBLE
        HomeLayoutStore.savePages(this, homePages)
        (binding.homePager.adapter as? HomePagerAdapter)?.updateEditState(
            false, null, KsTheme.isLargeIconsEnabled(this), currentIconSizePx()
        )
    }

    private fun handleAppClickInEditMode(pageIdx: Int, idxInPage: Int, entry: LauncherAppEntry) {
        val clickedKey = HomeLayoutStore.appKey(entry)
        if (selectedAppKey == null) {
            selectedAppKey = clickedKey
            selectedEditPage = pageIdx
            selectedEditIndex = idxInPage
            binding.editMoveBar.visibility = View.VISIBLE
            (binding.homePager.adapter as? HomePagerAdapter)?.updateEditState(
                true, selectedAppKey, KsTheme.isLargeIconsEnabled(this), currentIconSizePx()
            )
        } else if (selectedAppKey == clickedKey) {
            selectedAppKey = null
            selectedEditPage = -1
            selectedEditIndex = -1
            binding.editMoveBar.visibility = View.GONE
            (binding.homePager.adapter as? HomePagerAdapter)?.updateEditState(
                true, null, KsTheme.isLargeIconsEnabled(this), currentIconSizePx()
            )
        } else {
            // Swap selected app with tapped app!
            if (HomeLayoutStore.swapApps(homePages, selectedEditPage, selectedEditIndex, pageIdx, idxInPage)) {
                HomeLayoutStore.savePages(this, homePages)
                selectedEditPage = pageIdx
                selectedEditIndex = idxInPage
                bindPages(currentIconSizePx())
            }
        }
    }

    private fun nudgeSelectedApp(delta: Int) {
        if (selectedEditPage !in homePages.indices) return
        val page = homePages[selectedEditPage]
        val nextIdx = (selectedEditIndex + delta).coerceIn(0, (page.size - 1).coerceAtLeast(0))
        if (nextIdx == selectedEditIndex) return
        if (HomeLayoutStore.swapApps(homePages, selectedEditPage, selectedEditIndex, selectedEditPage, nextIdx)) {
            selectedEditIndex = nextIdx
            HomeLayoutStore.savePages(this, homePages)
            bindPages(currentIconSizePx())
        }
    }

    private fun showMoveToPageDialog() {
        if (selectedEditPage !in homePages.indices) return
        val labels = Array(homePages.size + 1) { i ->
            if (i < homePages.size) "Page ${i + 1}" else "+ New Page ${homePages.size + 1}"
        }
        AlertDialog.Builder(this)
            .setTitle("Move App to Page")
            .setItems(labels) { _, which ->
                if (which == homePages.size) {
                    homePages.add(mutableListOf())
                }
                if (HomeLayoutStore.moveAppInPages(homePages, selectedEditPage, selectedEditIndex, which, homePages[which].size)) {
                    selectedEditPage = which
                    selectedEditIndex = homePages[which].lastIndex
                    HomeLayoutStore.savePages(this, homePages)
                    bindPages(currentIconSizePx())
                    binding.homePager.setCurrentItem(which, true)
                }
            }
            .show()
    }

    private fun pinSelectedToDockDialog() {
        val page = homePages.getOrNull(selectedEditPage) ?: return
        val entry = page.getOrNull(selectedEditIndex) ?: return
        val slots = arrayOf("Dock Slot 1", "Dock Slot 2", "Dock Slot 3", "Dock Slot 4")
        AlertDialog.Builder(this)
            .setTitle("Pin ${entry.label} to Dock")
            .setItems(slots) { _, which ->
                val keys = resolveDockEntries().map { HomeLayoutStore.appKey(it) }.toMutableList()
                while (keys.size < 4) keys.add("")
                keys[which] = HomeLayoutStore.appKey(entry)
                HomeLayoutStore.saveDockKeys(this, keys)
                bindDock(currentIconSizePx())
                Toast.makeText(this, "Pinned ${entry.label} to Dock", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showManagePagesDialog() {
        val options = arrayOf(
            "+ Add New Home Page",
            "Remove Current Page (if empty)",
            "Restore Hidden Home Apps",
            "Reset Default App Order"
        )
        AlertDialog.Builder(this)
            .setTitle("Manage Home Pages")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        homePages.add(mutableListOf())
                        HomeLayoutStore.savePages(this, homePages)
                        bindPages(currentIconSizePx())
                        binding.homePager.setCurrentItem(homePages.lastIndex, true)
                    }
                    1 -> {
                        val cur = binding.homePager.currentItem
                        if (homePages.size > 1 && cur in homePages.indices && homePages[cur].isEmpty()) {
                            homePages.removeAt(cur)
                            HomeLayoutStore.savePages(this, homePages)
                            bindPages(currentIconSizePx())
                        } else {
                            Toast.makeText(this, "Move apps off this page first (keep at least 1 page).", Toast.LENGTH_SHORT).show()
                        }
                    }
                    2 -> {
                        HomeLayoutStore.saveHiddenKeys(this, emptySet())
                        loadAppsAsync()
                        Toast.makeText(this, "Restored all hidden apps to Home.", Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        HomeLayoutStore.savePages(this, emptyList())
                        HomeLayoutStore.saveHiddenKeys(this, emptySet())
                        HomeLayoutStore.saveDockKeys(this, emptyList())
                        loadAppsAsync()
                        Toast.makeText(this, "Reset Home layout to default.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun promptDeleteOrRemoveApp(pageIdx: Int, idxInPage: Int, entry: LauncherAppEntry) {
        val isBuiltInKs = entry.customTarget != null
        val options = if (isBuiltInKs) {
            arrayOf("Remove from Home Screen")
        } else {
            arrayOf("Remove from Home Screen", "Uninstall App")
        }
        AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setItems(options) { _, which ->
                if (which == 0) {
                    val hidden = HomeLayoutStore.loadHiddenKeys(this)
                    hidden.add(HomeLayoutStore.appKey(entry))
                    HomeLayoutStore.saveHiddenKeys(this, hidden)
                    homePages.getOrNull(pageIdx)?.removeAt(idxInPage)
                    if (selectedAppKey == HomeLayoutStore.appKey(entry)) {
                        selectedAppKey = null
                        binding.editMoveBar.visibility = View.GONE
                    }
                    HomeLayoutStore.savePages(this, homePages)
                    bindPages(currentIconSizePx())
                    Toast.makeText(this, "${entry.label} removed from Home (still in App Library).", Toast.LENGTH_SHORT).show()
                } else if (which == 1) {
                    try {
                        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${entry.packageName}")))
                    } catch (_: Exception) {
                        Toast.makeText(this, "Unable to uninstall system app.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updatePageDots(position: Int, total: Int) {
        binding.tvPageIndicator.text = (0 until total).joinToString(" ") { idx ->
            if (idx == position) "●" else "○"
        }
    }

    private fun resolveDockEntries(): List<LauncherAppEntry> {
        val cleaner = allApps.firstOrNull { it.customTarget == CleanerActivity::class.java }
            ?: LauncherAppEntry("KS Cleaner", packageName, null, "Productivity", CleanerActivity::class.java, 0xFF30D158.toInt())
        val pdfStudio = allApps.firstOrNull { it.customTarget == PdfStudioActivity::class.java }
            ?: LauncherAppEntry("KS PDF", packageName, null, "Productivity", PdfStudioActivity::class.java, 0xFFFF453A.toInt())
        val voice = allApps.firstOrNull { it.customTarget == VoiceAssistantActivity::class.java }
            ?: LauncherAppEntry("KS Voice", packageName, null, "Utilities", VoiceAssistantActivity::class.java, 0xFF5E5CE6.toInt())
        val dialer = allApps.firstOrNull {
            it.label.equals("Phone", true) || it.packageName.contains("dialer") || it.packageName.endsWith(".phone")
        } ?: voice

        val defaults = listOf(dialer, voice, cleaner, pdfStudio)
        val savedKeys = HomeLayoutStore.loadDockKeys(this)
        if (savedKeys.isEmpty()) return defaults

        val byKey = allApps.associateBy { HomeLayoutStore.appKey(it) }
        return List(4) { idx ->
            val k = savedKeys.getOrNull(idx).orEmpty()
            byKey[k] ?: defaults[idx]
        }
    }

    private fun bindDock(iconPx: Int) {
        val entries = resolveDockEntries()
        bindDockSlot(binding.dockSlot1.root, entries[0], iconPx)
        bindDockSlot(binding.dockSlot2.root, entries[1], iconPx)
        bindDockSlot(binding.dockSlot3.root, entries[2], iconPx)
        bindDockSlot(binding.dockSlot4.root, entries[3], iconPx)
    }

    private fun bindDockSlot(slot: View, entry: LauncherAppEntry, iconPx: Int) {
        slot.contentDescription = entry.label
        val iv = slot.findViewById<ImageView>(R.id.ivAppIcon)
        val lp = iv.layoutParams
        lp.width = iconPx
        lp.height = iconPx
        iv.layoutParams = lp
        iv.setImageBitmap(LauncherAppRepository.getSquircleIcon(this, entry, iconPx))
        slot.findViewById<TextView>(R.id.tvAppLabel).text = entry.label
        styleDockSlotLabel(slot, currentPalette)
        slot.setOnClickListener { LauncherAppRepository.launch(this, entry) }
        slot.setOnLongClickListener {
            enterEditMode(null, -1, -1)
            true
        }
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
                binding.tvDynamicPillStatus.text = "KS · ${FormatUtils.formatBytes(health.availableRamBytes)}"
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
        val iconPx = currentIconSizePx()
        binding.rvSpotlightResults.adapter = AppGridAdapter(
            context = this,
            items = filtered,
            iconSizePx = iconPx,
            palette = currentPalette,
            hideLabels = KsTheme.isLargeIconsEnabled(this),
            onAppClick = { entry ->
                closeSpotlight()
                LauncherAppRepository.launch(this, entry)
            }
        )
    }
}
