package com.vobich.bluestar.openocrlab

import java.nio.ByteBuffer

/** Converts CameraX YUV_420_888 planes to packed YUY2 (Y0 U Y1 V) without assuming contiguous planes. */
object PhoneYuv420Converter {
    fun toYuy2(
        width: Int,
        height: Int,
        y: ByteBuffer, yRowStride: Int, yPixelStride: Int,
        u: ByteBuffer, uRowStride: Int, uPixelStride: Int,
        v: ByteBuffer, vRowStride: Int, vPixelStride: Int,
        output: ByteArray
    ) {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0)
        require(output.size >= width * height * 2)
        val yBase = y.position()
        val uBase = u.position()
        val vBase = v.position()
        var out = 0
        for (row in 0 until height) {
            val yRow = yBase + row * yRowStride
            val chromaRowU = uBase + (row / 2) * uRowStride
            val chromaRowV = vBase + (row / 2) * vRowStride
            for (col in 0 until width step 2) {
                val y0 = y.get(yRow + col * yPixelStride)
                val y1 = y.get(yRow + (col + 1) * yPixelStride)
                val chromaCol = col / 2
                val uu = u.get(chromaRowU + chromaCol * uPixelStride)
                val vv = v.get(chromaRowV + chromaCol * vPixelStride)
                output[out++] = y0
                output[out++] = uu
                output[out++] = y1
                output[out++] = vv
            }
        }
    }
}
