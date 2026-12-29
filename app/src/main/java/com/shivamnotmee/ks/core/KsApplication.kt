package com.shivamnotmee.ks.core

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.LruCache
import java.io.File

/**
 * KS Application enforcing a strict cache-free, low-RAM footprint for 2 GB RAM devices (Vivo 1820).
 * Keeps zero persistent disk cache and bounds in-memory icon bitmaps cleanly.
 */
class KsApplication : Application() {

    lateinit var iconCache: LruCache<String, Bitmap>
        private set

    override fun onCreate() {
        super.onCreate()
        // Cap in-memory icon cache to ~4 MB on 2 GB RAM phones (max 1/32 of heap)
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 32).coerceIn(1024, 6144)
        iconCache = object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                return (value.byteCount / 1024).coerceAtLeast(1)
            }
        }
        purgeOwnDiskCache()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> {
                iconCache.evictAll()
                purgeOwnDiskCache()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                iconCache.trimToSize(iconCache.maxSize() / 2)
                purgeOwnDiskCache()
            }
        }
    }

    /**
     * Ensures KS itself leaves virtually 0 B of temporary/cache files on disk.
     */
    fun purgeOwnDiskCache(): Long {
        var freed = 0L
        freed += deleteChildren(cacheDir)
        externalCacheDir?.let { freed += deleteChildren(it) }
        return freed
    }

    private fun deleteChildren(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var bytes = 0L
        dir.listFiles()?.forEach { child ->
            bytes += deleteRecursivelyCount(child)
        }
        return bytes
    }

    private fun deleteRecursivelyCount(file: File): Long {
        var bytes = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { bytes += deleteRecursivelyCount(it) }
        } else {
            bytes += file.length()
        }
        file.delete()
        return bytes
    }
}
