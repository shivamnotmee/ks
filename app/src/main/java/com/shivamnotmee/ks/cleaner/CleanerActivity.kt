package com.shivamnotmee.ks.cleaner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.CompoundButtonCompat
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.JunkCategory
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.databinding.ActivityCleanerBinding
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

@SuppressLint("SetTextI18n")
class CleanerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCleanerBinding
    private lateinit var prefs: KsPrefs
    private var currentGroups: List<JunkGroup> = emptyList()
    private var cachedApps: List<AppCacheEntry> = emptyList()
    private val bgExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var isBusy = false
    private var pendingScanAfterPermission = false

    private val manageAllFilesLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (!pendingScanAfterPermission) return@registerForActivityResult
            pendingScanAfterPermission = false
            if (hasStoragePermission()) {
                ensureStorageAndScan()
            } else {
                binding.tvScanStatus.text = "All-files access was not granted; shared storage scan skipped."
                Toast.makeText(this, "Grant All Files Access to scan shared junk.", Toast.LENGTH_SHORT).show()
            }
        }

    private val legacyStoragePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (!pendingScanAfterPermission) return@registerForActivityResult
            pendingScanAfterPermission = false
            val granted = results[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true || hasStoragePermission()
            if (granted) {
                ensureStorageAndScan()
            } else {
                binding.tvScanStatus.text = "Storage permission denied — enable Storage in App Settings."
                Toast.makeText(this, "Storage permission is required to scan temp files.", Toast.LENGTH_SHORT).show()
            }
        }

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

        applyTheme()
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
        refreshDeviceHealth()
        refreshAppCaches()
        if (pendingScanAfterPermission && hasStoragePermission()) {
            pendingScanAfterPermission = false
            ensureStorageAndScan()
        }
    }

    private fun applyTheme() {
        val palette = KsTheme.getPalette(this)
        KsTheme.applyWindowChrome(this, palette, solidBackground = true)
        binding.root.setBackgroundColor(palette.backgroundColor)

        KsTheme.stylePill(binding.btnBackCleaner, palette)
        binding.btnBackCleaner.setTextColor(palette.accentColor)
        binding.tvCleanerTitle.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.tvSelfCacheBadge, palette)
        binding.tvSelfCacheBadge.setTextColor(palette.positiveColor)

        KsTheme.styleGlassCard(binding.cardDeviceHealth, palette)
        binding.tvStorageSummary.setTextColor(palette.textPrimary)
        binding.pbStorage.progressTintList = ColorStateList.valueOf(palette.accentColor)
        binding.pbStorage.progressBackgroundTintList = ColorStateList.valueOf(palette.strokeColor)
        binding.tvRamSummary.setTextColor(palette.textPrimary)
        binding.pbRam.progressTintList = ColorStateList.valueOf(palette.positiveColor)
        binding.pbRam.progressBackgroundTintList = ColorStateList.valueOf(palette.strokeColor)
        binding.tvLifetimeCleaned.setTextColor(palette.textSecondary)

        KsTheme.stylePill(binding.btnScanJunk, palette)
        binding.btnScanJunk.setTextColor(palette.accentColor)
        KsTheme.stylePill(binding.btnCleanNow, palette)
        binding.btnCleanNow.setTextColor(palette.positiveColor)
        KsTheme.stylePill(binding.btnMemoryRelief, palette)
        binding.btnMemoryRelief.setTextColor(palette.accentColor)
        binding.tvScanStatus.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.cardAppCache, palette)
        binding.tvAppCacheHeader.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnGrantUsageOrAutoClean, palette)
        binding.btnGrantUsageOrAutoClean.setTextColor(palette.accentColor)
        binding.tvAppCacheSummary.setTextColor(palette.textSecondary)

        if (currentGroups.isNotEmpty()) {
            renderJunkGroups()
        }
    }

    override fun onDestroy() {
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun runBg(task: () -> Unit): Boolean {
        if (isFinishing || isDestroyed || bgExecutor.isShutdown || bgExecutor.isTerminated) {
            return false
        }
        return try {
            bgExecutor.execute(task)
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    private fun refreshDeviceHealth() {
        val appCtx = applicationContext
        val ksApp = application as KsApplication
        runBg {
            try {
                val ownFreed = ksApp.purgeOwnDiskCache()
                val h = AppCacheInspector.getDeviceHealth(appCtx)
                val totalCleaned = prefs.totalBytesCleaned
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    applyDeviceHealthUi(h, ownFreed, totalCleaned)
                }
            } catch (_: Throwable) {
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
            pendingScanAfterPermission = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    manageAllFilesLauncher.launch(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Exception) {
                    try {
                        manageAllFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    } catch (_: Exception) {
                        pendingScanAfterPermission = false
                        Toast.makeText(this, "Cannot open All Files Access settings on this device.", Toast.LENGTH_LONG).show()
                    }
                }
            } else {
                legacyStoragePermissionLauncher.launch(
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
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

        val queued = runBg {
            try {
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
            } catch (t: Throwable) {
                runOnUiThread {
                    isBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.btnScanJunk.isEnabled = true
                    binding.btnCleanNow.isEnabled = true
                    binding.tvScanStatus.text = "Scan interrupted: ${t.localizedMessage ?: "error"}"
                }
            }
        }
        if (!queued) {
            isBusy = false
            binding.btnScanJunk.isEnabled = true
            binding.btnCleanNow.isEnabled = true
        }
    }

    private fun renderJunkGroups() {
        val palette = KsTheme.getPalette(this)
        binding.junkContainer.removeAllViews()
        val checkboxTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(palette.accentColor, palette.textSecondary)
        )
        for (group in currentGroups) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                KsTheme.styleGlassCard(this, palette, 20f)
                setPadding(28, 22, 28, 22)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 14
                layoutParams = lp
            }
            val sizeLabel = if (group.category == JunkCategory.EMPTY_FOLDERS) {
                "${group.files.size} empty folders"
            } else {
                "${group.files.size} items · ${FormatUtils.formatBytes(group.totalBytes)}"
            }
            val cb = CheckBox(this).apply {
                isChecked = group.selected
                text = "${group.category.label}\n$sizeLabel"
                setTextColor(palette.textPrimary)
                textSize = 13f
                CompoundButtonCompat.setButtonTintList(this, checkboxTint)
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

        val queued = runBg {
            try {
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
                    return@runBg
                }

                val result = TempFileScanner.deleteSelectedGroups(groupsSnapshot)
                val totalFreed = result.freedBytes + ownFreed
                if (totalFreed > 0L) {
                    prefs.totalBytesCleaned += totalFreed
                }
                if (result.deletedCount > 0 || ownFreed > 0L) {
                    prefs.lastCleanTimestamp = System.currentTimeMillis()
                }
                ksApp.trimMemoryRelief()
                val health = AppCacheInspector.getDeviceHealth(appCtx)
                val totalCleaned = prefs.totalBytesCleaned

                runOnUiThread {
                    isBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.btnCleanNow.isEnabled = true
                    binding.btnScanJunk.isEnabled = true
                    currentGroups = result.remainingGroups
                    renderJunkGroups()
                    binding.tvScanStatus.text = when {
                        result.deletedCount == 0 && result.skippedCount == 0 && ownFreed == 0L && result.remainingGroups.isNotEmpty() ->
                            "No junk categories selected — select items above to clean."
                        result.skippedCount > 0 ->
                            "Cleaned ${result.deletedCount} items (${FormatUtils.formatBytes(totalFreed)}); ${result.skippedCount} skipped/protected."
                        else ->
                            "Cleaned ${result.deletedCount} items and freed ${FormatUtils.formatBytes(totalFreed)}!"
                    }
                    applyDeviceHealthUi(health, ownFreed, totalCleaned)
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    isBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.btnCleanNow.isEnabled = true
                    binding.btnScanJunk.isEnabled = true
                    binding.tvScanStatus.text = "Clean failed: ${t.localizedMessage ?: "error"}"
                }
            }
        }
        if (!queued) {
            isBusy = false
            binding.btnCleanNow.isEnabled = true
            binding.btnScanJunk.isEnabled = true
        }
    }

    private fun runMemoryRelief() {
        if (isBusy) return
        isBusy = true
        binding.btnMemoryRelief.isEnabled = false
        val ksApp = application as KsApplication
        val appCtx = applicationContext

        val queued = runBg {
            try {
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
            } catch (_: Throwable) {
                runOnUiThread {
                    isBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.btnMemoryRelief.isEnabled = true
                }
            }
        }
        if (!queued) {
            isBusy = false
            binding.btnMemoryRelief.isEnabled = true
        }
    }

    private fun refreshAppCaches() {
        val appCtx = applicationContext
        runBg {
            try {
                val hasUsage = AppCacheInspector.hasUsageStatsPermission(appCtx)
                if (!hasUsage) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        binding.btnGrantUsageOrAutoClean.text = "Grant Usage Access"
                        binding.tvAppCacheSummary.text =
                            "Grant Usage Access to inspect per-app cache sizes and run 1-tap Auto-Clear."
                        binding.appCacheContainer.removeAllViews()
                    }
                    return@runBg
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
                    val palette = KsTheme.getPalette(this)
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
            } catch (_: Throwable) {
            }
        }
    }

    private fun onUsageOrAutoCleanClicked() {
        if (!AppCacheInspector.hasUsageStatsPermission(this)) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Usage Access settings unavailable on this device.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (!KsGestureAccessibilityService.isRunning()) {
            Toast.makeText(this, "Enable KS Accessibility first to use 1-tap auto-clear.", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
            }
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
