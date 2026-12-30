package com.shivamnotmee.ks.controlcenter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.R
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.gestures.GestureMath
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import com.shivamnotmee.ks.gestures.SwipeGesture
import com.shivamnotmee.ks.keyboard.KsInputMethodService
import com.shivamnotmee.ks.launcher.LauncherActivity
import com.shivamnotmee.ks.lockscreen.KsLockScreenActivity
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import com.shivamnotmee.ks.voice.VoiceAssistantActivity
import kotlin.math.abs
import kotlin.math.min

/**
 * Ultra-light foreground overlay service providing:
 * 1) Top-right swipe down -> iOS Control Center (replaces Vivo's bottom slider)
 * 2) Top-left swipe down -> Notification Shade
 * 3) Bottom iOS Home Indicator Pill -> Home / Recents / Back
 * 4) Left & Right edge swipe -> Back
 * 5) Optional System-Wide Dynamic Notch Pill & Screen-On iOS Lock Screen
 */
class KsEdgeOverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "ks_overlay_channel"
        private const val ACTION_OPEN_CC = "com.shivamnotmee.ks.OPEN_CC"
        private const val ACTION_REFRESH = "com.shivamnotmee.ks.REFRESH_OVERLAYS"

        @Volatile
        private var activeInstance: KsEdgeOverlayService? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        fun openControlCenter(context: Context) {
            val appCtx = context.applicationContext ?: context
            if (!Settings.canDrawOverlays(appCtx)) return
            val intent = Intent(appCtx, KsEdgeOverlayService::class.java).apply {
                action = ACTION_OPEN_CC
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Exception) {
                activeInstance?.let { svc ->
                    mainHandler.post {
                        if (!svc.isServiceDestroyed && Settings.canDrawOverlays(svc)) {
                            svc.showControlCenter()
                        }
                    }
                }
            }
        }

        fun refreshOverlays(context: Context) {
            val appCtx = context.applicationContext ?: context
            if (!Settings.canDrawOverlays(appCtx)) return
            val intent = Intent(appCtx, KsEdgeOverlayService::class.java).apply {
                action = ACTION_REFRESH
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Exception) {
                activeInstance?.let { svc ->
                    mainHandler.post {
                        if (!svc.isServiceDestroyed) {
                            svc.dismissControlCenterImmediate()
                            svc.rebuildEdgeTriggers()
                        }
                    }
                }
            }
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: KsPrefs
    private val edgeViews = ArrayList<View>()
    private var controlCenterView: View? = null
    private var isDismissingCC = false
    @Volatile
    private var isServiceDestroyed = false
    @Volatile
    private var torchOn = false
    private var cameraIdWithFlash: String? = null
    private var torchCallback: CameraManager.TorchCallback? = null
    private var screenReceiverRegistered = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON && KsTheme.isLockScreenOnWakeEnabled(this@KsEdgeOverlayService)) {
                startActivitySafe(Intent(this@KsEdgeOverlayService, KsLockScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = KsPrefs(this)
        if (!startInForeground()) {
            stopSelf()
            return
        }
        activeInstance = this
        resolveFlashCamera()
        rebuildEdgeTriggers()
        try {
            ContextCompat.registerReceiver(
                this,
                screenOnReceiver,
                IntentFilter(Intent.ACTION_SCREEN_ON),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenReceiverRegistered = true
        } catch (_: Exception) {
        }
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
            ACTION_REFRESH -> {
                dismissControlCenterImmediate()
                rebuildEdgeTriggers()
            }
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
        isServiceDestroyed = true
        if (activeInstance === this) {
            activeInstance = null
        }
        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(screenOnReceiver)
            } catch (_: Exception) {
            }
            screenReceiverRegistered = false
        }
        unregisterTorchCallback()
        removeAllEdgeViews()
        dismissControlCenterImmediate()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startInForeground(): Boolean {
        return try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return false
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
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveFlashCamera() {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                    cameraIdWithFlash = id
                    break
                }
            }
            if (cameraIdWithFlash != null && torchCallback == null) {
                val cb = object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (isServiceDestroyed || cameraId != cameraIdWithFlash) return
                        torchOn = enabled
                        updateTorchTileUi()
                    }

                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (isServiceDestroyed || cameraId != cameraIdWithFlash) return
                        torchOn = false
                        updateTorchTileUi()
                    }
                }
                cm.registerTorchCallback(cb, mainHandler)
                torchCallback = cb
            }
        } catch (_: Exception) {
        }
    }

    private fun unregisterTorchCallback() {
        val cb = torchCallback ?: return
        torchCallback = null
        try {
            val cm = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return
            cm.unregisterTorchCallback(cb)
        } catch (_: Exception) {
        }
    }

    private fun updateTorchTileUi() {
        val root = controlCenterView ?: return
        val tileTorch = root.findViewById<TextView>(R.id.tileTorch) ?: return
        val palette = KsTheme.getPalette(this)
        val activeOrange = if (palette.isLight) 0xFFD97706.toInt() else 0xFFFF9F0A.toInt()
        tileTorch.text = if (torchOn) "Torch\nOn" else "Torch\nOff"
        tileTorch.setTextColor(if (torchOn) activeOrange else palette.textPrimary)
    }

    private fun getScreenBoundsPx(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val b = wm.currentWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) {
                    return b.width() to b.height()
                }
            } catch (_: Exception) {
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun rebuildEdgeTriggers() {
        removeAllEdgeViews()
        if (!Settings.canDrawOverlays(this)) return

        val density = resources.displayMetrics.density
        val (screenW, screenH) = getScreenBoundsPx()
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val minSwipe = (if (isLandscape) 32f else 24f) * density
        val palette = KsTheme.getPalette(this)

        if (prefs.topControlCenterEnabled) {
            // Keep center clock/notch untouched in both portrait and landscape
            val topRightFraction = if (isLandscape) 0.34f else 0.42f
            val topLeftFraction = if (isLandscape) 0.30f else 0.38f
            val topStripHeightPx = (26f * density).toInt()

            // Top-Right Swipe Down -> iOS Control Center
            val topRight = View(this)
            attachSwipeListener(topRight, minSwipe, isTopEdge = true) { gesture ->
                if (gesture == SwipeGesture.DOWN) showControlCenter()
            }
            addEdgeView(
                topRight,
                width = (screenW * topRightFraction).toInt().coerceAtLeast(1),
                height = topStripHeightPx,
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
                width = (screenW * topLeftFraction).toInt().coerceAtLeast(1),
                height = topStripHeightPx,
                gravity = Gravity.TOP or Gravity.START
            )
        }

        if (prefs.bottomPillEnabled) {
            // Bottom iOS Home Indicator Pill
            val pillContainer = LayoutInflater.from(this).inflate(R.layout.overlay_bottom_pill, null)
            styleBottomHomePill(pillContainer, palette, density)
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
            val edgeHeight = (screenH * (if (isLandscape) 0.34f else 0.42f)).toInt().coerceAtLeast(1)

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

        if (prefs.notchPillEnabled && !isLandscape) {
            val notchPill = TextView(this).apply {
                text = "🎙 KS"
                textSize = 10f
                paint.isFakeBoldText = true
                gravity = Gravity.CENTER
                setTextColor(palette.textPrimary)
                KsTheme.stylePill(this, palette)
                setOnClickListener {
                    startActivitySafe(Intent(this@KsEdgeOverlayService, VoiceAssistantActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                setOnLongClickListener {
                    showControlCenter()
                    true
                }
            }
            addEdgeView(
                notchPill,
                width = (86f * density).toInt(),
                height = (20f * density).toInt(),
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        }
    }

    private fun styleBottomHomePill(pillContainer: View, palette: ThemePalette, density: Float) {
        val pillBar = pillContainer.findViewById<View>(R.id.bottomHomePillBar) ?: return
        val fillColor: Int
        val strokeColor: Int
        when (palette.mode) {
            KsThemeMode.BLACK -> {
                fillColor = 0xD9FFFFFF.toInt()
                strokeColor = 0x33000000
            }
            KsThemeMode.WHITE -> {
                fillColor = 0xCC1C1C22.toInt()
                strokeColor = 0x40FFFFFF
            }
            KsThemeMode.CREAMY -> {
                fillColor = 0xD93B2C1E.toInt()
                strokeColor = 0x4DFFFDF8
            }
        }
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        pillBar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(fillColor)
            setStroke(strokePx, strokeColor)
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
        return isAnyKeyboardActive(view)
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
        var activePointerId = MotionEvent.INVALID_POINTER_ID

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (shouldSuppressEdgeGesture(v, isTopEdge)) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        return@setOnTouchListener false
                    }
                    activePointerId = event.getPointerId(0)
                    downX = event.rawX
                    downY = event.rawY
                    downTime = SystemClock.elapsedRealtime()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID) return@setOnTouchListener false
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val pointerId = event.getPointerId(event.actionIndex)
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID || pointerId != activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        return@setOnTouchListener false
                    }
                    activePointerId = MotionEvent.INVALID_POINTER_ID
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
                MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    false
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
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
        val panel = root.findViewById<LinearLayout>(R.id.ccPanel)
        val palette = KsTheme.getPalette(this)
        val density = resources.displayMetrics.density
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (screenW, _) = getScreenBoundsPx()

        if (isLandscape) {
            val pad = (8f * density).toInt()
            root.setPadding(pad, pad, pad, pad)
            val panelLp = panel.layoutParams as? FrameLayout.LayoutParams
            if (panelLp != null) {
                panelLp.width = min((screenW * 0.72f).toInt(), (440f * density).toInt())
                panelLp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                panelLp.topMargin = (6f * density).toInt()
                panel.layoutParams = panelLp
            }
            val panelPad = (12f * density).toInt()
            panel.setPadding(panelPad, panelPad, panelPad, (10f * density).toInt())
            root.findViewById<View>(R.id.ccHeader)?.setPadding(0, 0, 0, (8f * density).toInt())
            setViewHeight(root.findViewById(R.id.tileWifi), (52f * density).toInt())
            setViewHeight(root.findViewById(R.id.tileBluetooth), (52f * density).toInt())
            setViewHeight(root.findViewById(R.id.tileTorch), (52f * density).toInt())
            setViewHeight(root.findViewById(R.id.tileRotation), (48f * density).toInt())
            setViewHeight(root.findViewById(R.id.tileCleanNow), (48f * density).toInt())
            setViewHeight(root.findViewById(R.id.tilePdfStudio), (48f * density).toInt())
            setViewHeight(root.findViewById(R.id.btnCcLock), (34f * density).toInt())
            setViewHeight(root.findViewById(R.id.btnCcSettings), (34f * density).toInt())
            setTopMargin(root.findViewById(R.id.ccRow2), (6f * density).toInt())
            setTopMargin(root.findViewById(R.id.ccBrightnessBox), (8f * density).toInt())
            setTopMargin(root.findViewById(R.id.ccVolumeBox), (6f * density).toInt())
            setTopMargin(root.findViewById(R.id.ccActionsRow), (8f * density).toInt())
            setTopMargin(root.findViewById(R.id.ccDragHandle), (8f * density).toInt())
        }

        applyControlCenterTheme(root, panel, palette, density)

        val dismissThresholdPx = 44f * density
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()

        attachControlCenterSwipeDismiss(
            targetView = root,
            panel = panel,
            dismissThresholdPx = dismissThresholdPx,
            touchSlop = touchSlop,
            scaleFeedback = false,
            onTapWithoutDrag = { dismissControlCenter() }
        )
        attachControlCenterSwipeDismiss(
            targetView = panel,
            panel = panel,
            dismissThresholdPx = dismissThresholdPx,
            touchSlop = touchSlop,
            scaleFeedback = false,
            onTapWithoutDrag = null
        )
        root.findViewById<View>(R.id.ccHeader)?.let { header ->
            attachControlCenterSwipeDismiss(
                targetView = header,
                panel = panel,
                dismissThresholdPx = dismissThresholdPx,
                touchSlop = touchSlop,
                scaleFeedback = false,
                onTapWithoutDrag = null
            )
        }
        root.findViewById<View>(R.id.ccDragHandle)?.let { handle ->
            attachControlCenterSwipeDismiss(
                targetView = handle,
                panel = panel,
                dismissThresholdPx = dismissThresholdPx,
                touchSlop = touchSlop,
                scaleFeedback = false,
                onTapWithoutDrag = null
            )
        }
        bindTileWithSwipeUp(root.findViewById(R.id.btnCloseCC), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenter()
        }

        wireControlCenterTiles(root, panel, palette, dismissThresholdPx, touchSlop)

        root.isFocusableInTouchMode = true
        root.requestFocus()
        root.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismissControlCenter()
                true
            } else {
                false
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(root, params)
            controlCenterView = root
            panel.translationY = -220f * density
            LiquidGlassHelper.springTranslateY(panel, 0f)
        } catch (_: Exception) {
        }
    }

    private fun applyControlCenterTheme(
        root: View,
        panel: View,
        palette: ThemePalette,
        density: Float
    ) {
        root.setBackgroundColor(if (palette.isLight) 0x66000000 else 0xB308080C.toInt())
        KsTheme.styleGlassCard(panel, palette, 24f)

        root.findViewById<TextView>(R.id.tvCcTitle)?.setTextColor(palette.textPrimary)

        val tileIds = intArrayOf(
            R.id.btnCloseCC, R.id.tileWifi, R.id.tileBluetooth, R.id.tileTorch,
            R.id.tileRotation, R.id.tileCleanNow, R.id.tilePdfStudio,
            R.id.btnCcLock, R.id.btnCcVoice, R.id.btnCcSettings
        )
        for (id in tileIds) {
            val v = root.findViewById<View>(id) ?: continue
            KsTheme.stylePill(v, palette)
            if (v is TextView) {
                when (id) {
                    R.id.tileCleanNow -> v.setTextColor(palette.positiveColor)
                    R.id.tilePdfStudio -> v.setTextColor(
                        if (palette.isLight) 0xFFD70015.toInt() else 0xFFFF453A.toInt()
                    )
                    R.id.btnCcVoice, R.id.btnCcSettings -> v.setTextColor(palette.accentColor)
                    else -> v.setTextColor(palette.textPrimary)
                }
            }
        }

        root.findViewById<View>(R.id.ccBrightnessBox)?.let { box ->
            KsTheme.styleSearchBar(box, palette, 18f)
        }
        root.findViewById<View>(R.id.ccVolumeBox)?.let { box ->
            KsTheme.styleSearchBar(box, palette, 18f)
        }
        root.findViewById<TextView>(R.id.tvBrightnessIcon)?.setTextColor(palette.textPrimary)
        root.findViewById<TextView>(R.id.tvVolumeIcon)?.setTextColor(palette.textPrimary)

        val accentTint = ColorStateList.valueOf(palette.accentColor)
        val trackBgTint = ColorStateList.valueOf(palette.strokeColor)
        root.findViewById<SeekBar>(R.id.seekBrightness)?.apply {
            progressTintList = accentTint
            thumbTintList = accentTint
            progressBackgroundTintList = trackBgTint
        }
        root.findViewById<SeekBar>(R.id.seekVolume)?.apply {
            progressTintList = accentTint
            thumbTintList = accentTint
            progressBackgroundTintList = trackBgTint
        }

        root.findViewById<View>(R.id.ccDragHandle)?.let { handle ->
            handle.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * density
                setColor(if (palette.isLight) 0x4D1C1C1E else 0x66FFFFFF)
            }
        }
    }

    private fun setViewHeight(view: View?, heightPx: Int) {
        view ?: return
        val lp = view.layoutParams ?: return
        lp.height = heightPx
        view.layoutParams = lp
    }

    private fun setTopMargin(view: View?, topMarginPx: Int) {
        view ?: return
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        lp.topMargin = topMarginPx
        view.layoutParams = lp
    }

    private fun attachSeekBarTouchIsolation(seekBar: SeekBar) {
        seekBar.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }
    }

    private fun attachControlCenterSwipeDismiss(
        targetView: View,
        panel: View,
        dismissThresholdPx: Float,
        touchSlop: Float,
        scaleFeedback: Boolean,
        onTapWithoutDrag: (() -> Unit)?
    ) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var draggingUp = false
        var movedPastSlop = false
        var activePointerId = MotionEvent.INVALID_POINTER_ID

        targetView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = event.getPointerId(0)
                    downX = event.rawX
                    downY = event.rawY
                    downTime = SystemClock.elapsedRealtime()
                    draggingUp = false
                    movedPastSlop = false
                    if (scaleFeedback) {
                        LiquidGlassHelper.springScale(v, 0.95f)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID) return@setOnTouchListener false
                    val dy = event.rawY - downY
                    val dx = event.rawX - downX
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedPastSlop = true
                    }
                    if (!draggingUp && dy < -touchSlop && abs(dy) > abs(dx)) {
                        draggingUp = true
                        if (scaleFeedback) {
                            LiquidGlassHelper.springScale(v, 1.0f)
                        }
                    }
                    if (draggingUp) {
                        panel.translationY = dy.coerceAtMost(0f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (scaleFeedback) {
                        LiquidGlassHelper.springScale(v, 1.0f)
                    }
                    val pointerId = event.getPointerId(event.actionIndex)
                    if (activePointerId != MotionEvent.INVALID_POINTER_ID && pointerId != activePointerId) {
                        return@setOnTouchListener true
                    }
                    activePointerId = MotionEvent.INVALID_POINTER_ID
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
                    } else if (event.actionMasked == MotionEvent.ACTION_UP && !movedPastSlop) {
                        if (onTapWithoutDrag != null) {
                            v.performClick()
                            onTapWithoutDrag()
                        }
                    }
                    draggingUp = false
                    movedPastSlop = false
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
            scaleFeedback = true,
            onTapWithoutDrag = onClick
        )
    }

    private fun wireControlCenterTiles(
        root: View,
        panel: View,
        palette: ThemePalette,
        dismissThresholdPx: Float,
        touchSlop: Float
    ) {
        val tileWifi = root.findViewById<TextView>(R.id.tileWifi)
        val tileBt = root.findViewById<TextView>(R.id.tileBluetooth)
        val tileTorch = root.findViewById<TextView>(R.id.tileTorch)
        val tileRot = root.findViewById<TextView>(R.id.tileRotation)

        val wmSys = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
        val wifiInitial = try {
            wmSys?.isWifiEnabled == true
        } catch (_: Exception) {
            false
        }
        tileWifi.text = if (wifiInitial) "Wi-Fi\nOn" else "Wi-Fi\nOff"
        bindTileWithSwipeUp(tileWifi, panel, dismissThresholdPx, touchSlop) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dismissControlCenterImmediate()
                val panelIntent = Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!startActivitySafe(panelIntent)) {
                    startActivitySafe(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } else if (wmSys != null) {
                try {
                    @Suppress("DEPRECATION")
                    val next = !wmSys.isWifiEnabled
                    @Suppress("DEPRECATION")
                    val ok = wmSys.setWifiEnabled(next)
                    if (ok) {
                        tileWifi.text = if (next) "Wi-Fi\nOn" else "Wi-Fi\nOff"
                    } else {
                        dismissControlCenterImmediate()
                        startActivitySafe(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                } catch (_: Exception) {
                    dismissControlCenterImmediate()
                    startActivitySafe(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } else {
                dismissControlCenterImmediate()
                startActivitySafe(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        val btManager = getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager
        val btAdapter = btManager?.adapter
        val btEnabled = try {
            btAdapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
        tileBt.text = if (btEnabled) "Bluetooth\nOn" else "Bluetooth\nOff"
        bindTileWithSwipeUp(tileBt, panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        val activeOrange = if (palette.isLight) 0xFFD97706.toInt() else 0xFFFF9F0A.toInt()
        tileTorch.text = if (torchOn) "Torch\nOn" else "Torch\nOff"
        tileTorch.setTextColor(if (torchOn) activeOrange else palette.textPrimary)
        bindTileWithSwipeUp(tileTorch, panel, dismissThresholdPx, touchSlop) {
            if (cameraIdWithFlash == null) {
                resolveFlashCamera()
            }
            val id = cameraIdWithFlash
            if (id == null) {
                Toast.makeText(this, "No camera flashlight found.", Toast.LENGTH_SHORT).show()
                return@bindTileWithSwipeUp
            }
            try {
                val cm = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return@bindTileWithSwipeUp
                val next = !torchOn
                cm.setTorchMode(id, next)
                torchOn = next
                updateTorchTileUi()
            } catch (_: Exception) {
                Toast.makeText(this, "Flashlight is currently in use.", Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(this, "Unable to change rotation lock.", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Grant Modify System Settings in KS Setup for auto-rotate.", Toast.LENGTH_SHORT).show()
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
        bindTileWithSwipeUp(root.findViewById(R.id.btnCcVoice), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(this, VoiceAssistantActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        bindTileWithSwipeUp(root.findViewById(R.id.btnCcLock), panel, dismissThresholdPx, touchSlop) {
            dismissControlCenterImmediate()
            startActivitySafe(Intent(this, KsLockScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        // Brightness slider
        val seekBright = root.findViewById<SeekBar>(R.id.seekBrightness)
        attachSeekBarTouchIsolation(seekBright)
        val curBright = try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        } catch (_: Exception) {
            128
        }.coerceIn(10, 255)
        seekBright.min = 10
        seekBright.max = 255
        seekBright.progress = curBright
        seekBright.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && Settings.System.canWrite(this@KsEdgeOverlayService)) {
                    try {
                        Settings.System.putInt(
                            contentResolver,
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                        )
                        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, p.coerceIn(10, 255))
                    } catch (_: Exception) {
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                if (!Settings.System.canWrite(this@KsEdgeOverlayService)) {
                    val actual = try {
                        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, curBright)
                    } catch (_: Exception) {
                        curBright
                    }.coerceIn(10, 255)
                    sb?.progress = actual
                    Toast.makeText(
                        this@KsEdgeOverlayService,
                        "Grant Modify System Settings in KS Setup for brightness.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })

        // Media volume slider
        val am = getSystemService(AUDIO_SERVICE) as? AudioManager
        val seekVol = root.findViewById<SeekBar>(R.id.seekVolume)
        attachSeekBarTouchIsolation(seekVol)
        if (am != null) {
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            seekVol.max = maxVol
            seekVol.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
            seekVol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        try {
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, p.coerceIn(0, maxVol), 0)
                        } catch (_: Exception) {
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
    }

    private fun startActivitySafe(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun dismissControlCenter() {
        val v = controlCenterView ?: return
        if (isDismissingCC) return
        isDismissingCC = true
        val panel = v.findViewById<View>(R.id.ccPanel)
        val density = resources.displayMetrics.density
        val fallbackH = (480f * density).toInt()
        val panelH = panel?.height?.takeIf { it > 0 } ?: fallbackH
        val targetY = -(panelH + 120f)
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

