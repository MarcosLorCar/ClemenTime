package com.marcoslorcar.clementime.ui.components

import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePreviewComponentsTest {
    @Test
    fun darkModeAlwaysResolvesToDark() {
        assertTrue(resolveThemePreviewDarkMode(themeMode = "dark", systemIsDark = false))
        assertTrue(resolveThemePreviewDarkMode(themeMode = "dark", systemIsDark = true))
    }

    @Test
    fun lightModeAlwaysResolvesToLight() {
        assertFalse(resolveThemePreviewDarkMode(themeMode = "light", systemIsDark = false))
        assertFalse(resolveThemePreviewDarkMode(themeMode = "light", systemIsDark = true))
    }

    @Test
    fun systemAndUnknownModesFollowSystemDarkSetting() {
        assertTrue(resolveThemePreviewDarkMode(themeMode = "system", systemIsDark = true))
        assertFalse(resolveThemePreviewDarkMode(themeMode = "system", systemIsDark = false))
        assertTrue(resolveThemePreviewDarkMode(themeMode = "unknown", systemIsDark = true))
        assertFalse(resolveThemePreviewDarkMode(themeMode = "", systemIsDark = false))
    }

    @Test
    fun clementineUsesDynamicColorsOnApi31AndAboveOutsideInspectionMode() {
        assertTrue(
            shouldUseDynamicThemePreview(
                themeId = "clementine",
                isInspectionMode = false,
                sdkInt = Build.VERSION_CODES.S,
            )
        )
        assertTrue(
            shouldUseDynamicThemePreview(
                themeId = "clementine",
                isInspectionMode = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            )
        )
    }

    @Test
    fun clementineFallsBackToStaticSchemeInInspectionModeOrBelowApi31() {
        assertFalse(
            shouldUseDynamicThemePreview(
                themeId = "clementine",
                isInspectionMode = true,
                sdkInt = Build.VERSION_CODES.S,
            )
        )
        assertFalse(
            shouldUseDynamicThemePreview(
                themeId = "clementine",
                isInspectionMode = false,
                sdkInt = Build.VERSION_CODES.R,
            )
        )
    }

    @Test
    fun staticThemesNeverUseDynamicColors() {
        listOf("blueberry", "matcha", "espresso", "grape").forEach { themeId ->
            assertFalse(
                shouldUseDynamicThemePreview(
                    themeId = themeId,
                    isInspectionMode = false,
                    sdkInt = Build.VERSION_CODES.S,
                )
            )
        }
    }
}
