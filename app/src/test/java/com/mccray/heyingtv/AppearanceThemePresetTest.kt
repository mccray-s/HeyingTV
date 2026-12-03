package com.mccray.heyingtv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.mccray.heyingtv.ui.tvThemePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceThemePresetTest {
    @Test fun missingOrUnrecognizedThemeUsesCinemaAmber() {
        assertEquals(AppThemePreset.CinemaAmber, AppThemePreset.fromKey(null))
        assertEquals(AppThemePreset.CinemaAmber, AppThemePreset.fromKey("unknown_theme"))
    }

    @Test fun savedThemeKeysKeepTheirPresetAfterAnUpgrade() {
        val savedThemes = mapOf(
            "midnight_azure" to AppThemePreset.MidnightAzure,
            "jade_obsidian" to AppThemePreset.JadeObsidian,
            "cinema_amber" to AppThemePreset.CinemaAmber,
            "nebula_violet" to AppThemePreset.NebulaViolet,
        )
        assertEquals(savedThemes, savedThemes.keys.associateWith { AppThemePreset.fromKey(it) })
    }

    @Test fun everyThemeKeepsTextAndRemoteFocusReadableOnDarkPanels() {
        for (preset in AppThemePreset.entries) {
            val theme = tvThemePalette(preset)
            assertContrast(preset, "主文字", theme.onSurface, theme.panelSurface, 4.5)
            assertContrast(preset, "辅助文字", theme.muted, theme.panelSurface, 4.5)
            assertContrast(preset, "聚焦文字", theme.focusInk, theme.focusIvory, 4.5)
            assertContrast(preset, "强调按钮文字", theme.onPrimary, theme.primary, 4.5)
            assertContrast(preset, "焦点描边", theme.primary, theme.focusFill, 3.0)
        }
    }

    private fun assertContrast(preset: AppThemePreset, role: String, foreground: Color, background: Color, minimum: Double) {
        val a = foreground.luminance()
        val b = background.luminance()
        val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
        assertTrue("${preset.key} $role 的对比度 $ratio 小于 $minimum", ratio >= minimum)
    }
}
