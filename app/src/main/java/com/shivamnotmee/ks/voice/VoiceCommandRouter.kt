package com.shivamnotmee.ks.voice

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.cleaner.AppCacheInspector
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.controlcenter.KsEdgeOverlayService
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.core.KsIconStyle
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import com.shivamnotmee.ks.launcher.LauncherAppEntry
import com.shivamnotmee.ks.launcher.LauncherAppRepository
import com.shivamnotmee.ks.lockscreen.KsLockScreenActivity
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.theme.ThemeWallpaperActivity
import java.util.Locale

enum class VoiceCommandType {
    OPEN_APP,
    CLEAN_CACHE,
    MEMORY_RELIEF,
    TOGGLE_WIFI,
    TOGGLE_BLUETOOTH,
    TOGGLE_TORCH,
    TOGGLE_ROTATE,
    SET_BRIGHTNESS,
    ADJUST_VOLUME,
    SET_THEME,
    SET_ICON_STYLE,
    NAV_HOME,
    NAV_BACK,
    NAV_RECENTS,
    NAV_NOTIFICATIONS,
    OPEN_CONTROL_CENTER,
    LOCK_SCREEN,
    OPEN_CAMERA,
    CALL_NUMBER,
    WEB_SEARCH,
    READ_STATUS,
    UNKNOWN
}

data class ParsedVoiceCommand(
    val type: VoiceCommandType,
    val target: String = "",
    val flag: Boolean? = null,
    val value: Int? = null
)

object VoiceCommandRouter {

    fun parseCommand(raw: String): ParsedVoiceCommand {
        val text = raw.trim().lowercase(Locale.US)
        if (text.isEmpty()) return ParsedVoiceCommand(VoiceCommandType.UNKNOWN)

        val turnOn = text.contains(" on") || text.startsWith("enable") || text.startsWith("turn on")
        val turnOff = text.contains(" off") || text.startsWith("disable") || text.startsWith("turn off")
        val desiredBool: Boolean? = when {
            turnOn && !turnOff -> true
            turnOff && !turnOn -> false
            else -> null
        }

        return when {
            text.contains("lock") && (text.contains("screen") || text.contains("phone") || text == "lock") ->
                ParsedVoiceCommand(VoiceCommandType.LOCK_SCREEN)
            text.contains("control center") || text.contains("quick settings") ->
                ParsedVoiceCommand(VoiceCommandType.OPEN_CONTROL_CENTER)
            text.contains("notification") ->
                ParsedVoiceCommand(VoiceCommandType.NAV_NOTIFICATIONS)
            text.contains("recent") ->
                ParsedVoiceCommand(VoiceCommandType.NAV_RECENTS)
            text == "go home" || text == "home" || text == "home screen" ->
                ParsedVoiceCommand(VoiceCommandType.NAV_HOME)
            text == "go back" || text == "back" ->
                ParsedVoiceCommand(VoiceCommandType.NAV_BACK)
            text.contains("clean") || text.contains("junk") || text.contains("free space") || text.contains("temp file") ->
                ParsedVoiceCommand(VoiceCommandType.CLEAN_CACHE)
            text.contains("speed up") || text.contains("memory") || text.contains("boost") || text.contains("ram relief") ->
                ParsedVoiceCommand(VoiceCommandType.MEMORY_RELIEF)
            text.contains("torch") || text.contains("flashlight") || text.contains("flash light") ->
                ParsedVoiceCommand(VoiceCommandType.TOGGLE_TORCH, flag = desiredBool)
            text.contains("wifi") || text.contains("wi-fi") ->
                ParsedVoiceCommand(VoiceCommandType.TOGGLE_WIFI, flag = desiredBool)
            text.contains("bluetooth") ->
                ParsedVoiceCommand(VoiceCommandType.TOGGLE_BLUETOOTH, flag = desiredBool)
            text.contains("rotate") ->
                ParsedVoiceCommand(VoiceCommandType.TOGGLE_ROTATE, flag = desiredBool)
            text.contains("brightness") || text.contains("dim screen") -> {
                val num = Regex("\\d+").find(text)?.value?.toIntOrNull()?.coerceIn(5, 100)
                val pct = when {
                    num != null -> num
                    text.contains("max") || text.contains("full") -> 100
                    text.contains("dim") || text.contains("low") || text.contains("min") -> 15
                    else -> 65
                }
                ParsedVoiceCommand(VoiceCommandType.SET_BRIGHTNESS, value = pct)
            }
            text.contains("volume") || text.contains("mute") -> {
                val delta = when {
                    text.contains("mute") -> -100
                    text.contains("max") -> 100
                    text.contains("down") || text.contains("lower") -> -2
                    else -> 2
                }
                ParsedVoiceCommand(VoiceCommandType.ADJUST_VOLUME, value = delta)
            }
            text.contains("theme") || text.contains("creamy") || text.contains("white mode") || text.contains("black mode") -> {
                val mode = when {
                    text.contains("cream") -> "CREAMY"
                    text.contains("white") || text.contains("light") -> "WHITE"
                    else -> "BLACK"
                }
                ParsedVoiceCommand(VoiceCommandType.SET_THEME, target = mode)
            }
            text.contains("icon") -> {
                val style = when {
                    text.contains("clear") || text.contains("glass") -> "CLEAR"
                    text.contains("dark") -> "DARK"
                    text.contains("tint") -> "TINTED"
                    else -> "CLASSIC"
                }
                ParsedVoiceCommand(VoiceCommandType.SET_ICON_STYLE, target = style)
            }
            text.contains("battery") || text.contains("storage") || text.contains("ram") || text.contains("status") ->
                ParsedVoiceCommand(VoiceCommandType.READ_STATUS)
            text.startsWith("call ") ->
                ParsedVoiceCommand(VoiceCommandType.CALL_NUMBER, target = text.removePrefix("call ").trim())
            text.startsWith("search ") || text.startsWith("google ") -> {
                val q = text.removePrefix("search ").removePrefix("google ").trim()
                ParsedVoiceCommand(VoiceCommandType.WEB_SEARCH, target = q)
            }
            text == "camera" || text == "open camera" || text == "take photo" ->
                ParsedVoiceCommand(VoiceCommandType.OPEN_CAMERA)
            text.startsWith("open ") || text.startsWith("launch ") || text.startsWith("start ") -> {
                val app = text.removePrefix("open ").removePrefix("launch ").removePrefix("start ").trim()
                ParsedVoiceCommand(VoiceCommandType.OPEN_APP, target = app)
            }
            else -> ParsedVoiceCommand(VoiceCommandType.OPEN_APP, target = text)
        }
    }

