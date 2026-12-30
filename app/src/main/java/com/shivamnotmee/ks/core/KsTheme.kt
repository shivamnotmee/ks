package com.shivamnotmee.ks.core

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

enum class KsThemeMode(val displayName: String, val subtitle: String) {
    BLACK("Black", "OLED Midnight"),
    WHITE("White", "Pure iOS Light"),
    CREAMY("Creamy", "Warm Aesthetic");

    companion object {
        fun fromName(name: String?): KsThemeMode {
            if (name.isNullOrBlank()) return BLACK
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BLACK
        }
    }
}

enum class KsIconStyle(val displayName: String) {
    CLASSIC("Classic"),
    DARK("Dark"),
    CLEAR("Clear Glass"),
    TINTED("Tinted");

    companion object {
        fun fromName(name: String?): KsIconStyle {
            if (name.isNullOrBlank()) return CLASSIC
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: CLASSIC
        }
    }
}

/**
 * Pure-Kotlin color & glass surface tokens for instantaneous runtime theming.
 */
data class ThemePalette(
    val mode: KsThemeMode,
    val backgroundColor: Int,
    val backgroundSecondaryColor: Int,
    val glassCardColor: Int,
    val dockColor: Int,
    val pillColor: Int,
    val searchBarColor: Int,
    val spotlightOverlayColor: Int,
    val strokeColor: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accentColor: Int,
    val positiveColor: Int,
    val isLight: Boolean
)

/**
 * Zero-XML, zero-disk-cache Theme & Wallpaper preference store + GradientDrawable stylers.
 */
object KsTheme {

    const val PREFS_NAME = "ks_theme_prefs"

    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_WALLPAPER_PRESET = "wallpaper_preset"
    private const val KEY_USE_CUSTOM_PHOTO = "use_custom_photo"
    private const val KEY_BLUR_ENABLED = "wallpaper_blur_enabled"
    private const val KEY_WALLPAPER_VERSION = "wallpaper_version"
    private const val KEY_LAUNCHER_WALLPAPER_ENABLED = "launcher_wallpaper_enabled"
    private const val KEY_ICON_STYLE = "icon_style"
    private const val KEY_IOS_ICON_PACK = "ios_icon_pack_enabled"
    private const val KEY_LARGE_ICONS = "large_icons_enabled"
    private const val KEY_GLASS_OPACITY = "liquid_glass_opacity"
    private const val KEY_LOCK_ON_WAKE = "lock_screen_on_wake"
    private const val KEY_LOCK_PIN = "lock_screen_pin"

    private val BLACK_PALETTE = ThemePalette(
        mode = KsThemeMode.BLACK,
        backgroundColor = 0xFF0B0B0F.toInt(),
        backgroundSecondaryColor = 0xFF000000.toInt(),
        glassCardColor = 0xCC1B1B20.toInt(),
        dockColor = 0xB81E1E24.toInt(),
        pillColor = 0xEB141418.toInt(),
        searchBarColor = 0x992A2A32.toInt(),
        spotlightOverlayColor = 0xEB0E0E14.toInt(),
        strokeColor = 0x38FFFFFF.toInt(),
        textPrimary = 0xFFFFFFFF.toInt(),
        textSecondary = 0xB3EBEBF5.toInt(),
        accentColor = 0xFF0A84FF.toInt(),
        positiveColor = 0xFF30D158.toInt(),
        isLight = false
    )

    private val WHITE_PALETTE = ThemePalette(
        mode = KsThemeMode.WHITE,
        backgroundColor = 0xFFF5F5F7.toInt(),
        backgroundSecondaryColor = 0xFFFFFFFF.toInt(),
        glassCardColor = 0xD9FFFFFF.toInt(),
        dockColor = 0xCCFFFFFF.toInt(),
        pillColor = 0xE6FFFFFF.toInt(),
        searchBarColor = 0xCCF0F0F5.toInt(),
        spotlightOverlayColor = 0xEDF5F5F7.toInt(),
        strokeColor = 0x26000000.toInt(),
        textPrimary = 0xFF111114.toInt(),
        textSecondary = 0x993C3C43.toInt(),
        accentColor = 0xFF007AFF.toInt(),
        positiveColor = 0xFF248A3D.toInt(),
        isLight = true
    )

