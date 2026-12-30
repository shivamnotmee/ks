package com.shivamnotmee.ks.lockscreen

import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.cleaner.AppCacheInspector
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.databinding.ActivityLockScreenBinding
import com.shivamnotmee.ks.theme.WallpaperEngine
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import com.shivamnotmee.ks.voice.VoiceAssistantActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class KsLockScreenActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLockScreenBinding
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var wallpaperBitmap: Bitmap? = null
    private var torchOn = false
    private var flashCameraId: String? = null
    private var enteredPin = StringBuilder()

    private val ticker = object : Runnable {
        override fun run() {
            updateClockAndStats()
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }

        binding = ActivityLockScreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        KsTheme.applySafeSystemBarPadding(binding.lockContent, extraTopDp = 6f, extraBottomDp = 8f)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Stay locked on back press unless unlocked
            }
        })

        resolveFlashCamera()
        setupListeners()
        buildPinPad()
        applyThemeAndWallpaper()
    }

    override fun onResume() {
        super.onResume()
        applyThemeAndWallpaper()
        updateClockAndStats()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        bgExecutor.shutdownNow()
        binding.ivLockWallpaper.setImageDrawable(null)
        wallpaperBitmap?.let { if (!it.isRecycled) it.recycle() }
        wallpaperBitmap = null
        super.onDestroy()
    }

    private fun resolveFlashCamera() {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                    flashCameraId = id
                    break
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun setupListeners() {
        binding.chipLockVoice.setOnClickListener {
            unlockAndOpen(Intent(this, VoiceAssistantActivity::class.java))
        }
        binding.lockInfoCard.setOnClickListener {
            unlockAndOpen(Intent(this, CleanerActivity::class.java))
        }
        binding.btnLockTorch.setOnClickListener {
            val id = flashCameraId ?: return@setOnClickListener
            try {
                val cm = getSystemService(CAMERA_SERVICE) as CameraManager
                torchOn = !torchOn
                cm.setTorchMode(id, torchOn)
                val palette = KsTheme.getPalette(this)
                KsTheme.stylePill(
                    binding.btnLockTorch,
                    palette,
                    fillColor = if (torchOn) palette.accentColor else palette.pillColor
                )
            } catch (_: Exception) {
                Toast.makeText(this, "Flashlight unavailable", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnLockCamera.setOnClickListener {
            try {
                startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            } catch (_: Exception) {
                Toast.makeText(this, "Camera app not found", Toast.LENGTH_SHORT).show()
            }
        }

        // Swipe up anywhere on lockContent to unlock
        var downY = 0f
        var dragging = false
        val threshold = 96f * resources.displayMetrics.density
        binding.lockContent.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    dragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (dy < -18f) {
                        dragging = true
                        v.translationY = dy.coerceAtMost(0f)
                        v.alpha = (1f + dy / (threshold * 2.4f)).coerceIn(0.35f, 1f)
                    }
                    dragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = event.rawY - downY
                    if (dragging && dy <= -threshold) {
                        tryUnlockOrShowPin()
                    } else if (dragging) {
                        LiquidGlassHelper.springTranslateY(v, 0f)
                        v.animate().alpha(1f).setDuration(140L).start()
                    }
                    dragging = false
                    false
                }
                else -> false
            }
        }
    }

    private fun tryUnlockOrShowPin() {
        val requiredPin = KsTheme.getLockPin(this)
        if (requiredPin.isEmpty()) {
            finish()
            return
        }
        binding.lockContent.translationY = 0f
        binding.lockContent.alpha = 1f
        binding.lockPinPanel.visibility = View.VISIBLE
        enteredPin.clear()
        updatePinDots()
    }

    private fun unlockAndOpen(target: Intent) {
        if (KsTheme.getLockPin(this).isEmpty()) {
            startActivity(target)
            finish()
        } else {
            tryUnlockOrShowPin()
        }
    }

    private fun buildPinPad() {
        val labels = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Cancel", "0", "⌫")
        val d = resources.displayMetrics.density
        binding.pinGrid.removeAllViews()
        for (lbl in labels) {
            val btn = TextView(this).apply {
                text = lbl
                gravity = Gravity.CENTER
                textSize = if (lbl.length > 1) 12f else 18f
                paint.isFakeBoldText = true
                val lp = GridLayout.LayoutParams().apply {
                    width = (68 * d).toInt()
                    height = (44 * d).toInt()
                    setMargins((5 * d).toInt(), (4 * d).toInt(), (5 * d).toInt(), (4 * d).toInt())
                }
                layoutParams = lp
                setOnClickListener { onPinKey(lbl) }
            }
            binding.pinGrid.addView(btn)
        }
    }

    private fun onPinKey(lbl: String) {
        val requiredPin = KsTheme.getLockPin(this)
        when (lbl) {
            "Cancel" -> {
                enteredPin.clear()
                binding.lockPinPanel.visibility = View.GONE
            }
            "⌫" -> {
                if (enteredPin.isNotEmpty()) {
                    enteredPin.deleteCharAt(enteredPin.length - 1)
                }
            }
            else -> {
                if (enteredPin.length < 6) {
                    enteredPin.append(lbl)
                }
                if (enteredPin.toString() == requiredPin) {
                    finish()
                    return
                } else if (enteredPin.length >= requiredPin.length) {
                    Toast.makeText(this, "Wrong passcode", Toast.LENGTH_SHORT).show()
                    enteredPin.clear()
                }
            }
        }
        updatePinDots()
    }

    private fun updatePinDots() {
        val requiredLen = KsTheme.getLockPin(this).length.coerceAtLeast(4)
        binding.tvPinDots.text = (0 until requiredLen).joinToString(" ") { idx ->
            if (idx < enteredPin.length) "●" else "○"
        }
    }

    private fun applyThemeAndWallpaper() {
        val palette = KsTheme.getPalette(this)
        KsTheme.applyWindowChrome(this, palette, solidBackground = false)
        binding.lockScreenRoot.setBackgroundColor(palette.backgroundColor)

        KsTheme.stylePill(binding.lockNotchPill, palette)
        binding.tvLockPill.setTextColor(palette.textPrimary)
        binding.tvLockDate.setTextColor(palette.textPrimary)
        binding.tvLockClock.setTextColor(palette.textPrimary)

        KsTheme.styleGlassCard(binding.chipLockBattery, palette, 16f)
        KsTheme.styleGlassCard(binding.chipLockRam, palette, 16f)
        KsTheme.styleGlassCard(binding.chipLockVoice, palette, 16f)
        binding.chipLockBattery.setTextColor(palette.textPrimary)
        binding.chipLockRam.setTextColor(palette.textPrimary)
        binding.chipLockVoice.setTextColor(palette.accentColor)

        KsTheme.styleGlassCard(binding.lockInfoCard, palette, 20f)
        binding.tvLockCardTitle.setTextColor(palette.textPrimary)
        binding.tvLockCardSub.setTextColor(palette.textSecondary)

        KsTheme.styleGlassCard(binding.lockPinPanel, palette, 22f)
        binding.tvPinPrompt.setTextColor(palette.textPrimary)
        binding.tvPinDots.setTextColor(palette.textPrimary)
        for (i in 0 until binding.pinGrid.childCount) {
            val child = binding.pinGrid.getChildAt(i)
            if (child is TextView) {
                KsTheme.stylePill(child, palette)
                child.setTextColor(palette.textPrimary)
            }
        }

        KsTheme.stylePill(binding.btnLockTorch, palette)
        KsTheme.stylePill(binding.btnLockCamera, palette)
        binding.tvSwipeUnlockHint.setTextColor(palette.textSecondary)
        KsTheme.stylePill(
            binding.lockHomeBar,
            palette,
            fillColor = if (palette.isLight) 0x99111114.toInt() else 0xCCFFFFFF.toInt(),
            strokeColor = 0x00000000
        )

        val appCtx = applicationContext
        if (!bgExecutor.isShutdown) {
            bgExecutor.execute {
                val bmp = WallpaperEngine.loadActiveWallpaper(appCtx, 720, 1520)
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        if (!bmp.isRecycled) bmp.recycle()
                        return@runOnUiThread
                    }
                    val old = wallpaperBitmap
                    wallpaperBitmap = bmp
                    binding.ivLockWallpaper.setImageBitmap(bmp)
                    if (old != null && old !== bmp && !old.isRecycled) old.recycle()
                }
            }
        }
    }

    private fun updateClockAndStats() {
        val now = Date()
        binding.tvLockClock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        binding.tvLockDate.text = SimpleDateFormat("EEEE, MMM dd", Locale.getDefault()).format(now)

        val batIntent = try {
            ContextCompat.registerReceiver(
                this,
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
            null
        }
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        binding.chipLockBattery.text = "⚡ $pct%"

        if (!bgExecutor.isShutdown) {
            val appCtx = applicationContext
            bgExecutor.execute {
                val h = AppCacheInspector.getDeviceHealth(appCtx)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.chipLockRam.text = "${FormatUtils.formatBytes(h.availableRamBytes)} RAM"
                    binding.tvLockCardSub.text =
                        "${FormatUtils.formatBytes(h.freeStorageBytes)} free · Swipe up to unlock"
                }
            }
        }
    }
}
