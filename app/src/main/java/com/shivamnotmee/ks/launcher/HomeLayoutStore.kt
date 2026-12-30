package com.shivamnotmee.ks.launcher

import android.content.Context

/**
 * Lightweight, zero-JSON-bloat Home Screen layout store.
 * Persists custom app order across pages, Dock pins, and hidden-from-home apps.
 */
object HomeLayoutStore {

    private const val PREFS_NAME = "ks_home_layout"
    private const val KEY_PAGES = "pages_v1"
    private const val KEY_HIDDEN = "hidden_v1"
    private const val KEY_DOCK = "dock_v1"
    const val DEFAULT_PAGE_SIZE = 16

    fun appKey(entry: LauncherAppEntry): String =
        "${entry.packageName}/${entry.activityName ?: "main"}"

    fun buildPages(
        allApps: List<LauncherAppEntry>,
        savedPages: List<List<String>>,
        hiddenKeys: Set<String>
    ): MutableList<MutableList<LauncherAppEntry>> {
        val byKey = LinkedHashMap<String, LauncherAppEntry>(allApps.size)
        for (app in allApps) {
            byKey[appKey(app)] = app
        }

        val placed = HashSet<String>()
        val pages = mutableListOf<MutableList<LauncherAppEntry>>()

        for (rawPage in savedPages) {
            val pageList = mutableListOf<LauncherAppEntry>()
            for (k in rawPage) {
                if (hiddenKeys.contains(k) || placed.contains(k)) continue
                val app = byKey[k] ?: continue
                pageList.add(app)
                placed.add(k)
            }
            if (pageList.isNotEmpty()) {
                pages.add(pageList)
            }
        }

        val remaining = allApps.filter {
            val k = appKey(it)
            !hiddenKeys.contains(k) && !placed.contains(k)
        }
        if (remaining.isNotEmpty()) {
            if (pages.isEmpty()) {
                for (chunk in remaining.chunked(DEFAULT_PAGE_SIZE)) {
                    pages.add(chunk.toMutableList())
                }
            } else {
                var idx = 0
                // Fill last existing page up to DEFAULT_PAGE_SIZE, then spill to new pages
                val last = pages.last()
                while (last.size < DEFAULT_PAGE_SIZE && idx < remaining.size) {
                    last.add(remaining[idx++])
                }
                while (idx < remaining.size) {
                    val end = (idx + DEFAULT_PAGE_SIZE).coerceAtMost(remaining.size)
                    pages.add(remaining.subList(idx, end).toMutableList())
                    idx = end
                }
            }
        }
        if (pages.isEmpty()) {
            pages.add(mutableListOf())
        }
        return pages
    }

    fun moveAppInPages(
        pages: MutableList<MutableList<LauncherAppEntry>>,
        fromPage: Int,
        fromIndex: Int,
        toPage: Int,
        toIndex: Int
    ): Boolean {
        if (fromPage !in pages.indices || toPage !in pages.indices) return false
        val src = pages[fromPage]
        if (fromIndex !in src.indices) return false
        val item = src.removeAt(fromIndex)
        val dst = pages[toPage]
        val insertAt = toIndex.coerceIn(0, dst.size)
        dst.add(insertAt, item)
        return true
    }

    fun swapApps(
        pages: MutableList<MutableList<LauncherAppEntry>>,
        pageA: Int,
        idxA: Int,
        pageB: Int,
        idxB: Int
    ): Boolean {
        if (pageA !in pages.indices || pageB !in pages.indices) return false
        val listA = pages[pageA]
        val listB = pages[pageB]
        if (idxA !in listA.indices || idxB !in listB.indices) return false
        val temp = listA[idxA]
        listA[idxA] = listB[idxB]
        listB[idxB] = temp
        return true
    }

    fun loadSavedPageKeys(context: Context): List<List<String>> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PAGES, "")
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val items = line.split("|").filter { it.isNotBlank() }
            if (items.isEmpty()) null else items
        }
    }

    fun savePages(context: Context, pages: List<List<LauncherAppEntry>>) {
        val serialized = pages.joinToString("\n") { page ->
            page.joinToString("|") { appKey(it) }
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PAGES, serialized)
            .apply()
    }

    fun loadHiddenKeys(context: Context): MutableSet<String> {
        val set = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_HIDDEN, emptySet())
            .orEmpty()
        return set.toMutableSet()
    }

    fun saveHiddenKeys(context: Context, hidden: Set<String>) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_HIDDEN, hidden.toSet())
            .apply()
    }

    fun loadDockKeys(context: Context): MutableList<String> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DOCK, "")
            .orEmpty()
        return if (raw.isBlank()) mutableListOf() else raw.split("|").toMutableList()
    }

    fun saveDockKeys(context: Context, keys: List<String>) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DOCK, keys.take(4).joinToString("|"))
            .apply()
    }
}