    fun execute(context: Context, rawText: String, installedApps: List<LauncherAppEntry>): String {
        val cmd = parseCommand(rawText)
        return when (cmd.type) {
            VoiceCommandType.LOCK_SCREEN -> {
                context.startActivity(Intent(context, KsLockScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Locking screen."
            }
            VoiceCommandType.OPEN_CONTROL_CENTER -> {
                if (Settings.canDrawOverlays(context)) {
                    KsEdgeOverlayService.openControlCenter(context)
                    "Opening Control Center."
                } else {
                    "Grant Overlay permission in KS Setup for Control Center."
                }
            }
            VoiceCommandType.NAV_HOME -> {
                if (KsGestureAccessibilityService.performHomeAction()) "Going home." else "Enable KS Accessibility for navigation."
            }
            VoiceCommandType.NAV_BACK -> {
                if (KsGestureAccessibilityService.performBackAction()) "Going back." else "Enable KS Accessibility for navigation."
            }
            VoiceCommandType.NAV_RECENTS -> {
                if (KsGestureAccessibilityService.performRecentsAction()) "Opening recent apps." else "Enable KS Accessibility for navigation."
            }
            VoiceCommandType.NAV_NOTIFICATIONS -> {
                if (KsGestureAccessibilityService.performNotificationsAction()) "Opening notifications." else "Enable KS Accessibility for notifications."
            }
            VoiceCommandType.CLEAN_CACHE -> {
                val freed = (context.applicationContext as? KsApplication)?.trimMemoryRelief() ?: 0L
                context.startActivity(Intent(context, CleanerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Purged KS cache (${FormatUtils.formatBytes(freed)}) and opened Speed Cleaner."
            }
            VoiceCommandType.MEMORY_RELIEF -> {
                val freed = (context.applicationContext as? KsApplication)?.trimMemoryRelief() ?: 0L
                val h = AppCacheInspector.getDeviceHealth(context)
                "Memory relief complete (${FormatUtils.formatBytes(freed)} purged). ${FormatUtils.formatBytes(h.availableRamBytes)} RAM free."
            }
            VoiceCommandType.TOGGLE_TORCH -> toggleTorch(context, cmd.flag)
            VoiceCommandType.TOGGLE_WIFI -> toggleWifi(context, cmd.flag)
            VoiceCommandType.TOGGLE_BLUETOOTH -> {
                val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val state = try { bm?.adapter?.isEnabled == true } catch (_: SecurityException) { false }
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Bluetooth is currently ${if (state) "on" else "off"}. Opened Bluetooth settings."
            }
            VoiceCommandType.TOGGLE_ROTATE -> {
                if (Settings.System.canWrite(context)) {
                    val cur = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
                    val next = cmd.flag?.let { if (it) 1 else 0 } ?: if (cur == 1) 0 else 1
                    Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, next)
                    if (next == 1) "Auto-rotate enabled." else "Auto-rotate locked."
                } else {
                    context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Opened Display settings for Auto-Rotate."
                }
            }
            VoiceCommandType.SET_BRIGHTNESS -> {
                val pct = (cmd.value ?: 65).coerceIn(5, 100)
                if (Settings.System.canWrite(context)) {
                    val val255 = ((pct / 100f) * 255f).toInt().coerceIn(10, 255)
                    Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, val255)
                    "Brightness set to $pct%."
                } else {
                    "Grant Modify System Settings in KS Setup to change brightness."
                }
            }
            VoiceCommandType.ADJUST_VOLUME -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val delta = cmd.value ?: 2
                val next = when {
                    delta <= -100 -> 0
                    delta >= 100 -> max
                    else -> (cur + delta).coerceIn(0, max)
                }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, next, AudioManager.FLAG_SHOW_UI)
                "Media volume set to $next of $max."
            }
            VoiceCommandType.SET_THEME -> {
                val mode = KsThemeMode.fromName(cmd.target)
                KsTheme.setThemeMode(context, mode)
                KsTheme.setWallpaperPresetName(context, KsTheme.defaultPresetNameFor(mode))
                KsTheme.setCustomWallpaperEnabled(context, false)
                KsTheme.bumpWallpaperVersion(context)
                if (Settings.canDrawOverlays(context)) KsEdgeOverlayService.refreshOverlays(context)
                "Switched theme to ${mode.displayName}."
            }
            VoiceCommandType.SET_ICON_STYLE -> {
                val style = KsIconStyle.fromName(cmd.target)
                KsTheme.setIconStyle(context, style)
                (context.applicationContext as? KsApplication)?.iconCache?.evictAll()
                "Updated icon style to ${style.displayName}."
            }
            VoiceCommandType.READ_STATUS -> {
                val h = AppCacheInspector.getDeviceHealth(context)
                val bat = try {
                    ContextCompat.registerReceiver(context, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
                } catch (_: Exception) { null }
                val lvl = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (lvl >= 0 && scale > 0) (lvl * 100) / scale else 100
                "Battery $pct%, ${FormatUtils.formatBytes(h.availableRamBytes)} RAM free, ${FormatUtils.formatBytes(h.freeStorageBytes)} storage free."
            }
            VoiceCommandType.OPEN_CAMERA -> {
                context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opening Camera."
            }
            VoiceCommandType.CALL_NUMBER -> {
                val digits = cmd.target.filter { it.isDigit() || it == '+' }
                if (digits.isEmpty()) return "Say a phone number after Call."
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opening dialer for $digits."
            }
            VoiceCommandType.WEB_SEARCH -> {
                val q = Uri.encode(cmd.target)
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Searching for ${cmd.target}."
            }
            VoiceCommandType.OPEN_APP -> openTargetApp(context, cmd.target, installedApps)
            VoiceCommandType.UNKNOWN -> "Sorry, I didn't recognize that command."
        }
    }

    private fun openTargetApp(context: Context, query: String, installedApps: List<LauncherAppEntry>): String {
        val q = query.trim().lowercase(Locale.US)
        when {
            q.contains("pdf") -> {
                context.startActivity(Intent(context, PdfStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening KS PDF Studio."
            }
            q.contains("theme") || q.contains("wallpaper") -> {
                context.startActivity(Intent(context, ThemeWallpaperActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening KS Themes & Wallpaper."
            }
            q.contains("setup") -> {
                context.startActivity(Intent(context, SetupWizardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening KS Setup."
            }
            q.contains("cleaner") || q.contains("clean") -> {
                context.startActivity(Intent(context, CleanerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening KS Speed & Cleaner."
            }
            q == "settings" -> {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening Settings."
            }
        }
        val match = installedApps.firstOrNull { it.label.lowercase(Locale.US) == q }
            ?: installedApps.firstOrNull { it.label.lowercase(Locale.US).contains(q) }
            ?: installedApps.firstOrNull { it.packageName.lowercase(Locale.US).contains(q) }
        return if (match != null) {
            LauncherAppRepository.launch(context, match)
            "Opening ${match.label}."
        } else {
            "No app matching \"$query\" found."
        }
    }

    private fun toggleTorch(context: Context, desired: Boolean?): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "No camera flash found."
            val next = desired ?: true
            cm.setTorchMode(id, next)
            if (next) "Flashlight turned on." else "Flashlight turned off."
        } catch (_: Exception) {
            "Unable to toggle flashlight."
        }
    }

    private fun toggleWifi(context: Context, desired: Boolean?): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opened Wi-Fi panel."
        } else {
            @Suppress("DEPRECATION")
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val next = desired ?: !wm.isWifiEnabled
            @Suppress("DEPRECATION")
            wm.isWifiEnabled = next
            if (next) "Wi-Fi turned on." else "Wi-Fi turned off."
        }
    }
}