    private val CREAMY_PALETTE = ThemePalette(
        mode = KsThemeMode.CREAMY,
        backgroundColor = 0xFFF6EFE2.toInt(),
        backgroundSecondaryColor = 0xFFEDE2CE.toInt(),
        glassCardColor = 0xE6FFFDF8.toInt(),
        dockColor = 0xDCFBF5EA.toInt(),
        pillColor = 0xF0FFF9EE.toInt(),
        searchBarColor = 0xE6EFE4D2.toInt(),
        spotlightOverlayColor = 0xF0F6EFE2.toInt(),
        strokeColor = 0x338B6F4E.toInt(),
        textPrimary = 0xFF2B2118.toInt(),
        textSecondary = 0xB35C4938.toInt(),
        accentColor = 0xFFC67D4B.toInt(),
        positiveColor = 0xFF2E7D4A.toInt(),
        isLight = true
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun paletteFor(mode: KsThemeMode): ThemePalette = when (mode) {
        KsThemeMode.BLACK -> BLACK_PALETTE
        KsThemeMode.WHITE -> WHITE_PALETTE
        KsThemeMode.CREAMY -> CREAMY_PALETTE
    }

    fun getThemeMode(context: Context): KsThemeMode =
        KsThemeMode.fromName(prefs(context).getString(KEY_THEME_MODE, KsThemeMode.BLACK.name))

    fun setThemeMode(context: Context, mode: KsThemeMode) {
        prefs(context).edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    fun getPalette(context: Context): ThemePalette {
        val base = paletteFor(getThemeMode(context))
        val opacity = getGlassOpacity(context)
        return base.copy(
            glassCardColor = applyAlphaRatio(base.glassCardColor, opacity),
            dockColor = applyAlphaRatio(base.dockColor, (opacity - 0.06f).coerceIn(0.22f, 0.96f)),
            pillColor = applyAlphaRatio(base.pillColor, (opacity + 0.12f).coerceIn(0.32f, 0.96f))
        )
    }

    fun applyAlphaRatio(color: Int, ratio: Float): Int {
        val alpha = (ratio.coerceIn(0.20f, 0.98f) * 255f).toInt()
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }

    fun getIconStyle(context: Context): KsIconStyle =
        KsIconStyle.fromName(prefs(context).getString(KEY_ICON_STYLE, KsIconStyle.CLASSIC.name))

    fun setIconStyle(context: Context, style: KsIconStyle) {
        prefs(context).edit().putString(KEY_ICON_STYLE, style.name).apply()
    }

    fun isIosIconPackEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_IOS_ICON_PACK, true)

    fun setIosIconPackEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_IOS_ICON_PACK, enabled).apply()
    }

    fun isLargeIconsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LARGE_ICONS, false)

    fun setLargeIconsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LARGE_ICONS, enabled).apply()
    }

    fun getGlassOpacity(context: Context): Float =
        prefs(context).getFloat(KEY_GLASS_OPACITY, 0.78f).coerceIn(0.25f, 0.96f)

    fun setGlassOpacity(context: Context, opacity: Float) {
        prefs(context).edit().putFloat(KEY_GLASS_OPACITY, opacity.coerceIn(0.25f, 0.96f)).apply()
    }

    fun isLockScreenOnWakeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LOCK_ON_WAKE, false)

    fun setLockScreenOnWakeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LOCK_ON_WAKE, enabled).apply()
    }

    fun getLockPin(context: Context): String =
        prefs(context).getString(KEY_LOCK_PIN, "").orEmpty()

    fun setLockPin(context: Context, pin: String) {
        prefs(context).edit().putString(KEY_LOCK_PIN, pin.filter { it.isDigit() }.take(6)).apply()
    }

    fun defaultPresetNameFor(mode: KsThemeMode): String = when (mode) {
        KsThemeMode.BLACK -> "BLACK_AURORA"
        KsThemeMode.WHITE -> "WHITE_PEARL"
        KsThemeMode.CREAMY -> "CREAMY_LATTE"
    }

    fun getWallpaperPresetName(context: Context): String {
        val defaultName = defaultPresetNameFor(getThemeMode(context))
        return prefs(context).getString(KEY_WALLPAPER_PRESET, defaultName) ?: defaultName
    }

    fun setWallpaperPresetName(context: Context, presetName: String) {
        prefs(context).edit().putString(KEY_WALLPAPER_PRESET, presetName).apply()
    }

    fun isCustomWallpaperEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_USE_CUSTOM_PHOTO, false)

    fun setCustomWallpaperEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_USE_CUSTOM_PHOTO, enabled).apply()
    }

    fun isWallpaperBlurEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLUR_ENABLED, false)

    fun setWallpaperBlurEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLUR_ENABLED, enabled).apply()
    }

    fun getWallpaperVersion(context: Context): Long =
        prefs(context).getLong(KEY_WALLPAPER_VERSION, 0L)

    fun bumpWallpaperVersion(context: Context): Long {
        val next = System.currentTimeMillis()
        prefs(context).edit().putLong(KEY_WALLPAPER_VERSION, next).apply()
        return next
    }

    fun isLauncherWallpaperEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LAUNCHER_WALLPAPER_ENABLED, true)

    fun setLauncherWallpaperEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LAUNCHER_WALLPAPER_ENABLED, enabled).apply()
    }

    fun wallpaperSignature(context: Context): String {
        val p = prefs(context)
        val mode = KsThemeMode.fromName(p.getString(KEY_THEME_MODE, KsThemeMode.BLACK.name))
        val preset = p.getString(KEY_WALLPAPER_PRESET, defaultPresetNameFor(mode))
        val custom = p.getBoolean(KEY_USE_CUSTOM_PHOTO, false)
        val blur = p.getBoolean(KEY_BLUR_ENABLED, false)
        val ver = p.getLong(KEY_WALLPAPER_VERSION, 0L)
        val enabled = p.getBoolean(KEY_LAUNCHER_WALLPAPER_ENABLED, true)
        return "${mode.name}|$preset|$custom|$blur|$ver|$enabled"
    }

    @JvmOverloads
    fun styleGlassCard(view: View, palette: ThemePalette, radiusDp: Float = 24f) {
        val d = view.resources.displayMetrics.density
        val strokePx = (1f * d).toInt().coerceAtLeast(1)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(palette.glassCardColor)
            cornerRadius = radiusDp * d
            setStroke(strokePx, palette.strokeColor)
        }
    }

    @JvmOverloads
    fun stylePill(
        view: View,
        palette: ThemePalette,
        fillColor: Int = palette.pillColor,
        strokeColor: Int = palette.strokeColor
    ) {
        val d = view.resources.displayMetrics.density
        val strokePx = (1f * d).toInt().coerceAtLeast(1)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = 999f * d
            setStroke(strokePx, strokeColor)
        }
    }

    @JvmOverloads
    fun styleDock(view: View, palette: ThemePalette, radiusDp: Float = 32f) {
        val d = view.resources.displayMetrics.density
        val strokePx = (1f * d).toInt().coerceAtLeast(1)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(palette.dockColor)
            cornerRadius = radiusDp * d
            setStroke(strokePx, palette.strokeColor)
        }
    }

    @JvmOverloads
    fun styleSearchBar(view: View, palette: ThemePalette, radiusDp: Float = 18f) {
        val d = view.resources.displayMetrics.density
        val strokePx = (1f * d).toInt().coerceAtLeast(1)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(palette.searchBarColor)
            cornerRadius = radiusDp * d
            setStroke(strokePx, palette.strokeColor)
        }
    }

    @JvmOverloads
    fun styleChip(
        view: View,
        fillColor: Int,
        strokeColor: Int,
        radiusDp: Float = 18f,
        strokeWidthDp: Float = 1.5f
    ) {
        val d = view.resources.displayMetrics.density
        val strokePx = (strokeWidthDp * d).toInt().coerceAtLeast(1)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radiusDp * d
            setStroke(strokePx, strokeColor)
        }
    }

    fun styleSwitch(sw: SwitchCompat, palette: ThemePalette) {
        sw.setTextColor(palette.textPrimary)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        val thumbChecked = Color.WHITE
        val thumbUnchecked = if (palette.isLight) 0xFFF2F2F7.toInt() else 0xFFE5E5EA.toInt()
        sw.thumbTintList = ColorStateList(states, intArrayOf(thumbChecked, thumbUnchecked))

        val trackChecked = palette.accentColor
        val trackUnchecked = if (palette.isLight) 0x4D3C3C43 else 0x4DFFFFFF
        sw.trackTintList = ColorStateList(states, intArrayOf(trackChecked, trackUnchecked))
    }

    @JvmOverloads
    fun applyWindowChrome(
        activity: Activity,
        palette: ThemePalette,
        solidBackground: Boolean = false,
        edgeToEdge: Boolean = !solidBackground
    ) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, !edgeToEdge)
        if (edgeToEdge && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            if (lp.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = lp
            }
        }
        if (solidBackground) {
            window.statusBarColor = palette.backgroundColor
            window.navigationBarColor = palette.backgroundColor
        } else {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = palette.isLight
        controller.isAppearanceLightNavigationBars = palette.isLight
    }

    @JvmOverloads
    fun applySafeSystemBarPadding(
        view: View,
        extraTopDp: Float = 4f,
        extraBottomDp: Float = 10f,
        extraHorizontalDp: Float = -1f
    ) {
        val d = view.resources.displayMetrics.density
        val extraTop = (extraTopDp * d).toInt()
        val extraBottom = (extraBottomDp * d).toInt()
        val baseLeft = if (extraHorizontalDp >= 0f) (extraHorizontalDp * d).toInt() else view.paddingLeft
        val baseRight = if (extraHorizontalDp >= 0f) (extraHorizontalDp * d).toInt() else view.paddingRight

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val topInsets = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val cutoutInsets = insets.getInsets(WindowInsetsCompat.Type.displayCutout())

            var statusTop = topInsets.top
            if (statusTop == 0) {
                statusTop = insets.getInsetsIgnoringVisibility(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
                ).top
            }

            val padLeft = baseLeft + max(cutoutInsets.left, navInsets.left)
            val padRight = baseRight + max(cutoutInsets.right, navInsets.right)
            val padTop = statusTop + extraTop
            val padBottom = max(navInsets.bottom, cutoutInsets.bottom) + extraBottom
            v.setPadding(padLeft, padTop, padRight, padBottom)
            insets
        }
        if (view.isAttachedToWindow) {
            ViewCompat.requestApplyInsets(view)
        } else {
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    ViewCompat.requestApplyInsets(v)
                }
                override fun onViewDetachedFromWindow(v: View) {}
            })
        }
    }
}
