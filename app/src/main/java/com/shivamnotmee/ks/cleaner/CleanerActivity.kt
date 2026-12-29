package com.shivamnotmee.ks.cleaner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.R
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.databinding.ActivityCleanerBinding
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import java.util.concurrent.Executors

class CleanerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCleanerBinding
    private lateinit var prefs: KsPrefs
    private var currentGroups: List<JunkGroup> = emptyList()
    private var cachedApps: List<AppCacheEntry> = emptyList()
    private val bgExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var isBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCleanerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = KsPrefs(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })

        binding.btnBackCleaner.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.btnScanJunk.setOnClickListener { ensureStorageAndScan() }
        binding.btnCleanNow.setOnClickListener { cleanSelected() }
        binding.btnMemoryRelief.setOnClickListener { runMemoryRelief() }
        binding.btnGrantUsageOrAutoClean.setOnClickListener { onUsageOrAutoCleanClicked() }

        refreshDeviceHealth()
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
        refreshDeviceHealth()
        refreshAppCaches()
    }

    private fun applyTheme() {
        val palette = com.shivamnotmee.ks.core.KsTheme.getPalette(this)
        com.shivamnotmee.ks.core.KsTheme.applyWindowChrome(this, palette, solidBackground = true)
        binding.root.setBackgroundColor(palette.backgroundColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnBackCleaner, palette)
        binding.btnBackCleaner.setTextColor(palette.accentColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.tvSelfCacheBadge, palette)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnScanJunk, palette)
        binding.btnScanJunk.setTextColor(palette.accentColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnCleanNow, palette)
        binding.btnCleanNow.setTextColor(palette.positiveColor)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnMemoryRelief, palette)
        com.shivamnotmee.ks.core.KsTheme.stylePill(binding.btnGrantUsageOrAutoClean, palette)
        binding.tvStorageSummary.setTextColor(palette.textPrimary)
        binding.tvRamSummary.setTextColor(palette.textPrimary)
        binding.tvLifetimeCleaned.setTextColor(palette.textSecondary)
        binding.tvScanStatus.setTextColor(palette.textSecondary)
        binding.tvAppCacheSummary.setTextColor(palette.textSecondary)
    }

    override fun onDestroy() {
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun refreshDeviceHealth() {
        val appCtx = applicationContext
        val ksApp = application as KsApplication
        bgExecutor.execute {
            val ownFreed = ksApp.purgeOwnDiskCache()
            val h = AppCacheInspector.getDeviceHealth(appCtx)
            val totalCleaned = prefs.totalBytesCleaned
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                applyDeviceHealthUi(h, ownFreed, totalCleaned)
            }
        }
    }

    private fun applyDeviceHealthUi(h: DeviceHealthSnapshot, ownFreed: Long, totalCleaned: Long) {
        val usedStorage = (h.totalStorageBytes - h.freeStorageBytes).coerceAtLeast(0L)
        val storagePct = if (h.totalStorageBytes > 0L) ((usedStorage * 100L) / h.totalStorageBytes).toInt() else 0
        binding.tvStorageSummary.text =
            "Storage: ${FormatUtils.formatBytes(h.freeStorageBytes)} free of ${FormatUtils.formatBytes(h.totalStorageBytes)}"
        binding.pbStorage.progress = storagePct

        val usedRam = (h.totalRamBytes - h.availableRamBytes).coerceAtLeast(0L)
        val ramPct = if (h.totalRamBytes > 0L) ((usedRam * 100L) / h.totalRamBytes).toInt() else 0
        binding.tvRamSummary.text =
            "RAM: ${FormatUtils.formatBytes(h.availableRamBytes)} free of ${FormatUtils.formatBytes(h.totalRamBytes)}"
        binding.pbRam.progress = ramPct

        binding.tvLifetimeCleaned.text =
            "Total freed with KS: ${FormatUtils.formatBytes(totalCleaned)}"
        binding.tvSelfCacheBadge.text =
            if (ownFreed == 0L) "KS Cache: 0 B" else "Purged ${FormatUtils.formatBytes(ownFreed)}"
    }

    private fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun ensureStorageAndScan() {
        if (!hasStoragePermission()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    101
                )
            }
            return
        }

        if (isBusy) return
        isBusy = true
        binding.tvScanStatus.text = "Scanning temporary files safely…"
        binding.btnScanJunk.isEnabled = false
        binding.btnCleanNow.isEnabled = false
        val ksApp = application as KsApplication
        val appCtx = applicationContext

        bgExecutor.execute {
            val ownFreed = ksApp.purgeOwnDiskCache()
            val report = TempFileScanner.scanSharedStorage(ownFreed)
            val health = AppCacheInspector.getDeviceHealth(appCtx)
            val totalCleaned = prefs.totalBytesCleaned
            runOnUiThread {
                isBusy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnScanJunk.isEnabled = true
                binding.btnCleanNow.isEnabled = true
                currentGroups = report.groups
                renderJunkGroups()
                val totalJunk = report.groups.sumOf { it.totalBytes }
                val totalCount = report.groups.sumOf { it.files.size }
                binding.tvScanStatus.text = if (totalCount == 0) {
                    "Scanned ${report.totalScannedFiles} items — storage is already clean!"
                } else {
                    "Found $totalCount temporary items (${FormatUtils.formatBytes(totalJunk)}) across ${report.totalScannedFiles} scanned entries."
                }
                applyDeviceHealthUi(health, ownFreed, totalCleaned)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            ensureStorageAndScan()
        }
    }

    private fun renderJunkGroups() {
        val palette = com.shivamnotmee.ks.core.KsTheme.getPalette(this)
        binding.junkContainer.removeAllViews()
        for (group in currentGroups) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                com.shivamnotmee.ks.core.KsTheme.styleGlassCard(this, palette, 20f)
                setPadding(28, 22, 28, 22)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 14
                layoutParams = lp
            }
            val sizeLabel = if (group.category == com.shivamnotmee.ks.core.JunkCategory.EMPTY_FOLDERS) {
                "${group.files.size} empty folders"
            } else {
                "${group.files.size} items · ${FormatUtils.formatBytes(group.totalBytes)}"
            }
            val cb = CheckBox(this).apply {
                isChecked = group.selected
                text = "${group.category.label}\n$sizeLabel"
                setTextColor(palette.textPrimary)
                textSize = 13f
                setOnCheckedChangeListener { _, checked -> group.selected = checked }
            }
            row.addView(cb)
            binding.junkContainer.addView(row)
        }
    }

    private fun cleanSelected() {
        if (isBusy) return
        val groupsSnapshot = currentGroups
        val ksApp = application as KsApplication
        val appCtx = applicationContext

        isBusy = true
        binding.btnCleanNow.isEnabled = false
        binding.btnScanJunk.isEnabled = false

        bgExecutor.execute {
            val ownFreed = ksApp.purgeOwnDiskCache()
            if (groupsSnapshot.isEmpty()) {
                if (ownFreed > 0L) {
                    prefs.totalBytesCleaned += ownFreed
                }
                val health = AppCacheInspector.getDeviceHealth(appCtx)
                val totalCleaned = prefs.totalBytesCleaned
                runOnUiThread {
                    isBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.btnCleanNow.isEnabled = true
                    binding.btnScanJunk.isEnabled = true
                    applyDeviceHealthUi(health, ownFreed, totalCleaned)
                    Toast.makeText(
                        this,
                        "KS internal cache purged (${FormatUtils.formatBytes(ownFreed)}).",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@execute
            }

            val (count, bytes) = TempFileScanner.deleteSelectedGroups(groupsSnapshot)
            val totalFreed = bytes + ownFreed
            prefs.totalBytesCleaned += totalFreed
            prefs.lastCleanTimestamp = System.currentTimeMillis()
            ksApp.trimMemoryRelief()
            val health = AppCacheInspector.getDeviceHealth(appCtx)
            val totalCleaned = prefs.totalBytesCleaned

            runOnUiThread {
                isBusy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnCleanNow.isEnabled = true
                binding.btnScanJunk.isEnabled = true
                currentGroups = emptyList()
                binding.junkContainer.removeAllViews()
                binding.tvScanStatus.text =
                    "Cleaned $count items and freed ${FormatUtils.formatBytes(totalFreed)}!"
                applyDeviceHealthUi(health, ownFreed, totalCleaned)
            }
        }
    }

    private fun runMemoryRelief() {
        if (isBusy) return
        isBusy = true
        binding.btnMemoryRelief.isEnabled = false
        val ksApp = application as KsApplication
        val appCtx = applicationContext

        bgExecutor.execute {
            val before = AppCacheInspector.getDeviceHealth(appCtx)
            val diskFreed = ksApp.trimMemoryRelief()
            if (diskFreed > 0L) {
                prefs.totalBytesCleaned += diskFreed
            }
            val after = AppCacheInspector.getDeviceHealth(appCtx)
            val totalCleaned = prefs.totalBytesCleaned
            val ramDelta = (after.availableRamBytes - before.availableRamBytes).coerceAtLeast(0L)

            runOnUiThread {
                isBusy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnMemoryRelief.isEnabled = true
                applyDeviceHealthUi(after, diskFreed, totalCleaned)
                val msg = if (ramDelta > 0L) {
                    "Memory Relief: +${FormatUtils.formatBytes(ramDelta)} RAM free · KS Cache 0 B"
                } else {
                    "Memory Relief complete · KS Cache 0 B · ${FormatUtils.formatBytes(after.availableRamBytes)} RAM free"
                }
                binding.tvScanStatus.text = msg
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshAppCaches() {
        val appCtx = applicationContext
        bgExecutor.execute {
            val hasUsage = AppCacheInspector.hasUsageStatsPermission(appCtx)
            if (!hasUsage) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.btnGrantUsageOrAutoClean.text = "Grant Usage Access"
                    binding.tvAppCacheSummary.text =
                        "Grant Usage Access to inspect per-app cache sizes and run 1-tap Auto-Clear."
                    binding.appCacheContainer.removeAllViews()
                }
                return@execute
            }

            val list = AppCacheInspector.queryTopCachedApps(appCtx, limit = 15)
            val accRunning = KsGestureAccessibilityService.isRunning()
            val totalAppCache = list.sumOf { it.cacheBytes }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.btnGrantUsageOrAutoClean.text =
                    if (accRunning) "Auto-Clear Top Caches" else "Enable Accessibility"
                cachedApps = list
                binding.appCacheContainer.removeAllViews()
                val palette = com.shivamnotmee.ks.core.KsTheme.getPalette(this)
                if (list.isEmpty()) {
                    binding.tvAppCacheSummary.text = "No large app caches (>64 KB) found."
                    val tv = TextView(this).apply {
                        text = "All inspected apps look clean."
                        setTextColor(palette.textSecondary)
                        textSize = 13f
                    }
                    binding.appCacheContainer.addView(tv)
                    return@runOnUiThread
                }
                binding.tvAppCacheSummary.text =
                    "Top ${list.size} cached apps (${FormatUtils.formatBytes(totalAppCache)}) · Tap an app or Auto-Clear."
                for (entry in list) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(8, 16, 8, 16)
                        setOnClickListener { openAppSettings(entry.packageName) }
                    }
                    val tvName = TextView(this).apply {
                        text = entry.label
                        setTextColor(palette.textPrimary)
                        textSize = 14f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val tvSize = TextView(this).apply {
                        text = "${FormatUtils.formatBytes(entry.cacheBytes)}  ›"
                        setTextColor(palette.accentColor)
                        textSize = 13f
                    }
                    row.addView(tvName)
                    row.addView(tvSize)
                    binding.appCacheContainer.addView(row)
                }
            }
        }
    }

    private fun onUsageOrAutoCleanClicked() {
        if (!AppCacheInspector.hasUsageStatsPermission(this)) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            return
        }
        if (!KsGestureAccessibilityService.isRunning()) {
            Toast.makeText(this, "Enable KS Accessibility first to use 1-tap auto-clear.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (cachedApps.isEmpty()) {
            Toast.makeText(this, "No cached apps to clean right now.", Toast.LENGTH_SHORT).show()
            return
        }
        val queue = cachedApps.take(5).map { it.packageName }
        KsGestureAccessibilityService.startCacheClearQueue(this, queue)
        Toast.makeText(this, "Running assisted cache clear for top ${queue.size} apps…", Toast.LENGTH_SHORT).show()
    }

    private fun openAppSettings(pkg: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            startActivity(intent)
        } catch (_: Exception) {
        }
    }
}
