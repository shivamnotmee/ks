package com.shivamnotmee.ks.setup

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.shivamnotmee.ks.cleaner.AppCacheInspector
import com.shivamnotmee.ks.controlcenter.KsEdgeOverlayService
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.databinding.ActivitySetupWizardBinding
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
import com.shivamnotmee.ks.keyboard.KsInputMethodService
import com.shivamnotmee.ks.theme.ThemeWallpaperActivity

class SetupWizardActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupWizardBinding
    private lateinit var prefs: KsPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySetupWizardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = KsPrefs(this)

        binding.btnBackSetup.setOnClickListener { finish() }
        binding.btnOpenThemeStudio.setOnClickListener {
            startActivity(Intent(this, ThemeWallpaperActivity::class.java))
        }

        binding.btnStepHome.setOnClickListener {
            startSettingsSafe(Intent(Settings.ACTION_HOME_SETTINGS))
        }
        binding.btnStepOverlay.setOnClickListener {
            startSettingsSafe(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                ),
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            )
        }
        binding.btnStepAccessibility.setOnClickListener {
            startSettingsSafe(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnStepWriteSettings.setOnClickListener {
            startSettingsSafe(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                ),
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
            )
        }
        binding.btnStepUsageAccess.setOnClickListener {
            startSettingsSafe(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        binding.btnEnableKeyboard.setOnClickListener {
            startSettingsSafe(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        binding.btnSwitchKeyboard.setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }

        binding.swKbDark.isChecked = prefs.keyboardDarkMode
        binding.swKbDark.setOnCheckedChangeListener { _, checked -> prefs.keyboardDarkMode = checked }

        binding.swKbHaptics.isChecked = prefs.keyboardHaptics
        binding.swKbHaptics.setOnCheckedChangeListener { _, checked -> prefs.keyboardHaptics = checked }

        binding.swTopControlCenter.isChecked = prefs.topControlCenterEnabled
        binding.swTopControlCenter.setOnCheckedChangeListener { _, checked ->
            prefs.topControlCenterEnabled = checked
            refreshOverlay()
        }

        binding.swBottomPill.isChecked = prefs.bottomPillEnabled
        binding.swBottomPill.setOnCheckedChangeListener { _, checked ->
            prefs.bottomPillEnabled = checked
            refreshOverlay()
        }

        binding.swEdgeBack.isChecked = prefs.edgeGesturesEnabled
        binding.swEdgeBack.setOnCheckedChangeListener { _, checked ->
            prefs.edgeGesturesEnabled = checked
            refreshOverlay()
        }

        binding.swNotchPill.isChecked = prefs.notchPillEnabled
        binding.swNotchPill.setOnCheckedChangeListener { _, checked ->
            prefs.notchPillEnabled = checked
            refreshOverlay()
        }

        binding.swLockOnWake.isChecked = KsTheme.isLockScreenOnWakeEnabled(this)
        binding.swLockOnWake.setOnCheckedChangeListener { _, checked ->
            KsTheme.setLockScreenOnWakeEnabled(this, checked)
        }

        binding.btnSetLockPin.setOnClickListener { promptSetLockPin() }
        binding.btnOpenVoiceSetup.setOnClickListener {
            startActivity(Intent(this, com.shivamnotmee.ks.voice.VoiceAssistantActivity::class.java))
        }

        val palette = applyTheme()
        updateBadges(palette)
    }

    private fun promptSetLockPin() {
        val input = android.widget.EditText(this).apply {
            hint = "4–6 digit PIN (empty clears PIN)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("KS Lock Screen Passcode")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val pin = input.text.toString().filter { it.isDigit() }.take(6)
                KsTheme.setLockPin(this, pin)
                Toast.makeText(
                    this,
                    if (pin.isEmpty()) "Lock Screen PIN cleared (swipe to unlock)." else "Lock Screen PIN updated.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        val palette = applyTheme()
        updateBadges(palette)
        refreshOverlay()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isFinishing && !isDestroyed) {
            updateBadges(KsTheme.getPalette(this))
        }
    }

    private fun startSettingsSafe(primary: Intent, fallback: Intent? = null) {
        try {
            startActivity(primary)
        } catch (_: Exception) {
            try {
                startActivity(fallback ?: Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Open Android Settings to configure this option.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyTheme(): ThemePalette {
        val palette = KsTheme.getPalette(this)
        KsTheme.applyWindowChrome(this, palette, solidBackground = true)

        binding.setupRoot.setBackgroundColor(palette.backgroundColor)
        KsTheme.stylePill(binding.btnBackSetup, palette)
        binding.btnBackSetup.setTextColor(palette.accentColor)
        binding.tvSetupTitle.setTextColor(palette.textPrimary)

        KsTheme.stylePill(binding.btnOpenThemeStudio, palette)
        binding.btnOpenThemeStudio.setTextColor(palette.accentColor)
        binding.btnOpenThemeStudio.text = "Theme: ${palette.mode.displayName}"

        KsTheme.styleGlassCard(binding.cardPermissions, palette)
        binding.tvPermissionsTitle.setTextColor(palette.textPrimary)

        KsTheme.stylePill(binding.btnStepHome, palette)
        KsTheme.stylePill(binding.btnStepOverlay, palette)
        KsTheme.stylePill(binding.btnStepAccessibility, palette)
        KsTheme.stylePill(binding.btnStepWriteSettings, palette)
        KsTheme.stylePill(binding.btnStepUsageAccess, palette)

        KsTheme.styleGlassCard(binding.cardKeyboard, palette)
        binding.tvKeyboardTitle.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnEnableKeyboard, palette)
        KsTheme.stylePill(binding.btnSwitchKeyboard, palette)
        KsTheme.styleSwitch(binding.swKbDark, palette)
        KsTheme.styleSwitch(binding.swKbHaptics, palette)

        KsTheme.styleGlassCard(binding.cardGestures, palette)
        binding.tvGesturesTitle.setTextColor(palette.textPrimary)
        KsTheme.styleSwitch(binding.swTopControlCenter, palette)
        KsTheme.styleSwitch(binding.swBottomPill, palette)
        KsTheme.styleSwitch(binding.swEdgeBack, palette)
        KsTheme.styleSwitch(binding.swNotchPill, palette)
        KsTheme.styleSwitch(binding.swLockOnWake, palette)
        KsTheme.stylePill(binding.btnSetLockPin, palette)
        binding.btnSetLockPin.setTextColor(palette.accentColor)
        KsTheme.stylePill(binding.btnOpenVoiceSetup, palette)
        binding.btnOpenVoiceSetup.setTextColor(palette.positiveColor)

        KsTheme.styleGlassCard(binding.cardTips, palette)
        binding.tvTipsTitle.setTextColor(if (palette.isLight) 0xFFB45309.toInt() else 0xFFFF9F0A.toInt())
        binding.tvTipsBody.setTextColor(palette.textSecondary)

        return palette
    }

    private fun refreshOverlay() {
        if (Settings.canDrawOverlays(this)) {
            KsEdgeOverlayService.refreshOverlays(this)
        }
    }

    private fun isDefaultHomeLauncher(): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.resolveActivity(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolved?.activityInfo?.packageName == packageName
    }

    private fun isKeyboardEnabled(): Boolean {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        val expectedComponent = ComponentName(this, KsInputMethodService::class.java)
        return try {
            imm.enabledInputMethodList.any {
                it.component == expectedComponent || it.packageName == packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isKeyboardActive(): Boolean {
        return try {
            val defaultIme = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            ).orEmpty()
            val expectedComponent = ComponentName(this, KsInputMethodService::class.java)
            defaultIme == expectedComponent.flattenToShortString() ||
                defaultIme == expectedComponent.flattenToString() ||
                defaultIme.startsWith("$packageName/")
        } catch (_: Exception) {
            false
        }
    }

    private fun updateBadges(palette: ThemePalette) {
        val homeOk = isDefaultHomeLauncher()
        binding.btnStepHome.text =
            if (homeOk) "✓ 1. Default Home Launcher (Active)" else "1. Set KS as Default Home Launcher"
        binding.btnStepHome.setTextColor(if (homeOk) palette.positiveColor else palette.textPrimary)

        val overlayOk = Settings.canDrawOverlays(this)
        binding.btnStepOverlay.text =
            if (overlayOk) "✓ 2. Top Control Center Overlay (Active)" else "2. Allow Top Control Center Overlay"
        binding.btnStepOverlay.setTextColor(if (overlayOk) palette.positiveColor else palette.textPrimary)

        val accOk = KsGestureAccessibilityService.isRunning()
        binding.btnStepAccessibility.text =
            if (accOk) "✓ 3. iOS Gestures Accessibility (Active)" else "3. Enable iOS Gestures Accessibility"
        binding.btnStepAccessibility.setTextColor(if (accOk) palette.positiveColor else palette.textPrimary)

        val writeOk = Settings.System.canWrite(this)
        binding.btnStepWriteSettings.text =
            if (writeOk) "✓ 4. Control Center Brightness (Active)" else "4. Allow Control Center Brightness"
        binding.btnStepWriteSettings.setTextColor(if (writeOk) palette.positiveColor else palette.textPrimary)

        val usageOk = AppCacheInspector.hasUsageStatsPermission(this)
        binding.btnStepUsageAccess.text =
            if (usageOk) "✓ 5. App Cache Size Reader (Active)" else "5. Allow App Cache Size Reader"
        binding.btnStepUsageAccess.setTextColor(if (usageOk) palette.positiveColor else palette.textPrimary)

        val kbEnabled = isKeyboardEnabled()
        binding.btnEnableKeyboard.text =
            if (kbEnabled) "✓ KS Keyboard Enabled" else "1. Enable Keyboard"
        binding.btnEnableKeyboard.setTextColor(if (kbEnabled) palette.positiveColor else palette.accentColor)

        val kbActive = isKeyboardActive()
        binding.btnSwitchKeyboard.text =
            if (kbActive) "✓ KS Keyboard Active" else "2. Select KS Keyboard"
        binding.btnSwitchKeyboard.setTextColor(
            when {
                kbActive -> palette.positiveColor
                kbEnabled -> palette.accentColor
                else -> palette.textSecondary
            }
        )
    }
}
