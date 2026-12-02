package com.mccray.heyingtv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.darkColorScheme
import com.mccray.heyingtv.AppThemePreset
import com.mccray.heyingtv.R

@Immutable
internal data class TvThemePalette(
    val preset: AppThemePreset,
    val colorScheme: ColorScheme,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val primary: Color,
    val onPrimary: Color,
    val error: Color,
    val muted: Color,
    val railSurface: Color,
    val panelSurface: Color,
    val controlSurface: Color,
    val focusFill: Color,
    val dangerFill: Color,
    val hairline: Color,
    val panelBorder: Color,
    val focusIvory: Color,
    val focusInk: Color,
    val focusInkMuted: Color,
    val railActiveBar: Color,
    val ambientPrimary: Color,
    val ambientStage: Color,
    val scrimTop: Color,
    val playbackMenuTint: Color,
    val badgeCountBg: Color,
    val ratingRibbonBg: Color,
    val ratingRibbonText: Color,
    val skeletonBase: Color,
    val skeletonHighlight: Color,
)

internal fun tvThemePalette(preset: AppThemePreset): TvThemePalette = when (preset) {
    AppThemePreset.MidnightAzure -> {
        val bg = Color(0xFF0D1219)
        val onBg = Color(0xFFF2F6FA)
        val surface = Color(0xFF1A2331)
        val primary = Color(0xFF5CE0D2)
        val onPrimary = Color(0xFF06211F)
        val error = Color(0xFFFFB4A8)
        TvThemePalette(
            preset = preset,
            colorScheme = darkColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                background = bg,
                onBackground = onBg,
                surface = surface,
                onSurface = onBg,
                error = error,
            ),
            background = bg,
            onBackground = onBg,
            surface = surface,
            onSurface = onBg,
            primary = primary,
            onPrimary = onPrimary,
            error = error,
            muted = Color(0xFFAAB8C8),
            railSurface = Color(0xFF111824),
            panelSurface = Color(0xFF151E2B),
            controlSurface = Color(0xFF1D2838),
            focusFill = Color(0xFF1B2E3D),
            dangerFill = Color(0xFF341E22),
            hairline = Color(0xFFE6F0FA).copy(alpha = 0.085f),
            panelBorder = Color(0xFFE6F0FA).copy(alpha = 0.10f),
            focusIvory = Color(0xFFF1F5F9),
            focusInk = Color(0xFF0C1219),
            focusInkMuted = Color(0xFF3E4E5E),
            railActiveBar = Color(0xFF0D897D),
            ambientPrimary = Color(0xFF5CE0D2),
            ambientStage = Color(0xFF1E354D),
            scrimTop = Color(0xFF070B11),
            playbackMenuTint = bg.copy(alpha = 0.85f),
            badgeCountBg = Color(0xFF1E5F5C),
            ratingRibbonBg = Color(0xFF2F261D),
            ratingRibbonText = Color(0xFFFFDE9F),
            skeletonBase = Color(0xFF16202D),
            skeletonHighlight = Color(0xFF283A4F),
        )
    }

    AppThemePreset.JadeObsidian -> {
        val bg = Color(0xFF101318)
        val onBg = Color(0xFFF1F4F7)
        val surface = Color(0xFF1D242D)
        val primary = Color(0xFF62E5BA)
        val onPrimary = Color(0xFF072319)
        val error = Color(0xFFFFB5A7)
        TvThemePalette(
            preset = preset,
            colorScheme = darkColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                background = bg,
                onBackground = onBg,
                surface = surface,
                onSurface = onBg,
                error = error,
            ),
            background = bg,
            onBackground = onBg,
            surface = surface,
            onSurface = onBg,
            primary = primary,
            onPrimary = onPrimary,
            error = error,
            muted = Color(0xFFB8C3CF),
            railSurface = Color(0xFF141A23),
            panelSurface = Color(0xFF171F2A),
            controlSurface = Color(0xFF1E2734),
            focusFill = Color(0xFF1D2C38),
            dangerFill = Color(0xFF331D20),
            hairline = Color.White.copy(alpha = 0.08f),
            panelBorder = Color.White.copy(alpha = 0.09f),
            focusIvory = Color(0xFFF1F4F7),
            focusInk = Color(0xFF0D1217),
            focusInkMuted = Color(0xFF42505E),
            railActiveBar = Color(0xFF0E8A63),
            ambientPrimary = Color(0xFF62E5BA),
            ambientStage = Color(0xFF1B2D39),
            scrimTop = Color(0xFF080A0E),
            playbackMenuTint = bg.copy(alpha = 0.84f),
            badgeCountBg = Color(0xFF246449),
            ratingRibbonBg = Color(0xFF36291E),
            ratingRibbonText = Color(0xFFFFDB9F),
            skeletonBase = Color(0xFF182029),
            skeletonHighlight = Color(0xFF293644),
        )
    }

    AppThemePreset.CinemaAmber -> {
        val bg = Color(0xFF12100E)
        val onBg = Color(0xFFF6F2EC)
        val surface = Color(0xFF231E1A)
        val primary = Color(0xFFEAB866)
        val onPrimary = Color(0xFF261805)
        val error = Color(0xFFFFAAA0)
        TvThemePalette(
            preset = preset,
            colorScheme = darkColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                background = bg,
                onBackground = onBg,
                surface = surface,
                onSurface = onBg,
                error = error,
            ),
            background = bg,
            onBackground = onBg,
            surface = surface,
            onSurface = onBg,
            primary = primary,
            onPrimary = onPrimary,
            error = error,
            muted = Color(0xFFC5BBB0),
            railSurface = Color(0xFF171411),
            panelSurface = Color(0xFF1D1915),
            controlSurface = Color(0xFF27221C),
            focusFill = Color(0xFF2F261C),
            dangerFill = Color(0xFF381E1D),
            hairline = Color(0xFFFFF1DE).copy(alpha = 0.085f),
            panelBorder = Color(0xFFFFF1DE).copy(alpha = 0.10f),
            focusIvory = Color(0xFFF7F2EA),
            focusInk = Color(0xFF15110D),
            focusInkMuted = Color(0xFF564B40),
            railActiveBar = Color(0xFF9F6E1E),
            ambientPrimary = Color(0xFFEAB866),
            ambientStage = Color(0xFF392919),
            scrimTop = Color(0xFF0A0806),
            playbackMenuTint = bg.copy(alpha = 0.86f),
            badgeCountBg = Color(0xFF6B4B19),
            ratingRibbonBg = Color(0xFF3D2A14),
            ratingRibbonText = Color(0xFFFFE1A8),
            skeletonBase = Color(0xFF1C1814),
            skeletonHighlight = Color(0xFF312921),
        )
    }

    AppThemePreset.NebulaViolet -> {
        val bg = Color(0xFF0E0E17)
        val onBg = Color(0xFFF3F2FA)
        val surface = Color(0xFF1E1E30)
        val primary = Color(0xFFA99BFF)
        val onPrimary = Color(0xFF17103A)
        val error = Color(0xFFFFB2AA)
        TvThemePalette(
            preset = preset,
            colorScheme = darkColorScheme(
                primary = primary,
                onPrimary = onPrimary,
                background = bg,
                onBackground = onBg,
                surface = surface,
                onSurface = onBg,
                error = error,
            ),
            background = bg,
            onBackground = onBg,
            surface = surface,
            onSurface = onBg,
            primary = primary,
            onPrimary = onPrimary,
            error = error,
            muted = Color(0xFFB7B5CE),
            railSurface = Color(0xFF131320),
            panelSurface = Color(0xFF19192A),
            controlSurface = Color(0xFF222238),
            focusFill = Color(0xFF272442),
            dangerFill = Color(0xFF361D26),
            hairline = Color(0xFFECE9FF).copy(alpha = 0.085f),
            panelBorder = Color(0xFFECE9FF).copy(alpha = 0.10f),
            focusIvory = Color(0xFFF4F3FB),
            focusInk = Color(0xFF100E1B),
            focusInkMuted = Color(0xFF4B4861),
            railActiveBar = Color(0xFF6251C8),
            ambientPrimary = Color(0xFFA99BFF),
            ambientStage = Color(0xFF2D234A),
            scrimTop = Color(0xFF07070E),
            playbackMenuTint = bg.copy(alpha = 0.86f),
            badgeCountBg = Color(0xFF483A8A),
            ratingRibbonBg = Color(0xFF342725),
            ratingRibbonText = Color(0xFFFFDCA3),
            skeletonBase = Color(0xFF171726),
            skeletonHighlight = Color(0xFF2B2A45),
        )
    }
}

