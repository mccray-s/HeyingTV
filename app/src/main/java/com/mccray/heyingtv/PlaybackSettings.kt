package com.mccray.heyingtv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal val playbackSeekSteps = listOf(5, 10, 15, 30, 60)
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
    Default(0.08f), Lower(0.04f);
}

internal enum class PlaybackCaptionBrightness(val channel: Int) {
    Dim(175), Soft(215), White(255);
}

internal data class PlaybackCaptionPreferences(
    val size: PlaybackCaptionSize = PlaybackCaptionSize.Default,
    val position: PlaybackCaptionPosition = PlaybackCaptionPosition.Default,
    val brightness: PlaybackCaptionBrightness = PlaybackCaptionBrightness.White,
)

internal data class PlaybackPreferences(
    val seekStepSeconds: Int = 15,
    val hideAfterSeconds: Int = 5,
    val showRemainingTime: Boolean = false,
    val cacheSize: PlaybackCacheSize = PlaybackCacheSize.Default,
    val nextEpisodePreload: NextEpisodePreloadPreferences = NextEpisodePreloadPreferences(),
    val autoSkipLocalIntro: Boolean = false,
    val autoSkipLocalCredits: Boolean = false,
    val segmentSources: PlaybackSegmentSourcePreferences = PlaybackSegmentSourcePreferences(),
    val autoNextAtFixedCredits: Boolean = false,
    val allowDisplayModeSwitch: Boolean = false,
    val hud: PlaybackHudPreferences = PlaybackHudPreferences(),
    val captions: PlaybackCaptionPreferences = PlaybackCaptionPreferences(),
)

internal class PlaybackSettings(context: Context) {
    private val prefs = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)
    private val defaults = PlaybackPreferences()
    var value by mutableStateOf(PlaybackPreferences(
        seekStepSeconds = prefs.getInt("seek_seconds", defaults.seekStepSeconds)
            .takeIf { it in playbackSeekSteps } ?: defaults.seekStepSeconds,
        hideAfterSeconds = prefs.getInt("hide_seconds", defaults.hideAfterSeconds)
            .takeIf { it in playbackHideDelays } ?: defaults.hideAfterSeconds,
        showRemainingTime = prefs.getBoolean("remaining_time", defaults.showRemainingTime),
        cacheSize = PlaybackCacheSize.fromStored(prefs.getInt("cache_mib", defaults.cacheSize.mib)),
        nextEpisodePreload = NextEpisodePreloadPreferences(
            thresholdPercent = prefs.getInt("next_preload_threshold_percent", defaults.nextEpisodePreload.thresholdPercent),
        ).normalized(),
        autoSkipLocalIntro = prefs.getBoolean("auto_skip_local_intro", defaults.autoSkipLocalIntro),
        autoSkipLocalCredits = prefs.getBoolean("auto_skip_local_credits", defaults.autoSkipLocalCredits),
        segmentSources = PlaybackSegmentSourcePreferences(readSegmentOrder("intro"), readSegmentOrder("credits")),
        autoNextAtFixedCredits = prefs.getBoolean("auto_next_at_fixed_credits", false),
        allowDisplayModeSwitch = prefs.getBoolean("allow_display_mode_switch", defaults.allowDisplayModeSwitch),
        hud = PlaybackHudPreferences(
            resolution = prefs.getBoolean("hud_resolution", defaults.hud.resolution),
            dynamicRange = prefs.getBoolean("hud_dynamic_range", defaults.hud.dynamicRange),
            playbackRate = prefs.getBoolean("hud_playback_rate", defaults.hud.playbackRate),
            clock = prefs.getBoolean("hud_clock", defaults.hud.clock),
            network = prefs.getBoolean("hud_network", defaults.hud.network),
            cpu = prefs.getBoolean("hud_cpu", defaults.hud.cpu),
        ),
        captions = PlaybackCaptionPreferences(
            size = PlaybackCaptionSize.entries.firstOrNull { it.name == prefs.getString("caption_size", null) }
                ?: defaults.captions.size,
            position = PlaybackCaptionPosition.entries.firstOrNull { it.name == prefs.getString("caption_position", null) }
                ?: defaults.captions.position,
            brightness = PlaybackCaptionBrightness.entries.firstOrNull { it.name == prefs.getString("caption_brightness", null) }
                ?: defaults.captions.brightness,
        ),
    ))
        private set

    fun update(next: PlaybackPreferences) {
        val preload = next.nextEpisodePreload.normalized()
        val sanitized = if (preload === next.nextEpisodePreload) next else next.copy(nextEpisodePreload = preload)
        if (sanitized == value) return
        value = sanitized
        val introOrder = sanitized.segmentSources.intro
        val creditsOrder = sanitized.segmentSources.credits
        prefs.edit().putInt("seek_seconds", sanitized.seekStepSeconds).putInt("hide_seconds", sanitized.hideAfterSeconds)
            .putBoolean("remaining_time", sanitized.showRemainingTime).putInt("cache_mib", sanitized.cacheSize.mib)
            .putBoolean("auto_skip_local_intro", sanitized.autoSkipLocalIntro)
            .putBoolean("auto_skip_local_credits", sanitized.autoSkipLocalCredits)
            .putBoolean("auto_next_at_fixed_credits", sanitized.autoNextAtFixedCredits)
            .putBoolean("allow_display_mode_switch", sanitized.allowDisplayModeSwitch)
            .putBoolean("hud_resolution", sanitized.hud.resolution)
            .putBoolean("hud_dynamic_range", sanitized.hud.dynamicRange)
            .putBoolean("hud_playback_rate", sanitized.hud.playbackRate)
            .putBoolean("hud_clock", sanitized.hud.clock)
            .putBoolean("hud_network", sanitized.hud.network)
            .putBoolean("hud_cpu", sanitized.hud.cpu)
            .putString("caption_size", sanitized.captions.size.name)
            .putString("caption_position", sanitized.captions.position.name)
            .putString("caption_brightness", sanitized.captions.brightness.name)
            .putString("segment_intro_order", introOrder.order.joinToString(",") { it.name })
            .putString("segment_credits_order", creditsOrder.order.joinToString(",") { it.name })
            .putStringSet("segment_intro_disabled", introOrder.disabled.mapTo(HashSet()) { it.name })
            .putStringSet("segment_credits_disabled", creditsOrder.disabled.mapTo(HashSet()) { it.name })
            .putInt("next_preload_threshold_percent", preload.thresholdPercent)
            .apply()
    }

    fun reset() = update(defaults)

    private fun readSegmentOrder(kind: String): PlaybackSegmentSourceOrder {
        val sources = PlaybackSegmentSource.entries
        fun source(name: String) = sources.firstOrNull { it.name == name }
        val stored = prefs.getString("segment_${kind}_order", null)?.split(',').orEmpty().mapNotNull(::source).distinct()
        val disabled = prefs.getStringSet("segment_${kind}_disabled", null).orEmpty().mapNotNullTo(HashSet(), ::source)
        return PlaybackSegmentSourceOrder(stored + sources.filterNot { it in stored }, disabled)
    }
}
