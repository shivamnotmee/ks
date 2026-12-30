package com.shivamnotmee.ks.gestures

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale

class KsGestureAccessibilityService : AccessibilityService() {

    private enum class ClickResult {
        CLICKED,
        FOUND_DISABLED,
        NOT_FOUND
    }

    companion object {
        private const val STEP_IDLE = 0
        private const val STEP_FIND_STORAGE = 1
        private const val STEP_FIND_CLEAR_CACHE = 2
        private const val STEP_WAITING_NEXT = 3

        private const val STEP_TIMEOUT_MS = 4_500L
        private const val MAX_QUEUE_DURATION_MS = 35_000L
        private const val MAX_TRAVERSAL_NODES = 600

        @Volatile
        private var instance: KsGestureAccessibilityService? = null
        private val queueLock = Any()
        private val mainHandler = Handler(Looper.getMainLooper())
        private val pendingCacheQueue = ArrayDeque<String>()
        private var activeCacheStep = STEP_IDLE
        private var queueStartElapsedMs = 0L
        private var queueGeneration = 0L

        fun isRunning(): Boolean = instance != null

        fun performHomeAction(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        fun performBackAction(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        fun performRecentsAction(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false

        fun performNotificationsAction(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ?: false

        fun performLockOrPowerAction(): Boolean {
            val svc = instance ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                svc.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } else {
                svc.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            }
        }

        fun startCacheClearQueue(context: Context, packages: List<String>) {
            val appCtx = context.applicationContext ?: context
            val cleanList = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val gen: Long
            synchronized(queueLock) {
                mainHandler.removeCallbacksAndMessages(null)
                queueGeneration++
                gen = queueGeneration
                pendingCacheQueue.clear()
                pendingCacheQueue.addAll(cleanList)
                queueStartElapsedMs = SystemClock.elapsedRealtime()
                activeCacheStep = if (pendingCacheQueue.isEmpty() || instance == null) {
                    STEP_IDLE
                } else {
                    STEP_WAITING_NEXT
                }
            }
            if (cleanList.isEmpty() || instance == null) {
                return
            }
            mainHandler.post {
                openNextQueuedPackage(appCtx, gen)
            }
        }

        private fun openNextQueuedPackage(context: Context, expectedGen: Long) {
            val pkg: String?
            synchronized(queueLock) {
                if (expectedGen != queueGeneration || instance == null) {
                    activeCacheStep = STEP_IDLE
                    pendingCacheQueue.clear()
                    return
                }
                if (SystemClock.elapsedRealtime() - queueStartElapsedMs > MAX_QUEUE_DURATION_MS) {
                    activeCacheStep = STEP_IDLE
                    pendingCacheQueue.clear()
                    return
                }
                pkg = pendingCacheQueue.firstOrNull()
                if (pkg == null) {
                    activeCacheStep = STEP_IDLE
                    return
                }
                activeCacheStep = STEP_FIND_STORAGE
            }

            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            try {
                context.startActivity(intent)
                scheduleStepTimeout(context, expectedGen)
            } catch (_: Exception) {
                synchronized(queueLock) {
                    if (expectedGen != queueGeneration) return
                    pendingCacheQueue.removeFirstOrNull()
                    if (pendingCacheQueue.isEmpty()) {
                        activeCacheStep = STEP_IDLE
                    } else {
                        activeCacheStep = STEP_WAITING_NEXT
                    }
                }
                if (hasQueuedPackages(expectedGen)) {
                    openNextQueuedPackage(context, expectedGen)
                }
            }
        }

        private fun hasQueuedPackages(expectedGen: Long): Boolean = synchronized(queueLock) {
            expectedGen == queueGeneration && pendingCacheQueue.isNotEmpty()
        }

        private fun scheduleStepTimeout(context: Context, expectedGen: Long) {
            mainHandler.removeCallbacksAndMessages(null)
            mainHandler.postDelayed({
                val shouldOpenNext: Boolean
                val shouldGoHome: Boolean
                synchronized(queueLock) {
                    if (expectedGen != queueGeneration || activeCacheStep == STEP_IDLE || instance == null) {
                        return@postDelayed
                    }
                    pendingCacheQueue.removeFirstOrNull()
                    if (pendingCacheQueue.isNotEmpty()) {
                        activeCacheStep = STEP_WAITING_NEXT
                        shouldOpenNext = true
                        shouldGoHome = false
                    } else {
                        activeCacheStep = STEP_IDLE
                        shouldOpenNext = false
                        shouldGoHome = true
                    }
                }
                if (shouldOpenNext) {
                    openNextQueuedPackage(context.applicationContext ?: context, expectedGen)
                } else if (shouldGoHome) {
                    instance?.performGlobalAction(GLOBAL_ACTION_HOME)
                }
            }, STEP_TIMEOUT_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanupCacheQueue()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupCacheQueue()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val currentStep: Int
        val currentGen: Long
        synchronized(queueLock) {
            currentStep = activeCacheStep
            currentGen = queueGeneration
            if (currentStep == STEP_IDLE || currentStep == STEP_WAITING_NEXT || pendingCacheQueue.isEmpty()) {
                return
            }
            if (SystemClock.elapsedRealtime() - queueStartElapsedMs > MAX_QUEUE_DURATION_MS) {
                cleanupCacheQueueLocked()
                return
            }
        }

        val eventPkg = event?.packageName?.toString()
        if (!isSettingsPackage(eventPkg)) return

        val root = resolveSettingsRoot() ?: return
        when (currentStep) {
            STEP_FIND_STORAGE -> {
                // Some OEMs display "Clear cache" directly on the initial App Info page
                val directCacheResult = findAndClickClearCache(root)
                if (directCacheResult == ClickResult.CLICKED || directCacheResult == ClickResult.FOUND_DISABLED) {
                    advanceAfterPackageHandled(currentGen)
                    return
                }
                if (findAndClickStorage(root)) {
                    val movedToStep2: Boolean
                    synchronized(queueLock) {
                        if (currentGen == queueGeneration && activeCacheStep == STEP_FIND_STORAGE) {
                            activeCacheStep = STEP_FIND_CLEAR_CACHE
                            movedToStep2 = true
                        } else {
                            movedToStep2 = false
                        }
                    }
                    if (movedToStep2) {
                        scheduleStepTimeout(applicationContext, currentGen)
                    }
                }
            }
            STEP_FIND_CLEAR_CACHE -> {
                when (findAndClickClearCache(root)) {
                    ClickResult.CLICKED,
                    ClickResult.FOUND_DISABLED -> advanceAfterPackageHandled(currentGen)
                    ClickResult.NOT_FOUND -> {
                        // Storage screen has not finished rendering yet; wait for next event or step timeout.
                    }
                }
            }
        }
    }

    private fun advanceAfterPackageHandled(expectedGen: Long) {
        val hasMore: Boolean
        synchronized(queueLock) {
            if (expectedGen != queueGeneration || activeCacheStep == STEP_IDLE) return
            mainHandler.removeCallbacksAndMessages(null)
            pendingCacheQueue.removeFirstOrNull()
            hasMore = pendingCacheQueue.isNotEmpty()
            activeCacheStep = if (hasMore) STEP_WAITING_NEXT else STEP_IDLE
        }
        if (hasMore) {
            mainHandler.postDelayed({
                openNextQueuedPackage(applicationContext, expectedGen)
            }, 450L)
        } else {
            mainHandler.postDelayed({
                if (instance === this) {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                }
            }, 400L)
        }
    }

    private fun isSettingsPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val lower = pkg.lowercase(Locale.ROOT)
        return lower.contains("settings") ||
            lower == "com.android.packageinstaller" ||
            lower == "com.google.android.packageinstaller" ||
            lower == "com.iqoo.secure" ||
            lower == "com.vivo.permissionmanager"
    }

    private fun resolveSettingsRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && isSettingsPackage(active.packageName?.toString())) {
            return active
        }
        try {
            val winList = windows
            if (winList != null) {
                for (w in winList) {
                    if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        val r = w.root
                        if (r != null && isSettingsPackage(r.packageName?.toString())) {
                            return r
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return active
    }

    private fun findAndClickStorage(root: AccessibilityNodeInfo): Boolean {
        val keywords = listOf(
            "storage & cache",
            "storage and cache",
            "internal storage",
            "storage usage",
            "storage"
        )
        val candidates = collectAllNodes(root)
        for (kw in keywords) {
            for (node in candidates) {
                if (!nodeMatchesStorageKeyword(node, kw)) continue
                val target = findClickableAncestor(node) ?: continue
                if (target.isClickable && target.isEnabled) {
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                }
            }
        }
        // Fallback via system text index in case OEM hides virtual nodes from getChild
        for (kw in listOf("Storage & cache", "Internal storage", "Storage")) {
            val indexed = root.findAccessibilityNodeInfosByText(kw)
            for (node in indexed) {
                if (!nodeMatchesStorageKeyword(node, kw.lowercase(Locale.ROOT))) continue
                val target = findClickableAncestor(node) ?: continue
                if (target.isClickable && target.isEnabled) {
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun findAndClickClearCache(root: AccessibilityNodeInfo): ClickResult {
        var sawDisabled = false
        val candidates = collectAllNodes(root)
        for (node in candidates) {
            if (!nodeMatchesClearCache(node)) continue
            val target = findClickableAncestor(node)
            if (target != null) {
                if (target.isEnabled) {
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return ClickResult.CLICKED
                    }
                } else {
                    sawDisabled = true
                }
            } else if (!node.isEnabled) {
                sawDisabled = true
            }
        }

        // Supplemental fallback via findAccessibilityNodeInfosByText
        val indexed = root.findAccessibilityNodeInfosByText("Clear cache")
        for (node in indexed) {
            if (!nodeMatchesClearCache(node)) continue
            val target = findClickableAncestor(node)
            if (target != null) {
                if (target.isEnabled) {
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return ClickResult.CLICKED
                    }
                } else {
                    sawDisabled = true
                }
            } else if (!node.isEnabled) {
                sawDisabled = true
            }
        }

        return if (sawDisabled) ClickResult.FOUND_DISABLED else ClickResult.NOT_FOUND
    }

    private fun collectAllNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>(64)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && out.size < MAX_TRAVERSAL_NODES) {
            val node = queue.removeFirst()
            out.add(node)
            val count = node.childCount
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
        return out
    }

    private fun nodeMatchesStorageKeyword(node: AccessibilityNodeInfo, lowerKw: String): Boolean {
        val t = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val d = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return textMatchesStorage(t, lowerKw) || textMatchesStorage(d, lowerKw)
    }

    private fun textMatchesStorage(lowerText: String, lowerKw: String): Boolean {
        if (lowerText.isEmpty()) return false
        if (lowerText.contains("clear ") || lowerText.contains("manage ")) return false
        if (lowerText == lowerKw) return true
        return if (lowerKw == "storage") {
            lowerText.startsWith("storage ") || lowerText.startsWith("storage:") || lowerText.startsWith("storage\n")
        } else {
            lowerText.contains(lowerKw)
        }
    }

    private fun nodeMatchesClearCache(node: AccessibilityNodeInfo): Boolean {
        val t = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val d = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return t.contains("clear cache") || d.contains("clear cache")
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth <= 6) {
            val cls = cur.className?.toString().orEmpty()
            if (cls.endsWith("RecyclerView") ||
                cls.endsWith("ListView") ||
                cls.endsWith("ScrollView") ||
                cls.endsWith("Toolbar")
            ) {
                return null
            }
            if (cur.isClickable) {
                return cur
            }
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun cleanupCacheQueue() {
        synchronized(queueLock) {
            cleanupCacheQueueLocked()
        }
    }

    private fun cleanupCacheQueueLocked() {
        mainHandler.removeCallbacksAndMessages(null)
        queueGeneration++
        activeCacheStep = STEP_IDLE
        pendingCacheQueue.clear()
    }

    override fun onInterrupt() {
        cleanupCacheQueue()
    }
}

