package com.shivamnotmee.ks.launcher

import android.content.Intent
import android.content.IntentFilter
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
import com.shivamnotmee.ks.databinding.ActivityLauncherBinding
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class LauncherActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLauncherBinding
    private lateinit var prefs: KsPrefs
    private var allApps: List<LauncherAppEntry> = emptyList()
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

        binding.btnOpenSetupTop.setOnClickListener {
            startActivity(Intent(this, SetupWizardActivity::class.java))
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

        loadAppsAsync()
        ensureOverlayServiceRunning()
    }

    override fun onResume() {
        super.onResume()
        updateClockAndWidgets()
        clockHandler.post(clockTicker)
        (application as KsApplication).purgeOwnDiskCache()
        ensureOverlayServiceRunning()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTicker)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (binding.spotlightOverlay.visibility == View.VISIBLE) {
            closeSpotlight()
        } else if (binding.homePager.currentItem != 0) {
            binding.homePager.setCurrentItem(0, true)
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
                allApps = loaded
                bindDock(iconPx)
                bindPages(iconPx)
            }
        }
    }

    private fun bindPages(iconPx: Int) {
        val pageSize = 16 // 4x4 airy iOS layout suited for Vivo 1820 screen
        val pages = allApps.chunked(pageSize).ifEmpty { listOf(emptyList()) }
        binding.homePager.adapter = HomePagerAdapter(this, pages, allApps, iconPx) { entry ->
            LauncherAppRepository.launch(this, entry)
        }
        binding.homePager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val total = pages.size + 1
                val dots = (0 until total).joinToString(" ") { idx ->
                    if (idx == position) "●" else "○"
                }
                binding.tvPageIndicator.text = dots
            }
        })
    }

    private fun bindDock(iconPx: Int) {
        val cleaner = allApps.firstOrNull { it.customTarget == CleanerActivity::class.java }
            ?: LauncherAppEntry("KS Cleaner", packageName, null, "Productivity", CleanerActivity::class.java, 0xFF30D158.toInt())
        val pdfStudio = allApps.firstOrNull { it.customTarget == PdfStudioActivity::class.java }
            ?: LauncherAppEntry("KS PDF", packageName, null, "Productivity", PdfStudioActivity::class.java, 0xFFFF453A.toInt())
        val dialer = allApps.firstOrNull {
            it.packageName.contains("dialer") || it.packageName.contains("phone") || it.label.equals("Phone", true)
        } ?: allApps.firstOrNull { it.customTarget == SetupWizardActivity::class.java } ?: cleaner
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
        binding.rvSpotlightResults.adapter = AppGridAdapter(this, filtered, iconPx) { entry ->
            closeSpotlight()
            LauncherAppRepository.launch(this, entry)
        }
    }
}
