package com.mccray.heyingtv

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class CachedOnlineSubtitle(
    val label: String,
    val language: String?,
    val extension: String,
    val bytes: ByteArray,
    val releaseKey: String? = null,
)

/** Keep the last download per server, account, item and version outside the evictable video cache. */
internal class OnlineSubtitleCache(context: Context, namespace: String, stream: EmbyStream) {
    private val isEpisode = stream.item.kind == EmbyKind.EPISODE
    private val name = danmakuBindingKey(namespace, stream.item.id, stream.sourceId, stream.sourceDurationMs.toString())
    private val file = AtomicFile(File(File(context.noBackupFilesDir, "online-subtitles"), name))
    private val legacy = AtomicFile(File(File(context.cacheDir, "online-subtitles"), name))

    suspend fun read(): CachedOnlineSubtitle? = withContext(Dispatchers.IO) {
        synchronized(storageLock) {
            readFile(file)?.let { return@synchronized it }
            val subtitle = readFile(legacy) ?: return@synchronized null
            try {
                saveFile(subtitle)
                legacy.delete()
            } catch (_: IOException) {
                // The old copy remains usable if the device can't promote it.
            }
            subtitle
        }
    }

    private fun readFile(candidate: AtomicFile): CachedOnlineSubtitle? {
        try {
            DataInputStream(candidate.openRead().buffered()).use { input ->
                val label = input.readUTF()
                // Older versions stored the collection title instead of the downloaded member.
                if (isEpisode && isSubtitleCollectionLabel(label)) return null
                val language = input.readUTF().ifEmpty { null }
                val extension = input.readUTF()
                val size = input.readInt()
                if (size !in 1..MaxBytes || subtitleMime(extension) == null) return null
                val bytes = ByteArray(size).also(input::readFully)
                // Older files ended at the last subtitle byte.
                val releaseKey = try { input.readUTF().ifEmpty { null } } catch (_: EOFException) { null }
                return CachedOnlineSubtitle(label, language, extension, bytes, releaseKey)
            }
        } catch (_: FileNotFoundException) {
            return null
        }
    }

    suspend fun save(subtitle: CachedOnlineSubtitle) = withContext(Dispatchers.IO) {
        synchronized(storageLock) { saveFile(subtitle) }
    }

    private fun saveFile(subtitle: CachedOnlineSubtitle) {
        if (subtitle.bytes.size !in 1..MaxBytes || subtitleMime(subtitle.extension) == null) {
            throw IOException("Unsupported online subtitle")
        }
        val stream = file.startWrite()
        try {
            val output = DataOutputStream(stream.buffered())
            output.writeUTF(subtitle.label)
            output.writeUTF(subtitle.language.orEmpty())
            output.writeUTF(subtitle.extension)
            output.writeInt(subtitle.bytes.size)
            output.write(subtitle.bytes)
            output.writeUTF(subtitle.releaseKey.orEmpty())
            output.flush()
            file.finishWrite(stream)
        } catch (error: IOException) {
            file.failWrite(stream)
            throw error
        }
    }

    private companion object {
        const val MaxBytes = 2 * 1024 * 1024
        val storageLock = Any()
    }
}

internal suspend fun EmbyClient.onlineSubtitleQuery(item: EmbyItem): OnlineSubtitleQuery? {
    val metadata = withTimeoutOrNull(1_500) {
        try { segmentItem(item.id, chapters = false) } catch (_: IOException) { null }
    }
    val imdb = metadata?.optJSONObject("ProviderIds")?.let { ids ->
        ids.keys().asSequence().firstOrNull { it.equals("Imdb", true) }
            ?.let { ids.optString(it).takeIf { value -> value.matches(ImdbId) } }
    }
    if (item.kind != EmbyKind.EPISODE) return OnlineSubtitleQuery(item.title, year = item.year, imdbId = imdb)
    val series = item.seriesTitle?.takeIf(String::isNotBlank)
        ?: metadata?.optString("SeriesName")?.takeIf(String::isNotBlank)
    val season = item.seasonNumber ?: metadata?.optInt("ParentIndexNumber", -1)?.takeIf { it >= 0 }
    val episode = item.episodeNumber ?: metadata?.optInt("IndexNumber", -1)?.takeIf { it >= 0 }
    if (series == null || season == null || episode == null) {
        if (metadata == null) throw IOException("无法读取当前剧集的字幕匹配信息")
        return null
    }
    if (season < 0 || episode < 1) return null
    return OnlineSubtitleQuery(series, season = season, episode = episode, imdbId = imdb)
}

private val ImdbId = Regex("tt[0-9]{7,}")
