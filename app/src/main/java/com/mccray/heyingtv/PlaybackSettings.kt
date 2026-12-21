package com.mccray.heyingtv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal val playbackSeekSteps = listOf(5, 10, 15, 30, 60)
internal val playbackRates = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

internal fun String.playbackRateOrNull(): Float? = toFloatOrNull()?.takeIf { it in playbackRates }

internal val playbackHideDelays = listOf(3, 5, 8, 10, 0)
private const val DefaultPreloadThreshold = 80
private const val PreloadThresholdStep = 5
internal const val MaxPreloadThreshold = 95
internal const val NextEpisodeDiskLimit = 64L * 1024 * 1024
internal const val NextEpisodeMemoryLimit = 12L * 1024 * 1024

internal fun stepPreloadThreshold(current: Int, direction: Int): Int =
    if (current == 0) DefaultPreloadThreshold
    else (current + direction * PreloadThresholdStep).coerceIn(0, MaxPreloadThreshold)

private fun Int.isPreloadThreshold(): Boolean = this in 0..MaxPreloadThreshold && this % PreloadThresholdStep == 0

internal data class NextEpisodePreloadPreferences(val thresholdPercent: Int = DefaultPreloadThreshold)

internal fun NextEpisodePreloadPreferences.normalized(): NextEpisodePreloadPreferences =
    if (thresholdPercent.isPreloadThreshold()) this else NextEpisodePreloadPreferences()

@JvmInline
internal value class PlaybackCacheSize private constructor(val mib: Int) {
    val index: Int get() = mib / StepMiB
    val bytes: Long get() = mib * 1_048_576L

    companion object {
        const val StepMiB = 256
        const val MaxMiB = 4_096
        const val LastIndex = MaxMiB / StepMiB
        val Off = PlaybackCacheSize(0)
        val Default = PlaybackCacheSize(1_024)

        fun fromIndex(index: Int): PlaybackCacheSize = PlaybackCacheSize(index * StepMiB)

        fun fromStored(mib: Int): PlaybackCacheSize =
            if (mib in 0..MaxMiB && mib % StepMiB == 0) PlaybackCacheSize(mib) else Default
    }
}

internal enum class PlaybackCaptionSize(val scale: Float) {
    Small(0.8f), Default(1f), Large(1.2f), ExtraLarge(1.4f);
}

internal enum class PlaybackCaptionPosition(val bottomFraction: Float) {
    Default(0.08f), Lower(0.04f), Higher(0.14f);
}

internal enum class PlaybackCaptionFont { System, Bold, Serif, Monospace }

internal enum class PlaybackCaptionColor(val rgb: Int) {
    White(0xFFFFFF), SoftWhite(0xD7D7D7), Gray(0xAFAFAF), Yellow(0xFFFF00), Cyan(0x00FFFF), Black(0x000000);
}

internal enum class PlaybackCaptionOpacity(val alpha: Int) {
    Transparent(0), Low(64), Medium(128), High(192), Opaque(255);
}

internal enum class PlaybackCaptionEdge { None, Outline, Shadow }

internal enum class PlaybackCaptionTheme { Outlined, BlackBackground, HighContrast, Custom }

internal data class PlaybackCaptionStyle(
    val font: PlaybackCaptionFont = PlaybackCaptionFont.System,
    val size: PlaybackCaptionSize = PlaybackCaptionSize.Default,
    val position: PlaybackCaptionPosition = PlaybackCaptionPosition.Default,
    val color: PlaybackCaptionColor = PlaybackCaptionColor.White,
    val background: PlaybackCaptionColor = PlaybackCaptionColor.Black,
    val opacity: PlaybackCaptionOpacity = PlaybackCaptionOpacity.Transparent,
    val edge: PlaybackCaptionEdge = PlaybackCaptionEdge.Outline,
    val edgeColor: PlaybackCaptionColor = PlaybackCaptionColor.Black,
)

private val outlinedCaptionStyle = PlaybackCaptionStyle()
private val blackBackgroundCaptionStyle = PlaybackCaptionStyle(
    opacity = PlaybackCaptionOpacity.Medium,
    edge = PlaybackCaptionEdge.None,
)
private val highContrastCaptionStyle = PlaybackCaptionStyle(
    color = PlaybackCaptionColor.Yellow,
    opacity = PlaybackCaptionOpacity.Opaque,
)

