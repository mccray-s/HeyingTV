package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.R

@Composable
internal fun PlaybackMorePanel(
    showSegments: Boolean,
    showVersions: Boolean,
    restoreVersions: Boolean,
    onSegments: () -> Unit,
    onVersions: () -> Unit,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val segmentsFocus = remember { FocusRequester() }
    val versionsFocus = remember { FocusRequester() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tv_playback_more), Modifier.weight(1f), fontSize = 24.sp)
        ClosePlaybackPanel(onClose, Modifier.focusRequester(closeFocus).focusProperties {
            up = FocusRequester.Cancel
            down = if (showSegments) segmentsFocus else if (showVersions) versionsFocus else FocusRequester.Cancel
            left = FocusRequester.Cancel
            right = FocusRequester.Cancel
        })
    }
    if (showSegments) PlaybackAction(stringResource(R.string.segments_title), onSegments,
        Modifier.fillMaxWidth().focusRequester(segmentsFocus).focusProperties {
            up = closeFocus
            down = if (showVersions) versionsFocus else FocusRequester.Cancel
            left = FocusRequester.Cancel
            right = FocusRequester.Cancel
        })
    if (showVersions) PlaybackAction(stringResource(R.string.tv_playback_versions), onVersions,
        Modifier.fillMaxWidth().focusRequester(versionsFocus).focusProperties {
            up = if (showSegments) segmentsFocus else closeFocus
            down = FocusRequester.Cancel
            left = FocusRequester.Cancel
            right = FocusRequester.Cancel
        })
    LaunchedEffect(windowFocused, showSegments, showVersions) {
        if (!windowFocused) return@LaunchedEffect
        when {
            restoreVersions && showVersions -> versionsFocus
            showSegments -> segmentsFocus
            showVersions -> versionsFocus
            else -> closeFocus
        }.requestFocus()
    }
}
