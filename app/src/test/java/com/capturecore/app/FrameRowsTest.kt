package com.capturecore.app

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRowsTest {
    @Test fun paddingAndNonzeroStart() {
        val src = ByteBuffer.allocateDirect(13)
        src.put(byteArrayOf(99, 1, 2, 3, 4, 0, 0, 0, 0, 5, 6, 7, 8))
        src.position(1)
        repeat(2) {
            val dst = ByteBuffer.allocate(8)
            copyRows(src, dst, 4, 2, 8)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), dst.array())
            assertEquals(1, src.position())
            assertEquals(13, src.limit())
        }
    }

    @Test fun packedRowsIgnoreTrailingBytes() {
        val dst = ByteBuffer.allocate(8)
        copyRows(ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)), dst, 4, 2, 4)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), dst.array())
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedRowIsRejected() {
        copyRows(ByteBuffer.allocate(11), ByteBuffer.allocate(8), 4, 2, 8)
    }
}
