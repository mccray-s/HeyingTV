package com.mccray.heyingtv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal data class PlaybackSegmentKey(
    val namespace: String,
    val itemId: String,
    val sourceId: String,
    val durationMs: Long,
    val seriesId: String? = null,
    val seasonNumber: Int? = null,
    val reportedDurationMs: Long = 0,
    val isEpisode: Boolean = false,
) {
    internal fun storageKey(): String = danmakuBindingKey(namespace, itemId, sourceId, durationMs.toString())
    fun durationIndexKey(): String = danmakuBindingKey("playback-segment-duration", namespace, itemId, sourceId)
    fun disabledKey(kind: PlaybackSegmentKind): String =
        danmakuBindingKey("playback-segment-disabled", namespace, itemId, kind.name)

    // Player and Emby can round the same timeline differently. Never borrow timings from another cut.
    fun canReuseDuration(other: Long): Boolean = other > 0 && kotlin.math.abs(durationMs - other) <= 1_000

    val scopes: List<PlaybackSegmentScope>
        get() = when {
            seriesId == null || seasonNumber == 0 -> listOf(PlaybackSegmentScope.Episode)
            seasonNumber == null -> listOf(PlaybackSegmentScope.Episode, PlaybackSegmentScope.Series)
            else -> PlaybackSegmentScope.entries
        }

    fun templateKey(scope: PlaybackSegmentScope, kind: PlaybackSegmentKind): String? {
        if (scope == PlaybackSegmentScope.Episode || scope !in scopes) return null
        return danmakuBindingKey(
            "playback-segment-template-v1", namespace, requireNotNull(seriesId), scope.name,
            if (scope == PlaybackSegmentScope.Season) requireNotNull(seasonNumber).toString() else "", kind.name,
        )
    }

    fun draftKey(templateKey: String, episodeKey: String): String =
        danmakuBindingKey("playback-segment-draft-v1", templateKey, episodeKey)
}

internal fun EmbyItem.segmentKey(namespace: String, sourceId: String, durationMs: Long, reportedDurationMs: Long = 0):
    PlaybackSegmentKey = PlaybackSegmentKey(namespace, id, sourceId, durationMs,
        seriesId.takeIf { kind == EmbyKind.EPISODE }, seasonNumber, reportedDurationMs, kind == EmbyKind.EPISODE)

internal class PlaybackSegmentStore(context: Context) {
    private val application = context.applicationContext
    var revision by mutableIntStateOf(0)
        private set

    suspend fun load(key: PlaybackSegmentKey): PlaybackSegmentRules = withContext(Dispatchers.IO) {
        val prefs = application.getSharedPreferences("playback_segments", Context.MODE_PRIVATE)
        fun record(storageKey: String): String? = try {
            prefs.getString(storageKey, null)
        } catch (_: ClassCastException) {
            null
        }
        val digest = key.storageKey()
        fun readEpisode(duration: Long): PlaybackSegmentMarks? {
            val raw = record(key.copy(durationMs = duration).storageKey()) ?: return null
            return PlaybackSegmentRecord.decodeEpisode(raw, duration, key.durationMs, key.isEpisode)
        }
        val episode = record(key.durationIndexKey())?.toLongOrNull()?.takeIf(key::canReuseDuration)?.let(::readEpisode)
            ?: readEpisode(key.durationMs)
            ?: key.reportedDurationMs.takeIf(key::canReuseDuration)?.let(::readEpisode)
            ?: PlaybackSegmentMarks()
        val drafts = mutableMapOf<PlaybackSegmentScope, PlaybackSegmentMarks>()
        fun shared(scope: PlaybackSegmentScope): PlaybackSegmentMarks {
            var pendingIntro: PlaybackSegment? = null
            var pendingCredits: PlaybackSegment? = null
            fun segment(kind: PlaybackSegmentKind): PlaybackSegment? {
                val storageKey = key.templateKey(scope, kind) ?: return null
                val draft = record(key.draftKey(storageKey, digest))?.toLongOrNull()
                    ?.takeIf { it in 0 until key.durationMs }?.let { PlaybackSegment(it) }
                if (kind == PlaybackSegmentKind.Intro) pendingIntro = draft else pendingCredits = draft
                return PlaybackSegmentRecord.decodeTemplate(record(storageKey), kind)?.forPlayback(kind, key.durationMs)
            }
            val intro = segment(PlaybackSegmentKind.Intro)
            val credits = segment(PlaybackSegmentKind.Credits)
            val pending = when {
                pendingIntro != null -> PlaybackSegmentKind.Intro
                pendingCredits != null -> PlaybackSegmentKind.Credits
                else -> null
            }
            if (pending != null) drafts[scope] = PlaybackSegmentMarks(pendingIntro, pendingCredits, pending)
            return PlaybackSegmentMarks(intro, credits)
        }

        PlaybackSegmentRules(
            episode,
            shared(PlaybackSegmentScope.Season),
            shared(PlaybackSegmentScope.Series),
            PlaybackSegmentKind.entries.filterTo(mutableSetOf()) { prefs.contains(key.disabledKey(it)) },
            drafts,
        )
    }

