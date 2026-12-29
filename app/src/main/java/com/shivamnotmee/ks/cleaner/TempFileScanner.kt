package com.shivamnotmee.ks.cleaner

import android.os.Environment
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.JunkCategory
import java.io.File
import java.nio.file.Files
import java.util.Locale

data class JunkGroup(
    val category: JunkCategory,
    val files: List<File>,
    val totalBytes: Long,
    var selected: Boolean = category.defaultSelected
)

data class ScanReport(
    val groups: List<JunkGroup>,
    val totalScannedFiles: Int,
    val ownCacheBytes: Long
)

object TempFileScanner {

    private const val MAX_SCAN_DEPTH = 8

    private val protectedSuffixes = arrayOf(
        "/android",
        "/android/data",
        "/android/obb",
        "/dcim",
        "/dcim/camera",
        "/download",
        "/documents",
        "/pictures",
        "/music",
        "/movies",
        "/alarms",
        "/notifications",
        "/ringtones",
        "/podcasts",
        "/audiobooks"
    )

    fun scanSharedStorage(ownCacheBytes: Long): ScanReport {
        val root = Environment.getExternalStorageDirectory()
        val buckets = JunkCategory.entries.associateWith { mutableListOf<File>() }
        val sizes = JunkCategory.entries.associateWith { 0L }.toMutableMap()
        val scannedCount = IntArray(1)

        if (root != null && root.exists() && root.canRead()) {
            scanPostOrder(root, 0, root, buckets, sizes, scannedCount)
        }

        // Ensure empty folders are ordered deepest-first for safe bottom-up deletion
        buckets[JunkCategory.EMPTY_FOLDERS]?.sortByDescending { it.absolutePath.length }

        val groups = JunkCategory.entries.mapNotNull { cat ->
            val list = buckets[cat].orEmpty()
            if (list.isEmpty()) null else JunkGroup(cat, list, sizes[cat] ?: 0L)
        }
        return ScanReport(groups, scannedCount[0], ownCacheBytes)
    }

    /**
     * Returns true if [dir] contains zero files and all its subdirectories are also empty.
     */
    private fun scanPostOrder(
        dir: File,
        depth: Int,
        root: File,
        buckets: Map<JunkCategory, MutableList<File>>,
        sizes: MutableMap<JunkCategory, Long>,
        scannedCount: IntArray
    ): Boolean {
        if (depth > MAX_SCAN_DEPTH) return false
        if (isSymbolicLinkSafe(dir)) return false
        val children = dir.listFiles() ?: return false

        var dirEffectivelyEmpty = true
        for (child in children) {
            scannedCount[0]++
            if (isSymbolicLinkSafe(child)) {
                dirEffectivelyEmpty = false
                continue
            }
            val pathLower = child.absolutePath.lowercase(Locale.US)
            if (child.isDirectory) {
                if (pathLower.endsWith("/android/obb")) {
                    dirEffectivelyEmpty = false
                    continue
                }
                val childEmpty = scanPostOrder(child, depth + 1, root, buckets, sizes, scannedCount)
                if (!childEmpty) {
                    dirEffectivelyEmpty = false
                }
            } else {
                dirEffectivelyEmpty = false
                val size = child.length()
                val cat = FormatUtils.classifyJunkFile(child.name, pathLower, size)
                if (cat != null) {
                    buckets[cat]?.add(child)
                    sizes[cat] = (sizes[cat] ?: 0L) + size
                }
            }
        }

        if (dirEffectivelyEmpty && depth >= 1 && !isProtectedDirectory(dir, root)) {
            buckets[JunkCategory.EMPTY_FOLDERS]?.add(dir)
            return true
        }
        return false
    }

    fun deleteSelectedGroups(groups: List<JunkGroup>): Pair<Int, Long> {
        var deletedItems = 0
        var freedBytes = 0L
        val root = Environment.getExternalStorageDirectory()
        val candidateEmptyParents = HashSet<File>()
        val emptyFoldersSelected = groups.any { it.category == JunkCategory.EMPTY_FOLDERS && it.selected }

        // Pass 1: Delete all selected files first
        for (group in groups) {
            if (!group.selected || group.category == JunkCategory.EMPTY_FOLDERS) continue
            for (file in group.files) {
                val len = if (file.isFile) file.length() else 0L
                val parent = file.parentFile
                if (file.delete()) {
                    deletedItems++
                    freedBytes += len
                    if (parent != null) {
                        candidateEmptyParents.add(parent)
                    }
                }
            }
        }

        // Pass 2: Delete selected empty directories bottom-up (deepest paths first)
        for (group in groups) {
            if (!group.selected || group.category != JunkCategory.EMPTY_FOLDERS) continue
            val sortedDirs = group.files.sortedByDescending { it.absolutePath.length }
            for (dir in sortedDirs) {
                if (dir.exists() && dir.isDirectory && !isProtectedDirectory(dir, root)) {
                    val parent = dir.parentFile
                    if (dir.delete()) {
                        deletedItems++
                        if (parent != null) {
                            candidateEmptyParents.add(parent)
                        }
                    }
                }
            }
        }

        // Pass 3: Bottom-up multi-pass prune of parent folders that became empty
        var pass = 0
        while (candidateEmptyParents.isNotEmpty() && pass < MAX_SCAN_DEPTH) {
            pass++
            val snapshot = candidateEmptyParents.sortedByDescending { it.absolutePath.length }
            candidateEmptyParents.clear()
            var anyDeleted = false
            for (dir in snapshot) {
                if (!dir.exists() || !dir.isDirectory || isProtectedDirectory(dir, root)) continue
                val pathLower = dir.absolutePath.lowercase(Locale.US)
                val isTempSubdir = pathLower.contains("/.thumbnails") ||
                    pathLower.contains("/cache") ||
                    pathLower.contains("/temp") ||
                    pathLower.contains("/logs")
                if (!emptyFoldersSelected && !isTempSubdir) continue
                val remaining = dir.listFiles()
                if (remaining != null && remaining.isEmpty()) {
                    val parent = dir.parentFile
                    if (dir.delete()) {
                        deletedItems++
                        anyDeleted = true
                        if (parent != null) {
                            candidateEmptyParents.add(parent)
                        }
                    }
                }
            }
            if (!anyDeleted) break
        }

        return deletedItems to freedBytes
    }

    private fun isProtectedDirectory(dir: File, root: File?): Boolean {
        if (root != null && dir.absolutePath == root.absolutePath) return true
        val lower = dir.absolutePath.lowercase(Locale.US).trimEnd('/')
        for (suffix in protectedSuffixes) {
            if (lower.endsWith(suffix)) return true
        }
        return false
    }

    private fun isSymbolicLinkSafe(file: File): Boolean {
        return try {
            Files.isSymbolicLink(file.toPath())
        } catch (_: Exception) {
            false
        }
    }
}
