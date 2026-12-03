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
        val bg = Color(0xFF0E1218)
        val onBg = Color(0xFFEDF1F7)
        val surface = Color(0xFF1A212C)
        val primary = Color(0xFF8DB4D8)
        val onPrimary = Color(0xFF0B1928)
        val error = Color(0xFFFFB2A8)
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
            muted = Color(0xFFA7B3C2),
            railSurface = Color(0xFF121720),
            panelSurface = Color(0xFF161D28),
            controlSurface = Color(0xFF1E2735),
            focusFill = Color(0xFF212F42),
            dangerFill = Color(0xFF351E22),
            hairline = Color(0xFFE4ECF7).copy(alpha = 0.085f),
            panelBorder = Color(0xFFE4ECF7).copy(alpha = 0.105f),
            focusIvory = Color(0xFFEEF3F8),
            focusInk = Color(0xFF0D131B),
            focusInkMuted = Color(0xFF435163),
            railActiveBar = Color(0xFF4F7AA3),
            ambientPrimary = Color(0xFF7FA6CC),
            ambientStage = Color(0xFF1C2D42),
            scrimTop = Color(0xFF080B10),
            playbackMenuTint = bg.copy(alpha = 0.86f),
            badgeCountBg = Color(0xFF284868),
            ratingRibbonBg = Color(0xFF2E2720),
            ratingRibbonText = Color(0xFFF6D9A4),
            skeletonBase = Color(0xFF161E29),
            skeletonHighlight = Color(0xFF273446),
        )
    }

    AppThemePreset.SilverMonolith -> {
        val bg = Color(0xFF0F1012)
        val onBg = Color(0xFFF3F4F6)
        val surface = Color(0xFF1D1F23)
        val primary = Color(0xFFD2D8E0)
        val onPrimary = Color(0xFF111316)
        val error = Color(0xFFFFAEA5)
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
            muted = Color(0xFFB0B5BC),
            railSurface = Color(0xFF141518),
            panelSurface = Color(0xFF181A1E),
            controlSurface = Color(0xFF22252A),
            focusFill = Color(0xFF292D34),
            dangerFill = Color(0xFF361E20),
            hairline = Color(0xFFF2F5FA).copy(alpha = 0.085f),
            panelBorder = Color(0xFFF2F5FA).copy(alpha = 0.115f),
            focusIvory = Color(0xFFF4F6F8),
            focusInk = Color(0xFF0E1013),
            focusInkMuted = Color(0xFF4A5058),
            railActiveBar = Color(0xFF8C95A3),
            ambientPrimary = Color(0xFFC8D0DA),
            ambientStage = Color(0xFF2A2E35),
            scrimTop = Color(0xFF08090B),
            playbackMenuTint = bg.copy(alpha = 0.87f),
            badgeCountBg = Color(0xFF3C424C),
            ratingRibbonBg = Color(0xFF2B2822),
            ratingRibbonText = Color(0xFFF2D9A8),
            skeletonBase = Color(0xFF181A1E),
            skeletonHighlight = Color(0xFF2C3038),
        )
    }

    AppThemePreset.MossOlive -> {
        val bg = Color(0xFF0F1310)
        val onBg = Color(0xFFF1F4EE)
        val surface = Color(0xFF1C231D)
        val primary = Color(0xFFA9C286)
        val onPrimary = Color(0xFF141E0D)
        val error = Color(0xFFFFB2A4)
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
            muted = Color(0xFFB1BCB0),
            railSurface = Color(0xFF131814),
            panelSurface = Color(0xFF171E18),
            controlSurface = Color(0xFF202921),
            focusFill = Color(0xFF243125),
            dangerFill = Color(0xFF351E1E),
            hairline = Color(0xFFEAF3E6).copy(alpha = 0.085f),
            panelBorder = Color(0xFFEAF3E6).copy(alpha = 0.105f),
            focusIvory = Color(0xFFF2F5EE),
            focusInk = Color(0xFF101510),
            focusInkMuted = Color(0xFF475447),
            railActiveBar = Color(0xFF668049),
            ambientPrimary = Color(0xFFA2BC7E),
            ambientStage = Color(0xFF243423),
            scrimTop = Color(0xFF080B08),
            playbackMenuTint = bg.copy(alpha = 0.86f),
            badgeCountBg = Color(0xFF3A4F2C),
            ratingRibbonBg = Color(0xFF322A1B),
            ratingRibbonText = Color(0xFFF7DD9E),
            skeletonBase = Color(0xFF171E18),
            skeletonHighlight = Color(0xFF283529),
        )
    }

    AppThemePreset.VelvetMerlot -> {
        val bg = Color(0xFF140F12)
        val onBg = Color(0xFFF7F1F3)
        val surface = Color(0xFF241B20)
        val primary = Color(0xFFE095A1)
        val onPrimary = Color(0xFF280D13)
        val error = Color(0xFFFFB59E)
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
            muted = Color(0xFFC5B4BA),
            railSurface = Color(0xFF191216),
            panelSurface = Color(0xFF1F171B),
            controlSurface = Color(0xFF291F24),
            focusFill = Color(0xFF35222A),
            dangerFill = Color(0xFF3E1C20),
            hairline = Color(0xFFFFEAF0).copy(alpha = 0.085f),
            panelBorder = Color(0xFFFFEAF0).copy(alpha = 0.105f),
            focusIvory = Color(0xFFF8F2F4),
            focusInk = Color(0xFF170F13),
            focusInkMuted = Color(0xFF5C474F),
            railActiveBar = Color(0xFF9C4B5C),
            ambientPrimary = Color(0xFFD98795),
            ambientStage = Color(0xFF3E1F2A),
            scrimTop = Color(0xFF0B0709),
            playbackMenuTint = bg.copy(alpha = 0.86f),
            badgeCountBg = Color(0xFF6B2D3D),
            ratingRibbonBg = Color(0xFF38261E),
            ratingRibbonText = Color(0xFFFFDFAA),
            skeletonBase = Color(0xFF1E161A),
            skeletonHighlight = Color(0xFF34252C),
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
    AppThemePreset.CinemaAmber -> R.string.tv_theme_cinema_amber
    AppThemePreset.MidnightAzure -> R.string.tv_theme_midnight_azure
    AppThemePreset.SilverMonolith -> R.string.tv_theme_silver_monolith
    AppThemePreset.MossOlive -> R.string.tv_theme_moss_olive
    AppThemePreset.VelvetMerlot -> R.string.tv_theme_velvet_merlot
    AppThemePreset.JadeObsidian -> R.string.tv_theme_jade_obsidian
    AppThemePreset.NebulaViolet -> R.string.tv_theme_nebula_violet
}

internal fun AppThemePreset.summaryRes(): Int = when (this) {
    AppThemePreset.CinemaAmber -> R.string.tv_theme_cinema_amber_summary
    AppThemePreset.MidnightAzure -> R.string.tv_theme_midnight_azure_summary
    AppThemePreset.SilverMonolith -> R.string.tv_theme_silver_monolith_summary
    AppThemePreset.MossOlive -> R.string.tv_theme_moss_olive_summary
    AppThemePreset.VelvetMerlot -> R.string.tv_theme_velvet_merlot_summary
    AppThemePreset.JadeObsidian -> R.string.tv_theme_jade_obsidian_summary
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
