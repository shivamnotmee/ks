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
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.databinding.ActivityCleanerBinding
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import kotlin.concurrent.thread

class CleanerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCleanerBinding
    private lateinit var prefs: KsPrefs
    private var currentGroups: List<JunkGroup> = emptyList()
    private var cachedApps: List<AppCacheEntry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCleanerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = KsPrefs(this)

        binding.btnBackCleaner.setOnClickListener { finish() }
        binding.btnScanJunk.setOnClickListener { ensureStorageAndScan() }
        binding.btnCleanNow.setOnClickListener { cleanSelected() }
        binding.btnGrantUsageOrAutoClean.setOnClickListener { onUsageOrAutoCleanClicked() }

        refreshDeviceHealth()
    }

    override fun onResume() {
        super.onResume()
        refreshDeviceHealth()
        refreshAppCaches()
    }

    private fun refreshDeviceHealth() {
        val h = AppCacheInspector.getDeviceHealth(this)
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
            "Total freed with KS: ${FormatUtils.formatBytes(prefs.totalBytesCleaned)}"
        val ownFreed = (application as KsApplication).purgeOwnDiskCache()
        binding.tvSelfCacheBadge.text = if (ownFreed == 0L) "KS Cache: 0 B" else "Purged ${FormatUtils.formatBytes(ownFreed)}"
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

        binding.tvScanStatus.text = "Scanning temporary files safely…"
        binding.btnScanJunk.isEnabled = false
        thread {
            val ownFreed = (application as KsApplication).purgeOwnDiskCache()
            val report = TempFileScanner.scanSharedStorage(ownFreed)
            runOnUiThread {
                binding.btnScanJunk.isEnabled = true
                currentGroups = report.groups
                renderJunkGroups()
                val totalJunk = report.groups.sumOf { it.totalBytes }
                val totalCount = report.groups.sumOf { it.files.size }
                binding.tvScanStatus.text = if (totalCount == 0) {
                    "Scanned ${report.totalScannedFiles} items — storage is already clean!"
                } else {
                    "Found $totalCount temporary items (${FormatUtils.formatBytes(totalJunk)}) across ${report.totalScannedFiles} scanned entries."
                }
                refreshDeviceHealth()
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
        binding.junkContainer.removeAllViews()
        for (group in currentGroups) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(com.shivamnotmee.ks.R.drawable.glass_card_bg)
                setPadding(28, 22, 28, 22)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = 14
                layoutParams = lp
            }
            val cb = CheckBox(this).apply {
                isChecked = group.selected
                text = "${group.category.label}\n${group.files.size} items · ${FormatUtils.formatBytes(group.totalBytes)}"
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 13f
                setOnCheckedChangeListener { _, checked -> group.selected = checked }
            }
            row.addView(cb)
            binding.junkContainer.addView(row)
        }
    }

    private fun cleanSelected() {
        val ownFreed = (application as KsApplication).purgeOwnDiskCache()
        if (currentGroups.isEmpty()) {
            prefs.totalBytesCleaned += ownFreed
            refreshDeviceHealth()
            Toast.makeText(this, "KS internal cache purged (${FormatUtils.formatBytes(ownFreed)}).", Toast.LENGTH_SHORT).show()
            return
        }
        binding.btnCleanNow.isEnabled = false
        thread {
            val (count, bytes) = TempFileScanner.deleteSelectedGroups(currentGroups)
            val totalFreed = bytes + ownFreed
            prefs.totalBytesCleaned += totalFreed
            prefs.lastCleanTimestamp = System.currentTimeMillis()
            System.gc()
            runOnUiThread {
                binding.btnCleanNow.isEnabled = true
                currentGroups = emptyList()
                binding.junkContainer.removeAllViews()
                binding.tvScanStatus.text =
                    "Cleaned $count items and freed ${FormatUtils.formatBytes(totalFreed)}!"
                refreshDeviceHealth()
            }
        }
    }

    private fun refreshAppCaches() {
        val hasUsage = AppCacheInspector.hasUsageStatsPermission(this)
        if (!hasUsage) {
            binding.btnGrantUsageOrAutoClean.text = "Grant Usage Access"
            binding.appCacheContainer.removeAllViews()
            return
        }
        binding.btnGrantUsageOrAutoClean.text =
            if (KsGestureAccessibilityService.isRunning()) "Auto-Clear Top Caches" else "Enable Accessibility"

        thread {
            val list = AppCacheInspector.queryTopCachedApps(this, limit = 15)
            runOnUiThread {
                cachedApps = list
                binding.appCacheContainer.removeAllViews()
                if (list.isEmpty()) {
                    val tv = TextView(this).apply {
                        text = "No large app caches (>64 KB) found."
                        setTextColor(0xB3EBEBF5.toInt())
                        textSize = 13f
                    }
                    binding.appCacheContainer.addView(tv)
                    return@runOnUiThread
                }
                for (entry in list) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(8, 16, 8, 16)
                        setOnClickListener { openAppSettings(entry.packageName) }
                    }
                    val tvName = TextView(this).apply {
                        text = entry.label
                        setTextColor(0xFFFFFFFF.toInt())
                        textSize = 14f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val tvSize = TextView(this).apply {
                        text = "${FormatUtils.formatBytes(entry.cacheBytes)}  ›"
                        setTextColor(0xFF0A84FF.toInt())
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
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        startActivity(intent)
    }
}
