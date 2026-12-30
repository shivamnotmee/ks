package com.shivamnotmee.ks.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.controlcenter.KsEdgeOverlayService

class KsBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val appCtx = context.applicationContext ?: context
            val prefs = KsPrefs(appCtx)
            if (Settings.canDrawOverlays(appCtx) &&
                (prefs.topControlCenterEnabled || prefs.bottomPillEnabled || prefs.edgeGesturesEnabled)
            ) {
                try {
                    val svc = Intent(appCtx, KsEdgeOverlayService::class.java)
                    ContextCompat.startForegroundService(appCtx, svc)
                } catch (_: Exception) {
                    // OEM background restriction or Android 14 FGS restriction; service will start on launcher resume.
                }
            }
        }
    }
}

