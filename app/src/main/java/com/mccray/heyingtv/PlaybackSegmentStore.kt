package com.mccray.heyingtv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal data class PlaybackSegmentKey(
    val namespace: String,
    val itemId: String,
    val sourceId: String,
    val durationMs: Long,
) {
    internal fun storageKey(): String = danmakuBindingKey(namespace, itemId, sourceId, durationMs.toString())
}

internal class PlaybackSegmentStore(context: Context) {
    private val application = context.applicationContext

    suspend fun load(key: PlaybackSegmentKey): PlaybackSegmentMarks = withContext(Dispatchers.IO) {
        val prefs = application.getSharedPreferences("playback_segments", Context.MODE_PRIVATE)
        val raw = try {
            prefs.getString(key.storageKey(), null)
        } catch (_: ClassCastException) {
            null
        }
        PlaybackSegmentRecord.decode(raw, key.durationMs)
    }

    suspend fun save(key: PlaybackSegmentKey, marks: PlaybackSegmentMarks): Boolean = withContext(Dispatchers.IO) {
        if (!marks.isValid(key.durationMs)) return@withContext false
        val editor = application.getSharedPreferences("playback_segments", Context.MODE_PRIVATE).edit()
        val digest = key.storageKey()
        if (marks == PlaybackSegmentMarks()) editor.remove(digest)
        else editor.putString(digest, PlaybackSegmentRecord.encode(marks))
        editor.commit()
    }
}

/** Only boundaries are serialized; the media identity stays in the hashed preference key. */
internal object PlaybackSegmentRecord {
    fun encode(marks: PlaybackSegmentMarks): String = JSONObject().apply {
        put("version", 1)
        fun segment(name: String, value: PlaybackSegment?) {
            if (value == null) return
            put(name, JSONObject().apply {
                put("startMs", value.startMs)
                value.endMs?.let { put("endMs", it) }
            })
        }
        segment("intro", marks.intro)
        segment("credits", marks.credits)
        marks.pendingKind?.let { put("pendingKind", it.name) }
    }.toString()

    fun decode(raw: String?, durationMs: Long): PlaybackSegmentMarks {
        if (raw == null) return PlaybackSegmentMarks()
        return try {
            val json = JSONObject(raw)
            // Do not coerce strings, fractions, nulls or unknown versions into actionable boundaries.
            if (json.get("version") != 1) return PlaybackSegmentMarks()
            fun time(json: JSONObject, name: String): Long {
                val value = json.get(name)
                return when (value) {
                    is Int -> value.toLong()
                    is Long -> value
                    else -> throw JSONException("Invalid boundary")
                }
            }
            fun segment(name: String): PlaybackSegment? {
                if (!json.has(name)) return null
                val value = json.getJSONObject(name)
                return PlaybackSegment(time(value, "startMs"),
                    if (value.has("endMs")) time(value, "endMs") else null)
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
