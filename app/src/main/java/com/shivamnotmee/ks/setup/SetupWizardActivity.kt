package com.shivamnotmee.ks.setup

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.shivamnotmee.ks.cleaner.AppCacheInspector
import com.shivamnotmee.ks.controlcenter.KsEdgeOverlayService
import com.shivamnotmee.ks.core.KsPrefs
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.databinding.ActivitySetupWizardBinding
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService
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
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        }
        binding.btnStepOverlay.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }
        binding.btnStepAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnStepWriteSettings.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
        binding.btnStepUsageAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        binding.btnEnableKeyboard.setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        binding.btnSwitchKeyboard.setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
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

        applyTheme()
    }

    override fun onResume() {
        super.onResume()
        val palette = applyTheme()
        updateBadges(palette)
        refreshOverlay()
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
        binding.btnStepHome.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnStepOverlay, palette)
        KsTheme.stylePill(binding.btnStepAccessibility, palette)
        KsTheme.stylePill(binding.btnStepWriteSettings, palette)
        KsTheme.stylePill(binding.btnStepUsageAccess, palette)

        KsTheme.styleGlassCard(binding.cardKeyboard, palette)
        binding.tvKeyboardTitle.setTextColor(palette.textPrimary)
        KsTheme.stylePill(binding.btnEnableKeyboard, palette)
        binding.btnEnableKeyboard.setTextColor(palette.accentColor)
        KsTheme.stylePill(binding.btnSwitchKeyboard, palette)
        binding.btnSwitchKeyboard.setTextColor(palette.positiveColor)
        binding.swKbDark.setTextColor(palette.textPrimary)
        binding.swKbHaptics.setTextColor(palette.textPrimary)

        KsTheme.styleGlassCard(binding.cardGestures, palette)
        binding.tvGesturesTitle.setTextColor(palette.textPrimary)
        binding.swTopControlCenter.setTextColor(palette.textPrimary)
        binding.swBottomPill.setTextColor(palette.textPrimary)
        binding.swEdgeBack.setTextColor(palette.textPrimary)

        KsTheme.styleGlassCard(binding.cardTips, palette)
        binding.tvTipsBody.setTextColor(palette.textSecondary)

        return palette
    }

    private fun refreshOverlay() {
        if (Settings.canDrawOverlays(this)) {
            ContextCompat.startForegroundService(this, Intent(this, KsEdgeOverlayService::class.java))
            KsEdgeOverlayService.refreshOverlays(this)
        }
    }

    private fun updateBadges(palette: ThemePalette) {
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
    }
}
