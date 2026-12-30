package com.shivamnotmee.ks.core

import java.util.Locale

enum class JunkCategory(val label: String, val defaultSelected: Boolean) {
    TEMP_LOGS("Temp & Log Files (.tmp, .log, .bak)", true),
    THUMBNAILS("Thumbnail Caches (.thumbnails)", true),
    APP_TEMP_DIRS("Shared App Temp Folders", true),
    EMPTY_FOLDERS("Empty Residual Folders", true),
    OLD_APKS("Downloaded .apk Installers", false)
}

object FormatUtils {

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    /**
     * Classifies a file path/name as safe-to-clean junk without touching user media or documents.
     */
    fun classifyJunkFile(name: String, pathLower: String, sizeBytes: Long): JunkCategory? {
        val lower = name.lowercase(Locale.US)
        if (pathLower.contains("/android/obb") ||
            pathLower.contains("/android/data/com.shivamnotmee.ks") ||
            pathLower.contains("/dcim/camera")
        ) {
            return null
        }
        if (pathLower.contains("/.thumbnails/")) {
            return JunkCategory.THUMBNAILS
        }
        val isUserCriticalRoot = pathLower.contains("/dcim/") ||
            pathLower.contains("/pictures/") ||
            pathLower.contains("/movies/") ||
            pathLower.contains("/music/") ||
            pathLower.contains("/documents/") ||
            pathLower.contains("/download/")
        if (lower.endsWith(".tmp") ||
            lower.endsWith(".temp") ||
            lower.endsWith(".chk") ||
            lower.endsWith(".dmp") ||
            lower == "thumbs.db" ||
            lower == ".ds_store" ||
            ((lower.endsWith(".log") || lower.endsWith(".bak")) &&
                (!isUserCriticalRoot || pathLower.contains("/download/")))
        ) {
            return JunkCategory.TEMP_LOGS
        }
        if (!isUserCriticalRoot &&
            (pathLower.contains("/cache/") || pathLower.contains("/temp/") || pathLower.contains("/logs/"))
        ) {
            return JunkCategory.APP_TEMP_DIRS
        }
        if (lower.endsWith(".apk") && pathLower.contains("/download/") && sizeBytes > 0L) {
            return JunkCategory.OLD_APKS
        }
        return null
    }

    fun categorizePackage(packageName: String, appLabel: String): String {
        val s = "${packageName.lowercase(Locale.US)} ${appLabel.lowercase(Locale.US)}"
        return when {
            s.contains("whatsapp") || s.contains("telegram") || s.contains("instagram") ||
                s.contains("facebook") || s.contains("snapchat") || s.contains("twitter") ||
                s.contains("discord") || s.contains("messages") || s.contains("dialer") ||
                s.contains("contacts") -> "Social"
            s.contains("youtube") || s.contains("music") || s.contains("spotify") ||
                s.contains("video") || s.contains("mxtech") || s.contains("vlc") ||
                s.contains("netflix") || s.contains("gallery") || s.contains("camera") -> "Media"
            s.contains("game") || s.contains("pubg") || s.contains("freefire") ||
                s.contains("roblox") || s.contains("minecraft") || s.contains("chess") -> "Games"
            s.contains("chrome") || s.contains("browser") || s.contains("pdf") ||
                s.contains("docs") || s.contains("notes") || s.contains("gmail") ||
                s.contains("drive") || s.contains("office") || s.contains("ks") -> "Productivity"
            else -> "Utilities"
        }
    }
}
