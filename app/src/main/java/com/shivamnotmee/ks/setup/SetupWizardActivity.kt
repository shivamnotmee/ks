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
import com.shivamnotmee.ks.databinding.ActivitySetupWizardBinding
import com.shivamnotmee.ks.gestures.KsGestureAccessibilityService

class SetupWizardActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupWizardBinding
    private lateinit var prefs: KsPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySetupWizardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = KsPrefs(this)

        binding.btnBackSetup.setOnClickListener { finish() }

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
    }

    override fun onResume() {
        super.onResume()
        updateBadges()
        refreshOverlay()
    }

    private fun refreshOverlay() {
        if (Settings.canDrawOverlays(this)) {
            ContextCompat.startForegroundService(this, Intent(this, KsEdgeOverlayService::class.java))
            KsEdgeOverlayService.refreshOverlays(this)
        }
    }

    private fun updateBadges() {
        val overlayOk = Settings.canDrawOverlays(this)
        binding.btnStepOverlay.text =
            if (overlayOk) "✓ 2. Top Control Center Overlay (Active)" else "2. Allow Top Control Center Overlay"
        binding.btnStepOverlay.setTextColor(if (overlayOk) 0xFF30D158.toInt() else 0xFFFFFFFF.toInt())

        val accOk = KsGestureAccessibilityService.isRunning()
        binding.btnStepAccessibility.text =
            if (accOk) "✓ 3. iOS Gestures Accessibility (Active)" else "3. Enable iOS Gestures Accessibility"
        binding.btnStepAccessibility.setTextColor(if (accOk) 0xFF30D158.toInt() else 0xFFFFFFFF.toInt())

        val writeOk = Settings.System.canWrite(this)
        binding.btnStepWriteSettings.text =
            if (writeOk) "✓ 4. Control Center Brightness (Active)" else "4. Allow Control Center Brightness"
        binding.btnStepWriteSettings.setTextColor(if (writeOk) 0xFF30D158.toInt() else 0xFFFFFFFF.toInt())

        val usageOk = AppCacheInspector.hasUsageStatsPermission(this)
        binding.btnStepUsageAccess.text =
            if (usageOk) "✓ 5. App Cache Size Reader (Active)" else "5. Allow App Cache Size Reader"
        binding.btnStepUsageAccess.setTextColor(if (usageOk) 0xFF30D158.toInt() else 0xFFFFFFFF.toInt())
    }
}
