package com.mccray.heyingtv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentKey
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMarks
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
    var rules by mutableStateOf<PlaybackSegmentRules?>(null)
        private set
    val editMarks get() = rules?.editingAt(selectedScope)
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
        target: PlaybackSegmentScope = selectedScope,
        update: (PlaybackSegmentMarks) -> PlaybackSegmentMarks?,
    ): Boolean {
        val previous = rules?.editingAt(target) ?: return false
        if (saving || target !in scopes) return false
        notice = null
        val next = update(previous)
        if (next == null) {
            notice = R.string.segments_invalid_boundary
            return false
        }
        if (next != previous) save(scope) { store.save(key, target, kind, next) }
        return true
    }

    fun saveRange(scope: CoroutineScope, kind: PlaybackSegmentKind, segment: PlaybackSegment,
        target: PlaybackSegmentScope = selectedScope): Boolean = edit(scope, kind, target) {
        if (segment.toEnd) it.withTerminalCredits(segment.startMs, key.durationMs)
        else it.withRange(kind, segment, key.durationMs)
    }

    fun toggleEpisodeDisabled(scope: CoroutineScope, kind: PlaybackSegmentKind) {
        val disabled = rules?.episodeDisabled ?: return
        save(scope) { store.setEpisodeDisabled(key, kind, kind !in disabled) }
    }

    private fun save(scope: CoroutineScope, action: suspend () -> Boolean) {
        if (saving) return
        saving = true
        notice = null
        scope.launch {
            try {
                if (action()) load() else notice = R.string.segments_save_failed
            } finally {
                saving = false
            }
        }
    }
}