internal data class PlaybackCaptionPreferences(
    val theme: PlaybackCaptionTheme = PlaybackCaptionTheme.Outlined,
    val customStyle: PlaybackCaptionStyle = PlaybackCaptionStyle(),
    val overrideStyledText: Boolean = false,
) {
    val effectiveStyle: PlaybackCaptionStyle
        get() = when (theme) {
            PlaybackCaptionTheme.Outlined -> outlinedCaptionStyle
            PlaybackCaptionTheme.BlackBackground -> blackBackgroundCaptionStyle
            PlaybackCaptionTheme.HighContrast -> highContrastCaptionStyle
            PlaybackCaptionTheme.Custom -> customStyle
        }

    fun withStyle(style: PlaybackCaptionStyle): PlaybackCaptionPreferences =
        copy(theme = PlaybackCaptionTheme.Custom, customStyle = style)
}

internal const val MaxSegmentDelaySeconds = 30

internal enum class PlaybackSegmentMode { Off, Prompt, Auto }

internal data class PlaybackPreferences(
    val defaultPlaybackRate: Float = 1f,
    val autoPictureInPicture: Boolean = false,
    val seekStepSeconds: Int = 15,
    val hideAfterSeconds: Int = 5,
    val showRemainingTime: Boolean = false,
    val cacheSize: PlaybackCacheSize = PlaybackCacheSize.Default,
    val nextEpisodePreload: NextEpisodePreloadPreferences = NextEpisodePreloadPreferences(),
    val segmentSources: PlaybackSegmentSourcePreferences = PlaybackSegmentSourcePreferences(),
    val introMode: PlaybackSegmentMode = PlaybackSegmentMode.Prompt,
    val episodeCreditsMode: PlaybackSegmentMode = PlaybackSegmentMode.Prompt,
    val autoplayNextEpisode: Boolean = true,
    val movieCreditsMode: PlaybackSegmentMode = PlaybackSegmentMode.Prompt,
    val introDelaySeconds: Int = 0,
    val episodeCreditsDelaySeconds: Int = 0,
    val movieCreditsDelaySeconds: Int = 0,
    val allowDisplayModeSwitch: Boolean = false,
    val hud: PlaybackHudPreferences = PlaybackHudPreferences(),
    val captions: PlaybackCaptionPreferences = PlaybackCaptionPreferences(),
    val onlineSubtitles: Boolean = false,
    val onlineSubtitleSources: OnlineSubtitleSources = OnlineSubtitleSources(),
)

