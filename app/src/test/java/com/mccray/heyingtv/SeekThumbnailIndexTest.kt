package com.mccray.heyingtv

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SeekThumbnailIndexTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun findsTheFrameAtOrBeforeTheTargetWithoutCopyingOtherFrames() {
        val archive = folder.newFile().apply { writeBytes(testSeekBif()) }
        val index = checkNotNull(SeekThumbnailIndex.read(archive))
        assertEquals(0, index.frameAt(0))
        assertEquals(0, index.frameAt(9_999))
        assertEquals(1, index.frameAt(10_000))
        assertEquals(2, index.frameAt(47_000))
        assertArrayEquals(byteArrayOf(2, 2), index.readFrame(index.frameAt(17_000)))
    }

    @Test fun zeroMultiplierIsOneSecondPerTimestampUnit() {
        val archive = folder.newFile().apply { writeBytes(testSeekBif(multiplier = 0)) }
        val index = checkNotNull(SeekThumbnailIndex.read(archive))
        assertEquals(1, index.frameAt(15_000))
    }

    @Test fun rejectsTruncatedFramesAndInvalidIndexOffsets() {
        val archive = folder.newFile()
        assertNull(parse(archive, testSeekBif().copyOf(92)))
        val pointsIntoHeader = testSeekBif().apply { this[68] = 32 }
        assertNull(parse(archive, pointsIntoHeader))
        val missingEndMarker = testSeekBif().apply { this[88] = 0 }
        assertNull(parse(archive, missingEndMarker))
        val unorderedTime = testSeekBif().apply { this[80] = 9 }
        assertNull(parse(archive, unorderedTime))
    }

    private fun parse(file: File, bytes: ByteArray) = SeekThumbnailIndex.read(file.apply { writeBytes(bytes) })
}

internal fun testSeekBif(multiplier: Int = 1_000): ByteArray = ByteBuffer.allocate(102)
    .order(ByteOrder.LITTLE_ENDIAN).apply {
        put(byteArrayOf(0x89.toByte(), 0x42, 0x49, 0x46, 0x0D, 0x0A, 0x1A, 0x0A))
        putInt(0).putInt(3).putInt(multiplier)
        position(64)
        putInt(0).putInt(96).putInt(10).putInt(98).putInt(24).putInt(100).putInt(-1).putInt(102)
        put(byteArrayOf(1, 1, 2, 2, 3, 3))
    }.array()
