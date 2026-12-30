package com.shivamnotmee.ks.cleaner

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import java.util.UUID

data class DeviceHealthSnapshot(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val totalStorageBytes: Long,
    val freeStorageBytes: Long
)

data class AppCacheEntry(
    val packageName: String,
    val label: String,
    val cacheBytes: Long,
    val dataBytes: Long
)

object AppCacheInspector {

    fun getDeviceHealth(context: Context): DeviceHealthSnapshot {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        var totalStorage = 0L
        var freeStorage = 0L
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            totalStorage = stat.blockCountLong * stat.blockSizeLong
            freeStorage = stat.availableBlocksLong * stat.blockSizeLong
        } catch (_: Exception) {
        }
        return DeviceHealthSnapshot(
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            totalStorageBytes = totalStorage,
            freeStorageBytes = freeStorage
        )
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appCtx = context.applicationContext
        val appOps = appCtx.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appCtx.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appCtx.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun queryTopCachedApps(context: Context, limit: Int = 25): List<AppCacheEntry> {
        val appCtx = context.applicationContext
        if (!hasUsageStatsPermission(appCtx)) return emptyList()
        val pm = appCtx.packageManager
        val statsManager = appCtx.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
            ?: return emptyList()
        val storageUuid: UUID = StorageManager.UUID_DEFAULT
        val userHandle = Process.myUserHandle()
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
        val result = ArrayList<AppCacheEntry>()

        for (app in apps) {
            if ((app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            ) {
                continue
            }
            try {
                val stats = statsManager.queryStatsForPackage(storageUuid, app.packageName, userHandle)
                if (stats.cacheBytes > 64 * 1024L) {
                    val label = pm.getApplicationLabel(app).toString()
                    result.add(
                        AppCacheEntry(
                            packageName = app.packageName,
                            label = label,
                            cacheBytes = stats.cacheBytes,
                            dataBytes = stats.dataBytes
                        )
                    )
                }
            } catch (_: Exception) {
                // Skip packages inaccessible to StorageStatsManager
            }
        }
        return result.sortedByDescending { it.cacheBytes }.take(limit)
    }
}
