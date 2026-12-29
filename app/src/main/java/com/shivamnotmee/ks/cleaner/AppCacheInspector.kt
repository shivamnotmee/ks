package com.shivamnotmee.ks.cleaner

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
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
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val stat = StatFs(Environment.getDataDirectory().path)
        val totalStorage = stat.blockCountLong * stat.blockSizeLong
        val freeStorage = stat.availableBlocksLong * stat.blockSizeLong
        return DeviceHealthSnapshot(
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            totalStorageBytes = totalStorage,
            freeStorageBytes = freeStorage
        )
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun queryTopCachedApps(context: Context, limit: Int = 25): List<AppCacheEntry> {
        if (!hasUsageStatsPermission(context)) return emptyList()
        val pm = context.packageManager
        val statsManager = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val storageUuid: UUID = StorageManager.UUID_DEFAULT
        val userHandle = Process.myUserHandle()
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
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
