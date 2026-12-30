package com.shivamnotmee.ks.core

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.LruCache
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * KS Application enforcing a strict cache-free, low-RAM footprint for 2 GB RAM devices (Vivo 1820).
 * Keeps zero persistent disk cache and bounds in-memory icon bitmaps cleanly.
 */
class KsApplication : Application() {

    lateinit var iconCache: LruCache<String, Bitmap>
        private set

    private val cacheLock = Any()
    private val diskExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ks-cache-purge").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Cap in-memory icon cache to ~4 MB on 2 GB RAM phones (max 1/32 of heap)
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 32).coerceIn(1024, 6144)
        iconCache = object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                if (value.isRecycled) return 1
                return (value.allocationByteCount / 1024).coerceAtLeast(1)
            }
        }
        purgeOwnDiskCacheAsync()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::iconCache.isInitialized) return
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
        if (::iconCache.isInitialized) {
            iconCache.evictAll()
        }
        purgeOwnDiskCacheAsync()
    }

    override fun onTerminate() {
        if (::iconCache.isInitialized) {
            iconCache.evictAll()
        }
        diskExecutor.shutdownNow()
        super.onTerminate()
    }

    fun purgeOwnDiskCacheAsync() {
        if (diskExecutor.isShutdown) return
        try {
            diskExecutor.execute { purgeOwnDiskCache() }
        } catch (_: RejectedExecutionException) {
        }
    }

    /**
     * Releases KS in-memory bitmap cache and deletes any residual KS disk cache.
     * Must be called from a background thread when possible.
     */
    fun trimMemoryRelief(): Long {
        if (::iconCache.isInitialized) {
            iconCache.evictAll()
        }
        val freed = purgeOwnDiskCache()
        System.gc()
        return freed
    }

    /**
     * Ensures KS itself leaves virtually 0 B of temporary/cache files on disk.
     */
    fun purgeOwnDiskCache(): Long = synchronized(cacheLock) {
        var freed = 0L
        val visited = HashSet<String>()
        cacheDir?.let { dir ->
            if (visited.add(dir.absolutePath)) {
                freed += deleteChildren(dir)
            }
        }
        try {
            externalCacheDir?.let { dir ->
                if (visited.add(dir.absolutePath)) {
                    freed += deleteChildren(dir)
                }
            }
            externalCacheDirs?.forEach { dir ->
                if (dir != null && visited.add(dir.absolutePath)) {
                    freed += deleteChildren(dir)
                }
            }
        } catch (_: Exception) {
        }
        return freed
    }

    private fun deleteChildren(dir: File?): Long {
        if (dir == null || !dir.exists() || isSymlink(dir)) return 0L
        var bytes = 0L
        dir.listFiles()?.forEach { child ->
            bytes += deleteRecursivelyCount(child)
        }
        return bytes
    }

    private fun deleteRecursivelyCount(file: File): Long {
        if (isSymlink(file)) {
            file.delete()
            return 0L
        }
        var bytes = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { bytes += deleteRecursivelyCount(it) }
            file.delete()
        } else {
            val len = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                bytes += len
            }
        }
        return bytes
    }

    private fun isSymlink(file: File): Boolean {
        return try {
            Files.isSymbolicLink(file.toPath())
        } catch (_: Exception) {
            false
        }
    }
}

