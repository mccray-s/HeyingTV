package com.mccray.heyingtv

import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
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
)

/** Only the last downloaded choice for this server, account, item, and media version. */
internal class OnlineSubtitleCache(directory: File, namespace: String, stream: EmbyStream) {
    private val file = AtomicFile(File(File(directory, "online-subtitles"), danmakuBindingKey(
        namespace, stream.item.id, stream.sourceId, stream.sourceDurationMs.toString(),
    )))

    suspend fun read(): CachedOnlineSubtitle? = withContext(Dispatchers.IO) {
        try {
            DataInputStream(file.openRead().buffered()).use { input ->
                val label = input.readUTF()
                val language = input.readUTF().ifEmpty { null }
                val extension = input.readUTF()
                val size = input.readInt()
                if (size !in 1..MaxBytes || subtitleMime(extension) == null) return@withContext null
                CachedOnlineSubtitle(label, language, extension, ByteArray(size).also(input::readFully))
            }
        } catch (_: FileNotFoundException) {
            null
        }
    }

    suspend fun save(subtitle: CachedOnlineSubtitle) = withContext(Dispatchers.IO) {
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
            output.flush()
            file.finishWrite(stream)
        } catch (error: IOException) {
            file.failWrite(stream)
            throw error
        }
    }

    private companion object { const val MaxBytes = 2 * 1024 * 1024 }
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
        ?: metadata?.optString("SeriesName")?.takeIf(String::isNotBlank) ?: return null
    val season = item.seasonNumber ?: metadata?.optInt("ParentIndexNumber", -1)?.takeIf { it >= 0 }
    val episode = item.episodeNumber ?: metadata?.optInt("IndexNumber", -1)?.takeIf { it >= 0 }
    if (season == null || episode == null) return null
    return OnlineSubtitleQuery(series, season = season, episode = episode, imdbId = imdb)
}

private val ImdbId = Regex("tt[0-9]{7,}")
