package com.mccray.heyingtv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mccray.heyingtv.PlaybackSegmentKey
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentStore
import com.mccray.heyingtv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class LocalPlaybackSegmentEdits(
    private val store: PlaybackSegmentStore,
    private val key: PlaybackSegmentKey,
) {
    var marks by mutableStateOf<PlaybackSegmentMarks?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Int?>(null)
        private set

    suspend fun load() { marks = store.load(key) }

    fun clearNotice() { notice = null }

    fun edit(
        scope: CoroutineScope,
        onSaved: () -> Unit = {},
        update: (PlaybackSegmentMarks) -> PlaybackSegmentMarks?,
    ) {
        val previous = marks ?: return
        if (saving) return
        notice = null
        val next = update(previous)
        if (next == null) {
            notice = R.string.segments_invalid_boundary
            return
        }
        if (next == previous) return
        saving = true
        scope.launch {
            try {
                if (store.save(key, next)) {
                    onSaved()
                    marks = next
                } else notice = R.string.segments_save_failed
            } finally {
                saving = false
            }
        }
    }
}
