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

class KsGestureAccessibilityService : AccessibilityService() {

    companion object {
        private const val CACHE_QUEUE_TIMEOUT_MS = 10_000L

        @Volatile
        private var instance: KsGestureAccessibilityService? = null
        private val pendingCacheQueue = ArrayDeque<String>()
        private var activeCacheStep = 0 // 0=idle, 1=find Storage, 2=find Clear cache
        private var lastStepElapsedMs = 0L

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
            pendingCacheQueue.clear()
            pendingCacheQueue.addAll(packages)
            activeCacheStep = if (pendingCacheQueue.isEmpty()) 0 else 1
            lastStepElapsedMs = SystemClock.elapsedRealtime()
            openNextQueuedPackage(context.applicationContext)
        }

        private fun openNextQueuedPackage(context: Context) {
            val pkg = pendingCacheQueue.firstOrNull()
            if (pkg == null) {
                activeCacheStep = 0
                return
            }
            lastStepElapsedMs = SystemClock.elapsedRealtime()
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                pendingCacheQueue.removeFirstOrNull()
                if (pendingCacheQueue.isEmpty()) {
                    activeCacheStep = 0
                } else {
                    openNextQueuedPackage(context)
                }
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())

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
        if (activeCacheStep == 0 || pendingCacheQueue.isEmpty()) return
        if (SystemClock.elapsedRealtime() - lastStepElapsedMs > CACHE_QUEUE_TIMEOUT_MS) {
            cleanupCacheQueue()
            return
        }
        val pkg = event?.packageName?.toString() ?: return
        if (!pkg.contains("settings")) return

        val root = rootInActiveWindow ?: return
        when (activeCacheStep) {
            1 -> {
                if (clickNodeByKeywords(root, listOf("Storage", "Storage & cache", "Internal storage"))) {
                    activeCacheStep = 2
                    lastStepElapsedMs = SystemClock.elapsedRealtime()
                }
            }
            2 -> {
                clickNodeByKeywords(root, listOf("Clear cache", "CLEAR CACHE"))
                pendingCacheQueue.removeFirstOrNull()
                if (pendingCacheQueue.isNotEmpty()) {
                    activeCacheStep = 1
                    lastStepElapsedMs = SystemClock.elapsedRealtime()
                    handler.postDelayed({ openNextQueuedPackage(applicationContext) }, 450L)
                } else {
                    activeCacheStep = 0
                    handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 400L)
                }
            }
        }
    }

    private fun clickNodeByKeywords(root: AccessibilityNodeInfo, labels: List<String>): Boolean {
        for (label in labels) {
            val nodes = root.findAccessibilityNodeInfosByText(label)
            for (node in nodes) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) {
                    target = target.parent
                }
                if (target != null && target.isClickable && target.isEnabled) {
                    target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return true
                }
            }
        }
        return false
    }

    private fun cleanupCacheQueue() {
        handler.removeCallbacksAndMessages(null)
        activeCacheStep = 0
        pendingCacheQueue.clear()
    }

    override fun onInterrupt() {
        cleanupCacheQueue()
    }
}
