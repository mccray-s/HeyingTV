package com.mccray.heyingtv.ui

import android.os.Build
import android.view.Display
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.mccray.heyingtv.PlaybackDisplayMode
import com.mccray.heyingtv.matchPlaybackFrameRate

@Composable
internal fun PlaybackDisplayMatching(window: Window?, display: Display?, enabled: Boolean,
    fps: Float?, speed: Float, hdr: Boolean,
) {
    if (window == null || display == null || !enabled) return
    val lease = remember(window, display) { PlaybackDisplayLease(window, display) }
    DisposableEffect(lease) { onDispose { lease.release() } }
    // A replacement decoder has no format yet; keep the mode rather than switching twice.
    LaunchedEffect(lease, fps, speed, hdr) { if (fps != null) lease.match(fps, speed, hdr) }
}

private class PlaybackDisplayLease(private val window: Window, private val display: Display) {
    private val originalPreference = window.attributes.preferredDisplayModeId
    private val originalMode = display.mode
    private var selectedId: Int? = null

    fun match(fps: Float, speed: Float, hdr: Boolean) {
        if (display.mode.physicalWidth != originalMode.physicalWidth || display.mode.physicalHeight != originalMode.physicalHeight) {
            release()
            return
        }
        // Mode-specific HDR declarations are only available on API 34+. Do not opt HDR into
        // a forced display switch on older devices; Media3's seamless hint remains in place.
        if (hdr && Build.VERSION.SDK_INT < 34) {
            release()
            return
        }
        val modes = display.supportedModes.asSequence().filter { candidate ->
            !hdr || Build.VERSION.SDK_INT >= 34 && originalMode.supportedHdrTypes.all { it in candidate.supportedHdrTypes }
        }.map { it.toPlaybackMode() }.asIterable()
        val next = matchPlaybackFrameRate(fps, originalMode.toPlaybackMode(), modes, speed)
        if (next == null) release() else if (next != selectedId) {
            val attributes = window.attributes
            attributes.preferredDisplayModeId = next
            window.attributes = attributes
            selectedId = next
        }
    }

    fun release() {
        val selected = selectedId ?: return
        val attributes = window.attributes
        if (attributes.preferredDisplayModeId == selected) {
            attributes.preferredDisplayModeId = originalPreference
            window.attributes = attributes
        }
        selectedId = null
    }
}

private fun Display.Mode.toPlaybackMode() = PlaybackDisplayMode(modeId, physicalWidth, physicalHeight, refreshRate)