internal fun AppThemePreset.titleRes(): Int = when (this) {
    AppThemePreset.MidnightAzure -> R.string.tv_theme_midnight_azure
    AppThemePreset.JadeObsidian -> R.string.tv_theme_jade_obsidian
    AppThemePreset.CinemaAmber -> R.string.tv_theme_cinema_amber
    AppThemePreset.NebulaViolet -> R.string.tv_theme_nebula_violet
}

internal fun AppThemePreset.summaryRes(): Int = when (this) {
    AppThemePreset.MidnightAzure -> R.string.tv_theme_midnight_azure_summary
    AppThemePreset.JadeObsidian -> R.string.tv_theme_jade_obsidian_summary
    AppThemePreset.CinemaAmber -> R.string.tv_theme_cinema_amber_summary
    AppThemePreset.NebulaViolet -> R.string.tv_theme_nebula_violet_summary
}

internal val LocalTvTheme = staticCompositionLocalOf { tvThemePalette(AppThemePreset.Default) }

internal object HeyingTheme {
    val colors: TvThemePalette
        @Composable
        @ReadOnlyComposable
        get() = LocalTvTheme.current
}

// Read-only composable accessors backed by LocalTvTheme so parallel UI modules inherit the active theme.
internal val TvColors: ColorScheme
    @Composable
    @ReadOnlyComposable
    get() = LocalTvTheme.current.colorScheme

internal val TvMuted: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalTvTheme.current.muted
