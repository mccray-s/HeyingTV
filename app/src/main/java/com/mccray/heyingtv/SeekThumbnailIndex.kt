package com.mccray.heyingtv

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val MaxSeekThumbnailArchiveBytes = 20L * 1_024 * 1_024
private const val BifHeaderSize = 64
private const val MaxBifFrames = 20_000
private const val MaxFrameBytes = 512 * 1_024
private const val EndOfIndex = 0xFFFF_FFFFL
private val BifMagic = byteArrayOf(0x89.toByte(), 0x42, 0x49, 0x46, 0x0D, 0x0A, 0x1A, 0x0A)

internal fun isBifHeader(header: ByteArray): Boolean =
    header.size >= BifMagic.size && BifMagic.indices.all { header[it] == BifMagic[it] }

/** Keeps only the time index in memory; image payloads stay in the temporary archive. */
internal class SeekThumbnailIndex private constructor(
    private val archive: File,
    private val timesMs: LongArray,
    private val offsets: IntArray,
) {
    fun frameAt(positionMs: Long): Int {
        val found = timesMs.binarySearch(positionMs)
        return if (found >= 0) found else (-found - 2).coerceAtLeast(0)
    }

    fun readFrame(index: Int): ByteArray? {
        val start = offsets[index]
        val length = offsets[index + 1] - start
        if (length !in 1..MaxFrameBytes) return null
        return RandomAccessFile(archive, "r").use {
            it.seek(start.toLong())
            ByteArray(length).also(it::readFully)
        }
    }

    companion object {
        fun read(archive: File): SeekThumbnailIndex? = RandomAccessFile(archive, "r").use { input ->
            val length = input.length()
            if (length !in BifHeaderSize.toLong()..MaxSeekThumbnailArchiveBytes) return null
            val header = ByteArray(BifHeaderSize).also(input::readFully)
            if (!isBifHeader(header)) return null
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.getInt(8) != 0) return null
            val count = buffer.getInt(12)
            if (count !in 1..MaxBifFrames) return null
            val multiplier = (buffer.getInt(16).toLong() and EndOfIndex).takeUnless { it == 0L } ?: 1_000L
            val indexSize = (count + 1) * 8
            val firstData = BifHeaderSize + indexSize
            if (firstData >= length) return null
            val index = ByteBuffer.wrap(ByteArray(indexSize).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val times = LongArray(count)
            val offsets = IntArray(count + 1)
            for (i in offsets.indices) {
                val timestamp = index.int.toLong() and EndOfIndex
                val offset = index.int.toLong() and EndOfIndex
                if (offset < firstData || offset > length || (i > 0 && offset <= offsets[i - 1])) return null
                offsets[i] = offset.toInt()
                if (i == count) {
                    if (timestamp != EndOfIndex) return null
                } else {
                    if (timestamp == EndOfIndex || timestamp > Long.MAX_VALUE / multiplier) return null
                    val time = timestamp * multiplier
                    if (i > 0 && time <= times[i - 1]) return null
                    times[i] = time
                }
            }
            SeekThumbnailIndex(archive, times, offsets)
        }
    }
}
