package com.mccray.heyingtv.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mccray.heyingtv.PlaybackSegmentKey
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentRules
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentStore
import com.mccray.heyingtv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class LocalPlaybackSegmentEdits(
    private val store: PlaybackSegmentStore,
    private val key: PlaybackSegmentKey,
) {
    val scopes = key.scopes
    var selectedScope by mutableStateOf(if (PlaybackSegmentScope.Season in scopes) PlaybackSegmentScope.Season else scopes.first())
        private set
    private var rules by mutableStateOf<PlaybackSegmentRules?>(null)
    val marks by derivedStateOf { rules?.resolve(key.durationMs) }
    val editMarks get() = rules?.at(selectedScope)
    var saving by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Int?>(null)
        private set

    suspend fun load() { rules = store.load(key) }

    fun selectScope(scope: PlaybackSegmentScope) {
        if (!saving && scope in scopes) {
            selectedScope = scope
            clearNotice()
        }
    }

    fun clearNotice() { notice = null }

    fun edit(
        scope: CoroutineScope,
        kind: PlaybackSegmentKind,
        onSaved: () -> Unit = {},
        update: (PlaybackSegmentMarks) -> PlaybackSegmentMarks?,
    ) {
        val previous = editMarks ?: return
        if (saving) return
        notice = null
        val next = update(previous)
        if (next == null) {
            notice = R.string.segments_invalid_boundary
            return
        }
        if (next == previous) return
        saving = true
        val target = selectedScope
        scope.launch {
            try {
                if (store.save(key, target, kind, next)) {
                    onSaved()
                    load()
                } else notice = R.string.segments_save_failed
            } finally {
                saving = false
            }
        }
    }
}
