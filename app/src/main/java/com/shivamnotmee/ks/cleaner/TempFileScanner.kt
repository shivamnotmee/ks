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

data class CleanResult(
    val deletedCount: Int,
    val skippedCount: Int,
    val freedBytes: Long,
    val remainingGroups: List<JunkGroup>
)

object TempFileScanner {

    private const val MAX_SCAN_DEPTH = 8
    private const val KS_ANDROID_DATA_SEGMENT = "/android/data/com.shivamnotmee.ks"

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
                if (isProtectedSubtree(pathLower)) {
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

    fun deleteSelectedGroups(groups: List<JunkGroup>): CleanResult {
        var deletedCount = 0
        var skippedCount = 0
        var freedBytes = 0L
        val root = Environment.getExternalStorageDirectory()
        val candidateEmptyParents = HashSet<File>()
        val emptyFoldersSelected = groups.any { it.category == JunkCategory.EMPTY_FOLDERS && it.selected }
        val deletedPaths = HashSet<String>()

        // Pass 1: Delete all selected files first
        for (group in groups) {
            if (!group.selected || group.category == JunkCategory.EMPTY_FOLDERS) continue
            for (file in group.files) {
                val pathLower = file.absolutePath.lowercase(Locale.US)
                if (isProtectedFilePath(pathLower)) {
                    skippedCount++
                    continue
                }
                if (!file.exists()) {
                    deletedPaths.add(file.absolutePath)
                    continue
                }
                if (isSymbolicLinkSafe(file) || !file.isFile) {
                    skippedCount++
                    continue
                }
                val len = file.length()
                val parent = file.parentFile
                if (file.delete()) {
                    deletedCount++
                    freedBytes += len
                    deletedPaths.add(file.absolutePath)
                    if (parent != null) {
                        candidateEmptyParents.add(parent)
                    }
                } else {
                    skippedCount++
                }
            }
        }

        // Pass 2: Delete selected empty directories bottom-up (deepest paths first)
        for (group in groups) {
            if (!group.selected || group.category != JunkCategory.EMPTY_FOLDERS) continue
            val sortedDirs = group.files.sortedByDescending { it.absolutePath.length }
            for (dir in sortedDirs) {
                if (deletedPaths.contains(dir.absolutePath)) continue
                if (!dir.exists()) {
                    deletedPaths.add(dir.absolutePath)
                    continue
                }
                if (!dir.isDirectory || isSymbolicLinkSafe(dir) || isProtectedDirectory(dir, root)) {
                    skippedCount++
                    continue
                }
                val children = dir.listFiles()
                if (children == null || children.isNotEmpty()) {
                    skippedCount++
                    continue
                }
                val parent = dir.parentFile
                if (dir.delete()) {
                    deletedCount++
                    deletedPaths.add(dir.absolutePath)
                    if (parent != null) {
                        candidateEmptyParents.add(parent)
                    }
                } else {
                    skippedCount++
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
                if (deletedPaths.contains(dir.absolutePath)) continue
                if (!dir.exists() || !dir.isDirectory || isSymbolicLinkSafe(dir) || isProtectedDirectory(dir, root)) {
                    continue
                }
                if (!emptyFoldersSelected && !isTempSubdir(dir)) continue
                val remaining = dir.listFiles()
                if (remaining != null && remaining.isEmpty()) {
                    val parent = dir.parentFile
                    if (dir.delete()) {
                        deletedCount++
                        deletedPaths.add(dir.absolutePath)
                        anyDeleted = true
                        if (parent != null) {
                            candidateEmptyParents.add(parent)
                        }
                    }
                }
            }
            if (!anyDeleted) break
        }

        // Rebuild remaining groups accurately so unselected or failed items are never stale
        val remainingGroups = ArrayList<JunkGroup>(groups.size)
        for (group in groups) {
            val keptFiles = group.files.filter { file ->
                !deletedPaths.contains(file.absolutePath) && file.exists()
            }
            if (keptFiles.isNotEmpty()) {
                val keptBytes = if (group.category == JunkCategory.EMPTY_FOLDERS) {
                    0L
                } else {
                    keptFiles.sumOf { if (it.isFile) it.length() else 0L }
                }
                remainingGroups.add(
                    JunkGroup(
                        category = group.category,
                        files = keptFiles,
                        totalBytes = keptBytes,
                        selected = group.selected
                    )
                )
            }
        }

        return CleanResult(
            deletedCount = deletedCount,
            skippedCount = skippedCount,
            freedBytes = freedBytes,
            remainingGroups = remainingGroups
        )
    }

    private fun isProtectedSubtree(pathLower: String): Boolean {
        val trimmed = pathLower.trimEnd('/')
        return trimmed.endsWith("/android/obb") ||
            trimmed.endsWith(KS_ANDROID_DATA_SEGMENT) ||
            trimmed.contains("$KS_ANDROID_DATA_SEGMENT/")
    }

    private fun isProtectedFilePath(pathLower: String): Boolean {
        return pathLower.contains("/android/obb") ||
            pathLower.contains(KS_ANDROID_DATA_SEGMENT) ||
            pathLower.contains("/dcim/camera")
    }

    private fun isTempSubdir(dir: File): Boolean {
        val nameLower = dir.name.lowercase(Locale.US)
        val pathLower = dir.absolutePath.lowercase(Locale.US)
        if (pathLower.contains(KS_ANDROID_DATA_SEGMENT) || pathLower.contains("/android/obb")) {
            return false
        }
        if (nameLower == ".thumbnails") return true
        val inUserRoot = pathLower.contains("/dcim/") ||
            pathLower.contains("/pictures/") ||
            pathLower.contains("/movies/") ||
            pathLower.contains("/music/") ||
            pathLower.contains("/documents/") ||
            pathLower.contains("/download/")
        if (inUserRoot) return false
        return nameLower == "cache" ||
            nameLower == "temp" ||
            nameLower == "logs" ||
            pathLower.contains("/.thumbnails/") ||
            pathLower.contains("/cache/") ||
            pathLower.contains("/temp/") ||
            pathLower.contains("/logs/")
    }

    private fun isProtectedDirectory(dir: File, root: File?): Boolean {
        val path = dir.absolutePath
        if (root != null && path == root.absolutePath) return true
        val lower = path.lowercase(Locale.US).trimEnd('/')
        if (lower == "/sdcard" || lower == "/storage/emulated/0") return true
        if (lower.contains("/android/obb") || lower.contains(KS_ANDROID_DATA_SEGMENT)) {
            return true
        }
        // Protect top-level user directories inside Pictures/Movies/Music/Documents/DCIM and /Android/data/<pkg>
        val androidDataIdx = lower.indexOf("/android/data/")
        if (androidDataIdx >= 0) {
            val sub = lower.substring(androidDataIdx + "/android/data/".length)
            if (!sub.contains('/')) return true
        }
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
