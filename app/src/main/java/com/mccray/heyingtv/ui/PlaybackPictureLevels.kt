package com.mccray.heyingtv.ui

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.Window
import kotlin.math.roundToInt

internal class PlaybackPictureLevels(private val context: Context, private val window: Window?) {
    private var previousBrightness: Float? = null

    fun startBrightness(): ((Float) -> Int)? {
        val w = window ?: return null
        val before = w.attributes.screenBrightness
        val initial = (before.takeIf { it >= 0f }
            ?: (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)) * 100
        var applied = (before * 100).roundToInt()
        return { delta ->
            val percent = (initial + delta * 100).roundToInt().coerceIn(5, 100)
            if (percent != applied) {
                if (previousBrightness == null) previousBrightness = before
                applyBrightness(w, percent / 100f)
                applied = percent
            }
            percent
        }
    }

    fun startVolume(): ((Float) -> Int?)? {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null
        if (audio.isVolumeFixed) return null
        val stream = AudioManager.STREAM_MUSIC
        val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
        val max = audio.getStreamMaxVolume(stream)
        val span = max - min
        if (span <= 0) return null
        val initial = audio.getStreamVolume(stream)
        var requested = initial
        var actual = initial
        return adjust@{ delta ->
            val target = (initial + delta * span).roundToInt().coerceIn(min, max)
            if (target != requested) {
                requested = target
                try {
                    // No system slider: the player shows the actual media volume instead.
                    audio.setStreamVolume(stream, target, 0)
                    actual = audio.getStreamVolume(stream)
                } catch (_: SecurityException) {
                    // Android may prevent changes that would affect Do Not Disturb.
                    return@adjust null
                }
            }
            ((actual - min) * 100f / span).roundToInt().coerceIn(0, 100)
        }
    }

    fun restoreBrightness() {
        val before = previousBrightness ?: return
        window?.let { applyBrightness(it, before) }
        previousBrightness = null
    }

    private fun applyBrightness(window: Window, value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }
}
