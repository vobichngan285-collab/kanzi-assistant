package com.vobich.bluestar.openocrlab

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PhoneYuv420ConverterTest {
    @Test fun packsTwoByTwoYuv420IntoYuy2() {
        val output = ByteArray(8)
        PhoneYuv420Converter.toYuy2(
            2, 2,
            ByteBuffer.wrap(byteArrayOf(10, 20, 30, 40)), 2, 1,
            ByteBuffer.wrap(byteArrayOf(50)), 1, 1,
            ByteBuffer.wrap(byteArrayOf(60)), 1, 1,
            output
        )
        assertArrayEquals(byteArrayOf(10, 50, 20, 60, 30, 50, 40, 60), output)
    }

    @Test fun respectsRowAndPixelStrides() {
        val output = ByteArray(16)
        PhoneYuv420Converter.toYuy2(
            4, 2,
            ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 99, 99, 5, 6, 7, 8)), 6, 1,
            ByteBuffer.wrap(byteArrayOf(10, 99, 11, 99)), 4, 2,
            ByteBuffer.wrap(byteArrayOf(20, 99, 21, 99)), 4, 2,
            output
        )
        assertArrayEquals(
            byteArrayOf(1, 10, 2, 20, 3, 11, 4, 21, 5, 10, 6, 20, 7, 11, 8, 21),
            output
        )
    }
}
