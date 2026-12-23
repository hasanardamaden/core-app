package com.capturecore.app

import java.nio.ByteBuffer

/** A display buffer can have padding between rows and no padding after the final row. */
internal fun copyRows(source: ByteBuffer, dst: ByteBuffer, rowBytes: Int, height: Int, stride: Int) {
    require(rowBytes > 0 && height > 0 && stride >= rowBytes)
    val src = source.duplicate()
    val start = src.position()
    require(src.remaining().toLong() >= (height - 1L) * stride + rowBytes)
    require(dst.remaining().toLong() >= height.toLong() * rowBytes)
    if (stride == rowBytes) {
        src.limit(start + height * rowBytes)
        dst.put(src)
        return
    }
    for (y in 0 until height) {
        val offset = start + y * stride
        src.limit(offset + rowBytes)
        src.position(offset)
        dst.put(src)
    }
}