internal class PlaybackSettings(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE))
    private val defaults = PlaybackPreferences()
    private val legacyIntro = prefs.all["auto_skip_local_intro"] == true
    private var hasLegacyCaptions = prefs.all.keys.any {
        it == "caption_size" || it == "caption_position" || it == "caption_brightness"
    }
    var value by mutableStateOf(PlaybackPreferences(
        defaultPlaybackRate = (prefs.all["default_playback_rate"] as? String)?.playbackRateOrNull()
            ?: defaults.defaultPlaybackRate,
        autoPictureInPicture = prefs.all["auto_pip"] as? Boolean ?: defaults.autoPictureInPicture,
        seekStepSeconds = prefs.getInt("seek_seconds", defaults.seekStepSeconds)
            .takeIf { it in playbackSeekSteps } ?: defaults.seekStepSeconds,
        hideAfterSeconds = prefs.getInt("hide_seconds", defaults.hideAfterSeconds)
            .takeIf { it in playbackHideDelays } ?: defaults.hideAfterSeconds,
        showRemainingTime = prefs.getBoolean("remaining_time", defaults.showRemainingTime),
        cacheSize = PlaybackCacheSize.fromStored(prefs.getInt("cache_mib", defaults.cacheSize.mib)),
        nextEpisodePreload = NextEpisodePreloadPreferences(
            thresholdPercent = prefs.getInt("next_preload_threshold_percent", defaults.nextEpisodePreload.thresholdPercent),
        ).normalized(),
        segmentSources = PlaybackSegmentSourcePreferences(readSegmentDisabled("intro"), readSegmentDisabled("credits")),
        introMode = mode("segment_intro_mode", if (legacyIntro) PlaybackSegmentMode.Auto else defaults.introMode),
        episodeCreditsMode = mode("segment_episode_credits_mode", defaults.episodeCreditsMode),
        autoplayNextEpisode = (prefs.all["autoplay_next_episode"] as? Boolean) ?: defaults.autoplayNextEpisode,
        movieCreditsMode = mode("segment_movie_credits_mode",
            if (prefs.all["segment_movie_credits_prompt"] == false) PlaybackSegmentMode.Off else defaults.movieCreditsMode),
        introDelaySeconds = delaySeconds("segment_intro_delay"),
        episodeCreditsDelaySeconds = delaySeconds("segment_episode_credits_delay"),
        movieCreditsDelaySeconds = delaySeconds("segment_movie_credits_delay"),
        allowDisplayModeSwitch = prefs.getBoolean("allow_display_mode_switch", defaults.allowDisplayModeSwitch),
        hud = PlaybackHudPreferences(
            resolution = prefs.getBoolean("hud_resolution", defaults.hud.resolution),
            dynamicRange = prefs.getBoolean("hud_dynamic_range", defaults.hud.dynamicRange),
            playbackRate = prefs.getBoolean("hud_playback_rate", defaults.hud.playbackRate),
            clock = prefs.getBoolean("hud_clock", defaults.hud.clock),
            network = prefs.getBoolean("hud_network", defaults.hud.network),
            cpu = prefs.getBoolean("hud_cpu", defaults.hud.cpu),
        ),
        captions = readCaptions(),
        onlineSubtitles = prefs.getBoolean("online_subtitles", defaults.onlineSubtitles),
        onlineSubtitleSources = OnlineSubtitleSources(
            assrt = prefs.getBoolean("online_subtitles_assrt", defaults.onlineSubtitleSources.assrt),
            openSubtitles = prefs.getBoolean("online_subtitles_opensubtitles", defaults.onlineSubtitleSources.openSubtitles),
        ),
    ))
        private set

    fun update(next: PlaybackPreferences) {
        val preload = next.nextEpisodePreload.normalized()
        val sanitized = next.copy(
            defaultPlaybackRate = next.defaultPlaybackRate.takeIf { it in playbackRates } ?: defaults.defaultPlaybackRate,
            nextEpisodePreload = preload,
            introDelaySeconds = next.introDelaySeconds.coerceIn(0, MaxSegmentDelaySeconds),
            episodeCreditsDelaySeconds = next.episodeCreditsDelaySeconds.coerceIn(0, MaxSegmentDelaySeconds),
            movieCreditsDelaySeconds = next.movieCreditsDelaySeconds.coerceIn(0, MaxSegmentDelaySeconds),
        )
        if (sanitized == value && !hasLegacyCaptions) return
        value = sanitized
        val introOrder = sanitized.segmentSources.intro
        val creditsOrder = sanitized.segmentSources.credits
        prefs.edit().putString("default_playback_rate", sanitized.defaultPlaybackRate.toString())
            .putBoolean("auto_pip", sanitized.autoPictureInPicture)
            .putInt("seek_seconds", sanitized.seekStepSeconds).putInt("hide_seconds", sanitized.hideAfterSeconds)
            .putBoolean("remaining_time", sanitized.showRemainingTime).putInt("cache_mib", sanitized.cacheSize.mib)
            .putString("segment_intro_mode", sanitized.introMode.name)
            .putString("segment_episode_credits_mode", sanitized.episodeCreditsMode.name)
            .putBoolean("autoplay_next_episode", sanitized.autoplayNextEpisode)
            .putString("segment_movie_credits_mode", sanitized.movieCreditsMode.name)
            .putInt("segment_intro_delay", sanitized.introDelaySeconds)
            .putInt("segment_episode_credits_delay", sanitized.episodeCreditsDelaySeconds)
            .putInt("segment_movie_credits_delay", sanitized.movieCreditsDelaySeconds)
            .remove("segment_movie_credits_prompt")
            .remove("auto_skip_local_intro")
            .remove("auto_skip_local_credits")
            .remove("auto_next_at_fixed_credits")
            .putBoolean("allow_display_mode_switch", sanitized.allowDisplayModeSwitch)
            .putBoolean("hud_resolution", sanitized.hud.resolution)
            .putBoolean("hud_dynamic_range", sanitized.hud.dynamicRange)
            .putBoolean("hud_playback_rate", sanitized.hud.playbackRate)
            .putBoolean("hud_clock", sanitized.hud.clock)
            .putBoolean("hud_network", sanitized.hud.network)
            .putBoolean("hud_cpu", sanitized.hud.cpu)
            .remove("caption_size")
            .remove("caption_position")
            .remove("caption_brightness")
            .putString("caption_theme", sanitized.captions.theme.name)
            .putString("caption_custom_font", sanitized.captions.customStyle.font.name)
            .putString("caption_custom_size", sanitized.captions.customStyle.size.name)
            .putString("caption_custom_position", sanitized.captions.customStyle.position.name)
            .putString("caption_custom_color", sanitized.captions.customStyle.color.name)
            .putString("caption_custom_background", sanitized.captions.customStyle.background.name)
            .putString("caption_custom_opacity", sanitized.captions.customStyle.opacity.name)
            .putString("caption_custom_edge", sanitized.captions.customStyle.edge.name)
            .putString("caption_custom_edge_color", sanitized.captions.customStyle.edgeColor.name)
            .putBoolean("caption_override_styled_text", sanitized.captions.overrideStyledText)
            .putBoolean("online_subtitles", sanitized.onlineSubtitles)
            .putBoolean("online_subtitles_assrt", sanitized.onlineSubtitleSources.assrt)
            .putBoolean("online_subtitles_opensubtitles", sanitized.onlineSubtitleSources.openSubtitles)
            .remove("segment_intro_order")
            .remove("segment_credits_order")
            .putStringSet("segment_intro_disabled", introOrder.disabled.mapTo(HashSet()) { it.name })
            .putStringSet("segment_credits_disabled", creditsOrder.disabled.mapTo(HashSet()) { it.name })
            .putInt("next_preload_threshold_percent", preload.thresholdPercent)
            .apply()
        hasLegacyCaptions = false
    }

    fun resetPlayback() = update(defaults.copy(
        captions = value.captions,
        onlineSubtitles = value.onlineSubtitles,
        onlineSubtitleSources = value.onlineSubtitleSources,
    ))

    private inline fun <reified T : Enum<T>> Map<String, *>.captionEnum(key: String, fallback: T): T {
        val stored = this[key]
        return enumValues<T>().firstOrNull { it.name == stored } ?: fallback
    }

    private fun readCaptions(): PlaybackCaptionPreferences {
        val stored = prefs.all
        val style = PlaybackCaptionStyle()
        if ("caption_theme" !in stored) {
            val migrated = style.copy(
                size = stored.captionEnum("caption_size", style.size),
                position = stored.captionEnum("caption_position", style.position),
                color = when (stored["caption_brightness"]) {
                    "Dim" -> PlaybackCaptionColor.Gray
                    "Soft" -> PlaybackCaptionColor.SoftWhite
                    else -> PlaybackCaptionColor.White
                },
            )
            return PlaybackCaptionPreferences(
                theme = if (migrated == style) PlaybackCaptionTheme.Outlined else PlaybackCaptionTheme.Custom,
                customStyle = migrated,
            )
        }
        return PlaybackCaptionPreferences(
            theme = stored.captionEnum("caption_theme", PlaybackCaptionTheme.Outlined),
            customStyle = PlaybackCaptionStyle(
                font = stored.captionEnum("caption_custom_font", style.font),
                size = stored.captionEnum("caption_custom_size", style.size),
                position = stored.captionEnum("caption_custom_position", style.position),
                color = stored.captionEnum("caption_custom_color", style.color),
                background = stored.captionEnum("caption_custom_background", style.background),
                opacity = stored.captionEnum("caption_custom_opacity", style.opacity),
                edge = stored.captionEnum("caption_custom_edge", style.edge),
                edgeColor = stored.captionEnum("caption_custom_edge_color", style.edgeColor),
            ),
            overrideStyledText = stored["caption_override_styled_text"] as? Boolean ?: false,
        )
    }

    private fun delaySeconds(key: String): Int =
        (prefs.all[key] as? Int)?.takeIf { it in 0..MaxSegmentDelaySeconds } ?: 0

    private fun mode(key: String, missing: PlaybackSegmentMode): PlaybackSegmentMode {
        val stored = prefs.all[key] ?: return missing
        return PlaybackSegmentMode.entries.firstOrNull { it.name == stored } ?: PlaybackSegmentMode.Prompt
    }

    private fun readSegmentDisabled(kind: String): PlaybackSegmentSourceOrder {
        val sources = PlaybackSegmentSource.entries
        fun source(name: String) = sources.firstOrNull { it.name == name }
        // A previous preference changed display order, not the trust of a source.
        val disabled = prefs.getStringSet("segment_${kind}_disabled", null).orEmpty().mapNotNullTo(HashSet(), ::source)
        return PlaybackSegmentSourceOrder(disabled = disabled)
    }
}
