package com.shivamnotmee.ks.controlcenter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.shivamnotmee.ks.R
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.gestures.GestureMath
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import com.shivamnotmee.ks.gestures.SwipeGesture
import com.shivamnotmee.ks.launcher.LauncherActivity
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.ui.LiquidGlassHelper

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
            val intent = Intent(context, KsEdgeOverlayService::class.java).apply {
                action = ACTION_OPEN_CC
            }
            context.startService(intent)
        }

        fun refreshOverlays(context: Context) {
            val intent = Intent(context, KsEdgeOverlayService::class.java).apply {
                action = ACTION_REFRESH
            }
            context.startService(intent)
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: KsPrefs
    private val edgeViews = ArrayList<View>()
    private var controlCenterView: View? = null
    private var torchOn = false
    private var cameraIdWithFlash: String? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = KsPrefs(this)
        startInForeground()
        resolveFlashCamera()
        rebuildEdgeTriggers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_OPEN_CC -> showControlCenter()
            ACTION_REFRESH -> rebuildEdgeTriggers()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeAllEdgeViews()
        dismissControlCenter()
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
        startForeground(42, notif)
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
        } catch (_: Exception) {
        }
    }

    private fun rebuildEdgeTriggers() {
        removeAllEdgeViews()
        if (!Settings.canDrawOverlays(this)) return

        val dm = resources.displayMetrics
        val density = dm.density
        val minSwipe = 24f * density

        if (prefs.topControlCenterEnabled) {
            // Top-Right Swipe Down -> iOS Control Center
            val topRight = View(this)
            attachSwipeListener(topRight, minSwipe) { gesture ->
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
            attachSwipeListener(topLeft, minSwipe) { gesture ->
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
            attachSwipeListener(pillContainer, minSwipe) { gesture ->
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
            val edgeHeight = (dm.heightPixels * 0.42f).toInt()

            val leftEdge = View(this)
            attachSwipeListener(leftEdge, minSwipe) { gesture ->
                if (gesture == SwipeGesture.RIGHT) {
                    leftEdge.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    KsGestureAccessibilityService.performBackAction()
                }
            }
            addEdgeView(leftEdge, edgeWidth, edgeHeight, Gravity.START or Gravity.CENTER_VERTICAL)

            val rightEdge = View(this)
            attachSwipeListener(rightEdge, minSwipe) { gesture ->
                if (gesture == SwipeGesture.LEFT) {
                    rightEdge.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    KsGestureAccessibilityService.performBackAction()
                }
            }
            addEdgeView(rightEdge, edgeWidth, edgeHeight, Gravity.END or Gravity.CENTER_VERTICAL)
        }
    }

    private fun attachSwipeListener(
        view: View,
        minSwipePx: Float,
        onGesture: (SwipeGesture) -> Unit
    ) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    downTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val g = GestureMath.classifySwipe(
                        dx = event.rawX - downX,
                        dy = event.rawY - downY,
                        durationMs = System.currentTimeMillis() - downTime,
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
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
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
        val root = LayoutInflater.from(this).inflate(R.layout.overlay_control_center, null)
        val panel = root.findViewById<View>(R.id.ccPanel)

        root.setOnClickListener { dismissControlCenter() }
        root.findViewById<View>(R.id.btnCloseCC).setOnClickListener { dismissControlCenter() }

        wireControlCenterTiles(root)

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

    private fun wireControlCenterTiles(root: View) {
        val tileWifi = root.findViewById<TextView>(R.id.tileWifi)
        val tileBt = root.findViewById<TextView>(R.id.tileBluetooth)
        val tileTorch = root.findViewById<TextView>(R.id.tileTorch)
        val tileRot = root.findViewById<TextView>(R.id.tileRotation)

        val wmSys = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        tileWifi.text = if (wmSys.isWifiEnabled) "Wi-Fi\nOn" else "Wi-Fi\nOff"
        tileWifi.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dismissControlCenter()
                startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                @Suppress("DEPRECATION")
                val next = !wmSys.isWifiEnabled
                @Suppress("DEPRECATION")
                wmSys.isWifiEnabled = next
                tileWifi.text = if (next) "Wi-Fi\nOn" else "Wi-Fi\nOff"
            }
        }

        val btAdapter = BluetoothAdapter.getDefaultAdapter()
        tileBt.text = if (btAdapter?.isEnabled == true) "Bluetooth\nOn" else "Bluetooth\nOff"
        tileBt.setOnClickListener {
            dismissControlCenter()
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        tileTorch.text = if (torchOn) "Torch\nOn" else "Torch\nOff"
        tileTorch.setOnClickListener {
            val id = cameraIdWithFlash ?: return@setOnClickListener
            try {
                val cm = getSystemService(CAMERA_SERVICE) as CameraManager
                torchOn = !torchOn
                cm.setTorchMode(id, torchOn)
                tileTorch.text = if (torchOn) "Torch\nOn" else "Torch\nOff"
                tileTorch.setTextColor(if (torchOn) 0xFFFF9F0A.toInt() else 0xFFFFFFFF.toInt())
            } catch (_: Exception) {
            }
        }

        tileRot.setOnClickListener {
            if (Settings.System.canWrite(this)) {
                val cur = Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
                val next = if (cur == 1) 0 else 1
                Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, next)
                tileRot.text = if (next == 1) "Rotate\nAuto" else "Rotate\nLocked"
            } else {
                dismissControlCenter()
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        root.findViewById<View>(R.id.tileCleanNow).setOnClickListener {
            dismissControlCenter()
            startActivity(Intent(this, CleanerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        root.findViewById<View>(R.id.tilePdfStudio).setOnClickListener {
            dismissControlCenter()
            startActivity(Intent(this, PdfStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        root.findViewById<View>(R.id.btnCcSettings).setOnClickListener {
            dismissControlCenter()
            startActivity(Intent(this, SetupWizardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        root.findViewById<View>(R.id.btnCcLock).setOnClickListener {
            dismissControlCenter()
            KsGestureAccessibilityService.performLockOrPowerAction()
        }

        // Brightness slider
        val seekBright = root.findViewById<SeekBar>(R.id.seekBrightness)
        val curBright = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        seekBright.progress = curBright.coerceIn(10, 255)
        seekBright.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && Settings.System.canWrite(this@KsEdgeOverlayService)) {
                    Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, p.coerceIn(10, 255))
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                if (!Settings.System.canWrite(this@KsEdgeOverlayService)) {
                    Toast.makeText(this@KsEdgeOverlayService, "Grant Modify System Settings in KS Setup for brightness.", Toast.LENGTH_SHORT).show()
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
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun dismissControlCenter() {
        val v = controlCenterView ?: return
        try {
            wm.removeView(v)
        } catch (_: Exception) {
        }
        controlCenterView = null
    }
}
