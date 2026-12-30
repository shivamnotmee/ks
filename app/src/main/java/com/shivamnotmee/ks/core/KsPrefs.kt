package com.shivamnotmee.ks.core

import android.content.Context
import android.content.SharedPreferences

class KsPrefs(context: Context) {

    private companion object {
        private val statsLock = Any()
    }

    private val prefs: SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences("ks_prefs", Context.MODE_PRIVATE)

    var edgeGesturesEnabled: Boolean
        get() = prefs.getBoolean("edge_gestures_enabled", true)
        set(value) = prefs.edit().putBoolean("edge_gestures_enabled", value).apply()

    var bottomPillEnabled: Boolean
        get() = prefs.getBoolean("bottom_pill_enabled", true)
        set(value) = prefs.edit().putBoolean("bottom_pill_enabled", value).apply()

    var topControlCenterEnabled: Boolean
        get() = prefs.getBoolean("top_cc_enabled", true)
        set(value) = prefs.edit().putBoolean("top_cc_enabled", value).apply()

    var notchPillEnabled: Boolean
        get() = prefs.getBoolean("notch_pill_enabled", true)
        set(value) = prefs.edit().putBoolean("notch_pill_enabled", value).apply()

    var keyboardDarkMode: Boolean
        get() = prefs.getBoolean("kb_dark_mode", true)
        set(value) = prefs.edit().putBoolean("kb_dark_mode", value).apply()

    var keyboardHaptics: Boolean
        get() = prefs.getBoolean("kb_haptics", true)
        set(value) = prefs.edit().putBoolean("kb_haptics", value).apply()

    var doubleSpacePeriodEnabled: Boolean
        get() = prefs.getBoolean("kb_double_space_period", true)
        set(value) = prefs.edit().putBoolean("kb_double_space_period", value).apply()

    var totalBytesCleaned: Long
        get() = synchronized(statsLock) { prefs.getLong("total_bytes_cleaned", 0L).coerceAtLeast(0L) }
        set(value) = synchronized(statsLock) {
            prefs.edit().putLong("total_bytes_cleaned", value.coerceAtLeast(0L)).apply()
        }

    var lastCleanTimestamp: Long
        get() = prefs.getLong("last_clean_ts", 0L).coerceAtLeast(0L)
        set(value) = prefs.edit().putLong("last_clean_ts", value.coerceAtLeast(0L)).apply()

    var autoCacheAssistRequested: Boolean
        get() = prefs.getBoolean("auto_cache_assist", false)
        set(value) = prefs.edit().putBoolean("auto_cache_assist", value).apply()
}

