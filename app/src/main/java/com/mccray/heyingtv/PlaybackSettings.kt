package com.mccray.heyingtv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal val playbackSeekSteps = listOf(5, 10, 15, 30, 60)
internal val playbackHideDelays = listOf(3, 5, 8, 10, 0)

internal enum class PlaybackCacheSize(val mib: Int) {
    Off(0), Half(512), One(1024), Two(2048), Four(4096);

    val bytes: Long get() = mib * 1_048_576L
}

internal data class PlaybackPreferences(
    val seekStepSeconds: Int = 15,
    val hideAfterSeconds: Int = 5,
    val showRemainingTime: Boolean = false,
    val cacheSize: PlaybackCacheSize = PlaybackCacheSize.Off,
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
    ))
        private set

    fun update(next: PlaybackPreferences) {
        if (next == value) return
        value = next
        prefs.edit().putInt("seek_seconds", next.seekStepSeconds).putInt("hide_seconds", next.hideAfterSeconds)
            .putBoolean("remaining_time", next.showRemainingTime).putInt("cache_mib", next.cacheSize.mib).apply()
    }

    fun reset() = update(defaults)
}
