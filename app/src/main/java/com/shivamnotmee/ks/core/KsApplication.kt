package com.shivamnotmee.ks.core

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.LruCache
import java.io.File
import java.util.concurrent.Executors

/**
 * KS Application enforcing a strict cache-free, low-RAM footprint for 2 GB RAM devices (Vivo 1820).
 * Keeps zero persistent disk cache and bounds in-memory icon bitmaps cleanly.
 */
class KsApplication : Application() {

    lateinit var iconCache: LruCache<String, Bitmap>
        private set

    private val cacheLock = Any()
    private val diskExecutor = Executors.newSingleThreadExecutor()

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
        purgeOwnDiskCacheAsync()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> {
                iconCache.evictAll()
                purgeOwnDiskCacheAsync()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                iconCache.trimToSize((iconCache.maxSize() / 2).coerceAtLeast(1))
                purgeOwnDiskCacheAsync()
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        iconCache.evictAll()
        purgeOwnDiskCacheAsync()
    }

    fun purgeOwnDiskCacheAsync() {
        diskExecutor.execute { purgeOwnDiskCache() }
    }

    /**
     * Releases KS in-memory bitmap cache and deletes any residual KS disk cache.
     * Must be called from a background thread when possible.
     */
    fun trimMemoryRelief(): Long {
        iconCache.evictAll()
        val freed = purgeOwnDiskCache()
        System.gc()
        return freed
    }

    /**
     * Ensures KS itself leaves virtually 0 B of temporary/cache files on disk.
     */
    fun purgeOwnDiskCache(): Long = synchronized(cacheLock) {
        var freed = 0L
        freed += deleteChildren(cacheDir)
        try {
            externalCacheDir?.let { freed += deleteChildren(it) }
        } catch (_: Exception) {
        }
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
