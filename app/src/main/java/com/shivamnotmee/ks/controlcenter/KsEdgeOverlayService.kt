package com.shivamnotmee.ks.controlcenter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.R
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.gestures.GestureMath
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import com.shivamnotmee.ks.gestures.SwipeGesture
import com.shivamnotmee.ks.keyboard.KsInputMethodService
import com.shivamnotmee.ks.launcher.LauncherActivity
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import kotlin.math.abs

/**
 * Ultra-light foreground overlay service providing:
 * 1) Top-right swipe down -> iOS Control Center (replaces Vivo's bottom slider)
 * 2) Top-left swipe down -> Notification Shade
 * 3) Bottom iOS Home Indicator Pill -> Home / Recents / Back
 * 4) Left & Right edge swipe -> Back
 */
class KsEdgeOverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "ks_overlay_channel"
        private const val ACTION_OPEN_CC = "com.shivamnotmee.ks.OPEN_CC"
        private const val ACTION_REFRESH = "com.shivamnotmee.ks.REFRESH_OVERLAYS"

        fun openControlCenter(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, KsEdgeOverlayService::class.java).apply {
                action = ACTION_OPEN_CC
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Exception) {
            }
        }

        fun refreshOverlays(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, KsEdgeOverlayService::class.java).apply {
                action = ACTION_REFRESH
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Exception) {
            }
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: KsPrefs
    private val edgeViews = ArrayList<View>()
    private var controlCenterView: View? = null
    private var isDismissingCC = false
    private var torchOn = false
    private var cameraIdWithFlash: String? = null
    private var torchCallback: CameraManager.TorchCallback? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = KsPrefs(this)
        startInForeground()
        resolveFlashCamera()
        rebuildEdgeTriggers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            removeAllEdgeViews()
            dismissControlCenterImmediate()
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_OPEN_CC -> showControlCenter()
            ACTION_REFRESH -> rebuildEdgeTriggers()
            null -> {
                if (edgeViews.isEmpty()) {
                    rebuildEdgeTriggers()
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildEdgeTriggers()
        if (controlCenterView != null) {
            dismissControlCenterImmediate()
        }
    }

    override fun onDestroy() {
        unregisterTorchCallback()
        removeAllEdgeViews()
        dismissControlCenterImmediate()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "KS iOS Controls & Gestures",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, LauncherActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("KS Active")
            .setContentText("Top Control Center & iOS gestures ready")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, 42, notif, fgsType)
    }

    private fun resolveFlashCamera() {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                    cameraIdWithFlash = id
                    break
                }
            }
            if (cameraIdWithFlash != null) {
                val cb = object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == cameraIdWithFlash) {
                            torchOn = enabled
                        }
                    }
                }
                cm.registerTorchCallback(cb, null)
                torchCallback = cb
            }
        } catch (_: Exception) {
        }
    }

    private fun unregisterTorchCallback() {
        val cb = torchCallback ?: return
        torchCallback = null
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            cm.unregisterTorchCallback(cb)
        } catch (_: Exception) {
        }
    }

    private fun rebuildEdgeTriggers() {
        removeAllEdgeViews()
        if (!Settings.canDrawOverlays(this)) return

        val dm = resources.displayMetrics
        val density = dm.density
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val minSwipe = (if (isLandscape) 32f else 24f) * density

        if (prefs.topControlCenterEnabled) {
            // Top-Right Swipe Down -> iOS Control Center
            val topRight = View(this)
            attachSwipeListener(topRight, minSwipe, isTopEdge = true) { gesture ->
                if (gesture == SwipeGesture.DOWN) showControlCenter()
            }
            addEdgeView(
                topRight,
                width = (dm.widthPixels * 0.44f).toInt(),
                height = (26f * density).toInt(),
                gravity = Gravity.TOP or Gravity.END
            )

            // Top-Left Swipe Down -> Notifications
            val topLeft = View(this)
            attachSwipeListener(topLeft, minSwipe, isTopEdge = true) { gesture ->
                if (gesture == SwipeGesture.DOWN) {
                    if (!KsGestureAccessibilityService.performNotificationsAction()) {
                        Toast.makeText(this, "Enable KS Accessibility for notifications swipe.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            addEdgeView(
                topLeft,
                width = (dm.widthPixels * 0.40f).toInt(),
                height = (26f * density).toInt(),
                gravity = Gravity.TOP or Gravity.START
            )
        }

        if (prefs.bottomPillEnabled) {
            // Bottom iOS Home Indicator Pill
            val pillContainer = LayoutInflater.from(this).inflate(R.layout.overlay_bottom_pill, null)
            attachSwipeListener(pillContainer, minSwipe, isTopEdge = false) { gesture ->
                pillContainer.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                when (gesture) {
                    SwipeGesture.UP -> KsGestureAccessibilityService.performHomeAction()
                    SwipeGesture.UP_HOLD -> KsGestureAccessibilityService.performRecentsAction()
                    SwipeGesture.LEFT, SwipeGesture.RIGHT -> KsGestureAccessibilityService.performBackAction()
                    else -> {}
                }
            }
            addEdgeView(
                pillContainer,
                width = (156f * density).toInt(),
                height = (18f * density).toInt(),
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        }

        if (prefs.edgeGesturesEnabled) {
            val edgeWidth = (14f * density).toInt()
            val edgeHeight = (dm.heightPixels * (if (isLandscape) 0.34f else 0.42f)).toInt()

            val leftEdge = View(this)
            attachSwipeListener(leftEdge, minSwipe, isTopEdge = false) { gesture ->
                if (gesture == SwipeGesture.RIGHT) {
                    leftEdge.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    KsGestureAccessibilityService.performBackAction()
                }
            }
            addEdgeView(leftEdge, edgeWidth, edgeHeight, Gravity.START or Gravity.CENTER_VERTICAL)

            val rightEdge = View(this)
            attachSwipeListener(rightEdge, minSwipe, isTopEdge = false) { gesture ->
                if (gesture == SwipeGesture.LEFT) {
                    rightEdge.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    KsGestureAccessibilityService.performBackAction()
                }
            }
            addEdgeView(rightEdge, edgeWidth, edgeHeight, Gravity.END or Gravity.CENTER_VERTICAL)
        }
    }

    private fun isAnyKeyboardActive(view: View): Boolean {
        if (KsInputMethodService.isKeyboardVisible) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val imeVisible = view.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            if (imeVisible) return true
        }
        return false
    }

    private fun shouldSuppressEdgeGesture(view: View, isTopEdge: Boolean): Boolean {
        if (isTopEdge) return false
        if (isAnyKeyboardActive(view)) return true
        return false
    }

    private fun attachSwipeListener(
        view: View,
        minSwipePx: Float,
        isTopEdge: Boolean,
        onGesture: (SwipeGesture) -> Unit
    ) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (shouldSuppressEdgeGesture(v, isTopEdge)) {
                        return@setOnTouchListener false
                    }
                    downX = event.rawX
                    downY = event.rawY
                    downTime = SystemClock.elapsedRealtime()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (shouldSuppressEdgeGesture(v, isTopEdge)) {
                        return@setOnTouchListener false
                    }
                    val g = GestureMath.classifySwipe(
                        dx = event.rawX - downX,
                        dy = event.rawY - downY,
                        durationMs = SystemClock.elapsedRealtime() - downTime,
                        minDistancePx = minSwipePx
                    )
                    if (g != SwipeGesture.NONE) onGesture(g)
                    true
                }
                else -> false
            }
        }
    }

    private fun addEdgeView(view: View, width: Int, height: Int, gravity: Int) {
        val params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
        }
        try {
            wm.addView(view, params)
            edgeViews.add(view)
        } catch (_: Exception) {
        }
    }

    private fun removeAllEdgeViews() {
        for (v in edgeViews) {
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        edgeViews.clear()
    }

    private fun showControlCenter() {
        if (controlCenterView != null || !Settings.canDrawOverlays(this)) return
        isDismissingCC = false
        val root = LayoutInflater.from(this).inflate(R.layout.overlay_control_center, null)
        val panel = root.findViewById<View>(R.id.ccPanel)
        val palette = com.shivamnotmee.ks.core.KsTheme.getPalette(this)
        root.setBackgroundColor(if (palette.isLight) 0x66000000 else 0xB308080C.toInt())
        com.shivamnotmee.ks.core.KsTheme.styleGlassCard(panel, palette, 24f)

        val tileIds = intArrayOf(
            R.id.btnCloseCC, R.id.tileWifi, R.id.tileBluetooth, R.id.tileTorch,
            R.id.tileRotation, R.id.tileCleanNow, R.id.tilePdfStudio,
            R.id.btnCcLock, R.id.btnCcSettings
        )
        for (id in tileIds) {
            val v = root.findViewById<View>(id) ?: continue
            com.shivamnotmee.ks.core.KsTheme.stylePill(v, palette)
            if (v is TextView && id != R.id.tileCleanNow && id != R.id.tilePdfStudio && id != R.id.btnCcSettings) {
                v.setTextColor(palette.textPrimary)
            }
        }
        root.findViewById<TextView>(R.id.btnCcSettings)?.setTextColor(palette.accentColor)

        val density = resources.displayMetrics.density
        val dismissThresholdPx = 44f * density
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()

        attachControlCenterSwipeDismiss(root, panel, dismissThresholdPx, touchSlop, onTapWithoutDrag = {
            dismissControlCenter()
        })
        attachControlCenterSwipeDismiss(panel, panel, dismissThresholdPx, touchSlop, onTapWithoutDrag = null)
        root.findViewById<View>(R.id.btnCloseCC).setOnClickListener { dismissControlCenter() }

        wireControlCenterTiles(root, panel, dismissThresholdPx, touchSlop)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try {
            wm.addView(root, params)
            controlCenterView = root
            panel.translationY = -260f
            LiquidGlassHelper.springTranslateY(panel, 0f)
        } catch (_: Exception) {
        }
    }

    private fun attachControlCenterSwipeDismiss(
        targetView: View,
        panel: View,
        dismissThresholdPx: Float,
        touchSlop: Float,
        onTapWithoutDrag: (() -> Unit)?
    ) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var draggingUp = false

        targetView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    downTime = SystemClock.elapsedRealtime()
                    draggingUp = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    val dx = event.rawX - downX
                    if (!draggingUp && dy < -touchSlop && abs(dy) > abs(dx)) {
                        draggingUp = true
                    }
                    if (draggingUp) {
                        panel.translationY = dy.coerceAtMost(0f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = event.rawY - downY
                    val dx = event.rawX - downX
                    val elapsed = SystemClock.elapsedRealtime() - downTime
                    if (draggingUp || (dy < -dismissThresholdPx && abs(dy) > abs(dx))) {
                        val isQuickUp = GestureMath.classifySwipe(
                            dx = dx,
                            dy = dy,
                            durationMs = elapsed,
                            minDistancePx = dismissThresholdPx
                        ) == SwipeGesture.UP
                        if (dy <= -dismissThresholdPx || isQuickUp) {
                            dismissControlCenter()
                        } else {
                            LiquidGlassHelper.springTranslateY(panel, 0f)
                        }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP &&
                        abs(dx) <= touchSlop && abs(dy) <= touchSlop
                    ) {
                        if (onTapWithoutDrag != null) {
                            v.performClick()
                            onTapWithoutDrag()
                        }
                    }
                    draggingUp = false
                    true
                }
                else -> false
            }
        }
    }

    private fun bindTileWithSwipeUp(
        tile: View,
        panel: View,
        dismissThresholdPx: Float,
        touchSlop: Float,
        onClick: () -> Unit
    ) {
        attachControlCenterSwipeDismiss(
            targetView = tile,
            panel = panel,
            dismissThresholdPx = dismissThresholdPx,
            touchSlop = touchSlop,
            onTapWithoutDrag = onClick
        )
    }

    private fun wireControlCenterTiles(
        root: View,
        panel: View,
        dismissThresholdPx: Float,
        touchSlop: Float
    ) {
        val tileWifi = root.findViewById<TextView>(R.id.tileWifi)
        val tileBt = root.findViewById<TextView>(R.id.tileBluetooth)
        val tileTorch = root.findViewById<TextView>(R.id.tileTorch)
        val tileRot = root.findViewById<TextView>(R.id.tileRotation)

        val wmSys = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        tileWifi.text = if (wmSys.isWifiEnabled) "Wi-Fi\nOn" else "Wi-Fi\nOff"
        bindTileWithSwipeUp(tileWifi, panel, dismissThresholdPx, touchSlop) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dismissControlCenterImmediate()
                startActivitySafe(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                @Suppress("DEPRECATION")
                val next = !wmSys.isWifiEnabled
                @Suppress("DEPRECATION")
                wmSys.isWifiEnabled = next
                tileWifi.text = if (next) "Wi-Fi\nOn" else "Wi-Fi\nOff"
            }
        }

        val btManager = getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager
        val btAdapter = btManager?.adapter
        val btEnabled = try {
            btAdapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        }
        tileBt.text = if (btEnabled) "Bluetooth\nOn" else "Bluetooth\nOff"
        bindTileWithSwipeUp(tileBt, panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        val offTorchColor = com.shivamnotmee.ks.core.KsTheme.getPalette(this).textPrimary
        tileTorch.text = if (torchOn) "Torch\nOn" else "Torch\nOff"
        tileTorch.setTextColor(if (torchOn) 0xFFFF9F0A.toInt() else offTorchColor)
        bindTileWithSwipeUp(tileTorch, panel, dismissThresholdPx, touchSlop) {
            val id = cameraIdWithFlash ?: return@bindTileWithSwipeUp
            try {
                val cm = getSystemService(CAMERA_SERVICE) as CameraManager
                torchOn = !torchOn
                cm.setTorchMode(id, torchOn)
                tileTorch.text = if (torchOn) "Torch\nOn" else "Torch\nOff"
                tileTorch.setTextColor(if (torchOn) 0xFFFF9F0A.toInt() else offTorchColor)
            } catch (_: Exception) {
            }
        }

        val curRot = try {
            Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
        } catch (_: Exception) {
            0
        }
        tileRot.text = if (curRot == 1) "Rotate\nAuto" else "Rotate\nLocked"
        bindTileWithSwipeUp(tileRot, panel, dismissThresholdPx, touchSlop) {
            if (Settings.System.canWrite(this)) {
                try {
                    val cur = Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
                    val next = if (cur == 1) 0 else 1
                    Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, next)
                    tileRot.text = if (next == 1) "Rotate\nAuto" else "Rotate\nLocked"
                } catch (_: Exception) {
                }
            } else {
                dismissControlCenterImmediate()
                startActivitySafe(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        bindTileWithSwipeUp(root.findViewById(R.id.tileCleanNow), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(this, CleanerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        bindTileWithSwipeUp(root.findViewById(R.id.tilePdfStudio), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(this, PdfStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        bindTileWithSwipeUp(root.findViewById(R.id.btnCcSettings), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(this, SetupWizardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        bindTileWithSwipeUp(root.findViewById(R.id.btnCcLock), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            KsGestureAccessibilityService.performLockOrPowerAction()
        }

        // Brightness slider
        val seekBright = root.findViewById<SeekBar>(R.id.seekBrightness)
        val curBright = try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        } catch (_: Exception) {
            128
        }
        seekBright.progress = curBright.coerceIn(10, 255)
        seekBright.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && Settings.System.canWrite(this@KsEdgeOverlayService)) {
                    try {
                        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, p.coerceIn(10, 255))
                    } catch (_: Exception) {
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                if (!Settings.System.canWrite(this@KsEdgeOverlayService)) {
                    Toast.makeText(
                        this@KsEdgeOverlayService,
                        "Grant Modify System Settings in KS Setup for brightness.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })

        // Media volume slider
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val seekVol = root.findViewById<SeekBar>(R.id.seekVolume)
        seekVol.max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        seekVol.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        seekVol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) {
                    try {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0)
                    } catch (_: Exception) {
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun startActivitySafe(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun dismissControlCenter() {
        val v = controlCenterView ?: return
        if (isDismissingCC) return
        isDismissingCC = true
        val panel = v.findViewById<View>(R.id.ccPanel)
        val targetY = -((panel?.height ?: 500) + 120f)
        if (panel != null) {
            LiquidGlassHelper.springTranslateY(panel, targetY) {
                dismissControlCenterImmediate()
            }
        } else {
            dismissControlCenterImmediate()
        }
    }

    private fun dismissControlCenterImmediate() {
        isDismissingCC = false
        val v = controlCenterView ?: return
        controlCenterView = null
        try {
            wm.removeView(v)
        } catch (_: Exception) {
        }
    }
}
