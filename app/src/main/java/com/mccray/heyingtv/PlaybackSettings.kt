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
internal val nextEpisodePreloadDurations = listOf(30, 60, 120, 300)
internal val nextEpisodePreloadCacheSizes = listOf(32, 64, 128, 256, 512)

internal fun stepPreloadThreshold(current: Int, direction: Int): Int =
    if (current == 0) DefaultPreloadThreshold
    else (current + direction * PreloadThresholdStep).coerceIn(0, MaxPreloadThreshold)

private fun Int.isPreloadThreshold(): Boolean = this in 0..MaxPreloadThreshold && this % PreloadThresholdStep == 0

internal data class NextEpisodePreloadPreferences(
    val thresholdPercent: Int = DefaultPreloadThreshold,
    val durationSeconds: Int = 30,
    val cacheMiB: Int = 64,
) {
    val durationMs: Long get() = durationSeconds * 1_000L
    val maxBytes: Long get() = cacheMiB * 1_048_576L
}

internal fun NextEpisodePreloadPreferences.normalized(): NextEpisodePreloadPreferences {
    if (thresholdPercent.isPreloadThreshold() &&
        durationSeconds in nextEpisodePreloadDurations && cacheMiB in nextEpisodePreloadCacheSizes) return this
    val defaults = NextEpisodePreloadPreferences()
    return copy(
        thresholdPercent = thresholdPercent.takeIf { it.isPreloadThreshold() } ?: defaults.thresholdPercent,
        durationSeconds = durationSeconds.takeIf { it in nextEpisodePreloadDurations } ?: defaults.durationSeconds,
        cacheMiB = when (cacheMiB) {
            16 -> nextEpisodePreloadCacheSizes.first()
            in nextEpisodePreloadCacheSizes -> cacheMiB
            else -> defaults.cacheMiB
        },
    )
}

internal enum class PlaybackCacheSize(val mib: Int) {
    Off(0), Half(512), One(1024), Two(2048), Four(4096);

    val bytes: Long get() = mib * 1_048_576L
}

internal data class PlaybackPreferences(
    val seekStepSeconds: Int = 15,
    val hideAfterSeconds: Int = 5,
    val showRemainingTime: Boolean = false,
    val cacheSize: PlaybackCacheSize = PlaybackCacheSize.Off,
    val nextEpisodePreload: NextEpisodePreloadPreferences = NextEpisodePreloadPreferences(),
    val autoSkipLocalIntro: Boolean = false,
    val autoSkipLocalCredits: Boolean = false,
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
        cacheSize = PlaybackCacheSize.entries.firstOrNull { it.mib == prefs.getInt("cache_mib", 0) } ?: defaults.cacheSize,
        nextEpisodePreload = NextEpisodePreloadPreferences(
            thresholdPercent = prefs.getInt("next_preload_threshold_percent", defaults.nextEpisodePreload.thresholdPercent),
            durationSeconds = prefs.getInt("next_preload_duration_seconds", defaults.nextEpisodePreload.durationSeconds),
            cacheMiB = prefs.getInt("next_preload_cache_mib", defaults.nextEpisodePreload.cacheMiB),
        ).normalized(),
        autoSkipLocalIntro = prefs.getBoolean("auto_skip_local_intro", defaults.autoSkipLocalIntro),
        autoSkipLocalCredits = prefs.getBoolean("auto_skip_local_credits", defaults.autoSkipLocalCredits),
    ))
        private set

    fun update(next: PlaybackPreferences) {
        val preload = next.nextEpisodePreload.normalized()
        val sanitized = if (preload === next.nextEpisodePreload) next else next.copy(nextEpisodePreload = preload)
        if (sanitized == value) return
        value = sanitized
        prefs.edit().putInt("seek_seconds", sanitized.seekStepSeconds).putInt("hide_seconds", sanitized.hideAfterSeconds)
            .putBoolean("remaining_time", sanitized.showRemainingTime).putInt("cache_mib", sanitized.cacheSize.mib)
            .putBoolean("auto_skip_local_intro", sanitized.autoSkipLocalIntro)
            .putBoolean("auto_skip_local_credits", sanitized.autoSkipLocalCredits)
            .putInt("next_preload_threshold_percent", preload.thresholdPercent)
            .putInt("next_preload_duration_seconds", preload.durationSeconds)
            .putInt("next_preload_cache_mib", preload.cacheMiB).apply()
    }

    fun reset() = update(defaults)
}