    suspend fun save(
        key: PlaybackSegmentKey,
        scope: PlaybackSegmentScope,
        kind: PlaybackSegmentKind,
        marks: PlaybackSegmentMarks,
    ): Boolean {
        if (scope !in key.scopes || !marks.isValid(key.durationMs)) return false
        if (scope == PlaybackSegmentScope.Episode && !key.isEpisode && marks.credits?.toEnd == true) return false
        val saved = withContext(Dispatchers.IO) {
            val prefs = application.getSharedPreferences("playback_segments", Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val digest = key.storageKey()
            if (scope == PlaybackSegmentScope.Episode) {
                // Keep an empty record when deleting old markers so a rounded duration can't resurrect them.
                editor.putString(digest, PlaybackSegmentRecord.encode(marks))
                editor.putString(key.durationIndexKey(), key.durationMs.toString())
            } else {
                val storageKey = requireNotNull(key.templateKey(scope, kind))
                val draftKey = key.draftKey(storageKey, digest)
                val segment = marks.get(kind)
                when {
                    segment == null -> editor.remove(if (prefs.contains(draftKey)) draftKey else storageKey)
                    segment.isDraft -> editor.putString(draftKey, segment.startMs.toString())
                    else -> editor.remove(draftKey).putString(storageKey, PlaybackSegmentRecord.encodeTemplate(
                        PlaybackSegmentTemplate(segment, key.durationMs), kind,
                    ))
                }
            }
            editor.commit()
        }
        if (saved) revision++
        return saved
    }

    suspend fun setEpisodeDisabled(key: PlaybackSegmentKey, kind: PlaybackSegmentKind, disabled: Boolean): Boolean {
        val saved = withContext(Dispatchers.IO) {
            val editor = application.getSharedPreferences("playback_segments", Context.MODE_PRIVATE).edit()
            val name = key.disabledKey(kind)
            if (disabled) editor.putBoolean(name, true) else editor.remove(name)
            editor.commit()
        }
        if (saved) revision++
        return saved
    }
}

/** Media identities are hashed; shared records retain the reference duration for safe projection. */
internal object PlaybackSegmentRecord {
    fun encodeTemplate(template: PlaybackSegmentTemplate, kind: PlaybackSegmentKind): String = JSONObject().apply {
        put("durationMs", template.referenceDurationMs)
        val marks = if (kind == PlaybackSegmentKind.Intro) PlaybackSegmentMarks(intro = template.segment)
            else PlaybackSegmentMarks(credits = template.segment)
        put("marks", encode(marks))
    }.toString()

    fun decodeTemplate(raw: String?, kind: PlaybackSegmentKind): PlaybackSegmentTemplate? {
        if (raw == null) return null
        return try {
            val json = JSONObject(raw)
            val duration = integer(json, "durationMs").takeIf { it > 0 } ?: return null
            decode(json.getString("marks"), duration, isEpisode = true).get(kind)
                ?.takeUnless { it.isDraft }?.let { PlaybackSegmentTemplate(it, duration) }
        } catch (_: JSONException) {
            null
        }
    }

    fun encode(marks: PlaybackSegmentMarks): String = JSONObject().apply {
        put("version", 2)
        fun segment(name: String, value: PlaybackSegment?) {
            if (value == null) return
            put(name, JSONObject().apply {
                put("startMs", value.startMs)
                if (value.toEnd) put("toEnd", true) else value.endMs?.let { put("endMs", it) }
            })
        }
        segment("intro", marks.intro)
        segment("credits", marks.credits)
        marks.pendingKind?.let { put("pendingKind", it.name) }
    }.toString()

    fun decodeEpisode(
        raw: String, recordedDuration: Long, actualDuration: Long, isEpisode: Boolean = false,
    ): PlaybackSegmentMarks {
        val marks = decode(raw, recordedDuration, isEpisode)
        if (recordedDuration == actualDuration) return marks
        fun carry(segment: PlaybackSegment?): PlaybackSegment? = segment?.let {
            val adjusted = if (it.endMs == recordedDuration) it.copy(endMs = actualDuration) else it
            adjusted.takeIf { it.fits(actualDuration) }
        }
        val intro = carry(marks.intro)
        val credits = carry(marks.credits)
        return PlaybackSegmentMarks(intro, credits, marks.pendingKind?.takeIf {
            if (it == PlaybackSegmentKind.Intro) intro?.isDraft == true else credits?.isDraft == true
        })
    }

    private fun integer(json: JSONObject, name: String): Long = when (val value = json.get(name)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw JSONException("Invalid boundary")
    }

    fun decode(raw: String?, durationMs: Long, isEpisode: Boolean = false): PlaybackSegmentMarks {
        if (raw == null) return PlaybackSegmentMarks()
        return try {
            val json = JSONObject(raw)
            // Do not coerce strings, fractions, nulls or unknown versions into actionable boundaries.
            val version = json.get("version")
            if (version != 1 && version != 2) return PlaybackSegmentMarks()
            fun segment(name: String): PlaybackSegment? {
                if (!json.has(name)) return null
                val value = json.getJSONObject(name)
                val start = integer(value, "startMs")
                val end = if (value.has("endMs")) integer(value, "endMs") else null
                val toEnd = if (value.has("toEnd")) {
                    if (version != 2 || !isEpisode || name != "credits" || end != null || value.get("toEnd") != true) {
                        throw JSONException("Invalid terminal credits")
                    }
                    true
                } else version == 1 && isEpisode && name == "credits" && end == durationMs
                return PlaybackSegment(start, end.takeUnless { toEnd }, toEnd)
            }
            val pending = if (json.has("pendingKind")) {
                when (json.get("pendingKind")) {
                    "Intro" -> PlaybackSegmentKind.Intro
                    "Credits" -> PlaybackSegmentKind.Credits
                    else -> return PlaybackSegmentMarks()
                }
            } else null
            PlaybackSegmentMarks(segment("intro"), segment("credits"), pending)
                .takeIf { it.isValid(durationMs) } ?: PlaybackSegmentMarks()
        } catch (_: JSONException) {
            PlaybackSegmentMarks()
        }
    }
}
