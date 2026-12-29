package com.shivamnotmee.ks.cleaner

import android.os.Environment
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.JunkCategory
import java.io.File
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

    fun scanSharedStorage(ownCacheBytes: Long): ScanReport {
        val root = Environment.getExternalStorageDirectory()
        val buckets = JunkCategory.entries.associateWith { mutableListOf<File>() }
        val sizes = JunkCategory.entries.associateWith { 0L }.toMutableMap()
        var scannedCount = 0

        if (root != null && root.exists() && root.canRead()) {
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.add(root to 0)
            while (stack.isNotEmpty()) {
                val (dir, depth) = stack.removeFirst()
                if (depth > 8) continue
                val children = dir.listFiles() ?: continue
                if (children.isEmpty() && depth >= 1) {
                    val pathLower = dir.absolutePath.lowercase(Locale.US)
                    if (!pathLower.endsWith("/android/data") &&
                        !pathLower.endsWith("/android/obb") &&
                        !pathLower.endsWith("/dcim") &&
                        !pathLower.endsWith("/download")
                    ) {
                        buckets[JunkCategory.EMPTY_FOLDERS]?.add(dir)
                    }
                    continue
                }
                for (child in children) {
                    scannedCount++
                    val pathLower = child.absolutePath.lowercase(Locale.US)
                    if (child.isDirectory) {
                        if (pathLower.endsWith("/android/obb")) continue
                        stack.add(child to depth + 1)
                    } else {
                        val size = child.length()
                        val cat = FormatUtils.classifyJunkFile(child.name, pathLower, size)
                        if (cat != null) {
                            buckets[cat]?.add(child)
                            sizes[cat] = (sizes[cat] ?: 0L) + size
                        }
                    }
                }
            }
        }

        val groups = JunkCategory.entries.mapNotNull { cat ->
            val list = buckets[cat].orEmpty()
            if (list.isEmpty()) null else JunkGroup(cat, list, sizes[cat] ?: 0L)
        }
        return ScanReport(groups, scannedCount, ownCacheBytes)
    }

    fun deleteSelectedGroups(groups: List<JunkGroup>): Pair<Int, Long> {
        var deletedFiles = 0
        var freedBytes = 0L
        for (group in groups) {
            if (!group.selected) continue
            for (file in group.files) {
                val len = if (file.isFile) file.length() else 0L
                if (file.delete()) {
                    deletedFiles++
                    freedBytes += len
                }
            }
        }
        return deletedFiles to freedBytes
    }
}
