package com.mccray.heyingtv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentDraft
import com.mccray.heyingtv.PlaybackSegmentKey
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentRules
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentStore
import com.mccray.heyingtv.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class LocalPlaybackSegmentEdits(
    private val store: PlaybackSegmentStore,
    private val key: PlaybackSegmentKey,
) {
    val scopes = key.scopes
    val defaultScope = if (PlaybackSegmentScope.Season in scopes) PlaybackSegmentScope.Season else scopes.first()
    var rules by mutableStateOf<PlaybackSegmentRules?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Int?>(null)
        private set

    suspend fun load() { rules = store.load(key) }

    fun clearNotice() { notice = null }

    fun saveRange(
        scope: CoroutineScope,
        kind: PlaybackSegmentKind,
        segment: PlaybackSegment,
        target: PlaybackSegmentScope,
        onSaved: () -> Unit = {},
    ): Boolean {
        val previous = rules?.at(target) ?: return false
        if (saving || target !in scopes) return false
        val complete = PlaybackSegmentDraft(
            segment.startMs,
            segment.endMs.takeUnless { segment.toEnd && it == key.durationMs },
            segment.toEnd,
        ).complete(kind, key.durationMs, key.isEpisode)
        val next = complete?.let { previous.withRange(kind, it, key.durationMs) }
        if (next == null) {
            notice = R.string.segments_invalid_boundary
            return false
        }
        save(scope, onSaved, { it.at(target).get(kind) == complete && it.draft(kind) == null }) {
            store.save(key, target, kind, next)
        }
        return true
    }

    fun saveDraft(
        scope: CoroutineScope,
        kind: PlaybackSegmentKind,
        draft: PlaybackSegmentDraft,
        onSaved: () -> Unit = {},
    ): Boolean {
        if (saving || rules == null) return false
        if (!draft.isValid(kind, key.durationMs, key.isEpisode)) {
            notice = R.string.segments_invalid_boundary
            return false
        }
        save(scope, onSaved, { it.draft(kind) == draft }) { store.saveDraft(key, kind, draft) }
        return true
    }

    fun delete(scope: CoroutineScope, kind: PlaybackSegmentKind, target: PlaybackSegmentScope) {
        val previous = rules?.at(target) ?: return
        if (saving || target !in scopes) return
        save(scope, verify = { it.at(target).get(kind) == null }) {
            store.save(key, target, kind, previous.without(kind))
        }
    }

    fun discardDraft(scope: CoroutineScope, kind: PlaybackSegmentKind) {
        if (rules?.draft(kind) == null) return
        save(scope, verify = { it.draft(kind) == null }) { store.discardDraft(key, kind) }
    }

    fun toggleEpisodeDisabled(scope: CoroutineScope, kind: PlaybackSegmentKind) {
        val disabled = rules?.episodeDisabled ?: return
        save(scope, verify = { (kind in it.episodeDisabled) == (kind !in disabled) }) {
            store.setEpisodeDisabled(key, kind, kind !in disabled)
        }
    }

    private fun save(
        scope: CoroutineScope,
        onSaved: () -> Unit = {},
        verify: (PlaybackSegmentRules) -> Boolean,
        action: suspend () -> Boolean,
    ) {
        if (saving) return
        saving = true
        notice = null
        scope.launch {
            var verified = false
            try {
                if (action()) {
                    val loaded = store.load(key)
                    rules = loaded
                    verified = verify(loaded)
                }
                if (!verified) notice = R.string.segments_save_failed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = R.string.segments_save_failed
            } finally {
                saving = false
            }
            if (verified) onSaved()
        }
    }
}
