package com.example.jiofibervoice

import androidx.appcompat.app.AppCompatDelegate
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeManagerTest {

    @Test
    fun testAppThemeModeMappings() {
        assertEquals("System default", AppThemeMode.SYSTEM.title)
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppThemeMode.SYSTEM.nightMode)

        assertEquals("Light", AppThemeMode.LIGHT.title)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppThemeMode.LIGHT.nightMode)

        assertEquals("Dark", AppThemeMode.DARK.title)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppThemeMode.DARK.nightMode)
    }

    @Test
    fun testAppThemeModeEnumValues() {
        val modes = AppThemeMode.values()
        assertEquals(3, modes.size)
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.valueOf("SYSTEM"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.valueOf("LIGHT"))
        assertEquals(AppThemeMode.DARK, AppThemeMode.valueOf("DARK"))
    }
}
