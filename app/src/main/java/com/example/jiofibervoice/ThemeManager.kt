package com.example.jiofibervoice

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

enum class AppThemeMode(val title: String, val nightMode: Int) {
    SYSTEM("System default", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT("Light", AppCompatDelegate.MODE_NIGHT_NO),
    DARK("Dark", AppCompatDelegate.MODE_NIGHT_YES)
}

/**
 * Manages application light/dark/system appearance preferences.
 */
object ThemeManager {
    private const val PREFS_NAME = "voice_dialer_theme"
    private const val KEY_THEME = "app_theme_mode"

    fun getTheme(context: Context): AppThemeMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val name = prefs.getString(KEY_THEME, AppThemeMode.SYSTEM.name)
        return try {
            AppThemeMode.valueOf(name ?: AppThemeMode.SYSTEM.name)
        } catch (_: Exception) {
            AppThemeMode.SYSTEM
        }
    }

    fun setTheme(context: Context, mode: AppThemeMode) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        AppCompatDelegate.setDefaultNightMode(mode.nightMode)
    }

    fun applyTheme(context: Context) {
        AppCompatDelegate.setDefaultNightMode(getTheme(context).nightMode)
    }
}
