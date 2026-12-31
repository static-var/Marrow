package com.example.workflows

import kotlin.math.roundToInt
import kotlin.test.*

class ImageTest {
    @Test fun addsOpaqueAlpha() {
        val rgba = ByteArray(8)
        rgbToRgba(bytes(1, 2, 3, 253, 254, 255), rgba)
        assertContentEquals(bytes(1, 2, 3, 255, 253, 254, 255, 255), rgba)
    }

    @Test fun convertsEveryPixelOfAnImage() {
        val rgb = ByteArray(641 * 3) { (it * 7).toByte() }
        val rgba = ByteArray(641 * 4)
        rgbToRgba(rgb, rgba)
        for (i in rgba.indices) assertEquals(if (i % 4 == 3) -1 else rgb[i / 4 * 3 + i % 4], rgba[i], "Byte $i")
    }

    @Test fun premultipliesEveryColorAndAlpha() {
        val rgba = ByteArray(256 * 256 * 4)
        for (alpha in 0..255) for (color in 0..255) {
            bytes(color, 255 - color, color / 2, alpha).copyInto(rgba, (alpha * 256 + color) * 4)
        }
        val actual = ByteArray(rgba.size)
        premultiplyAlpha(rgba, actual)
        for (alpha in 0..255) for (color in 0..255) {
            val expected = listOf(color, 255 - color, color / 2).map { (it * alpha / 255.0).roundToInt() } + alpha
            val at = (alpha * 256 + color) * 4
            assertEquals(expected, List(4) { actual[at + it].toUByte().toInt() }, "Color $color, alpha $alpha")
        }
    }

    @Test fun acceptsEmptyImages() {
        rgbToRgba(ByteArray(0), ByteArray(0))
        premultiplyAlpha(ByteArray(0), ByteArray(0))
    }

    @Test fun rejectsWrongSizes() {
        assertFailsWith<IllegalArgumentException> { rgbToRgba(ByteArray(4), ByteArray(4)) }
        assertFailsWith<IllegalArgumentException> { rgbToRgba(ByteArray(3), ByteArray(8)) }
        assertFailsWith<IllegalArgumentException> { premultiplyAlpha(ByteArray(6), ByteArray(6)) }
        assertFailsWith<IllegalArgumentException> { premultiplyAlpha(ByteArray(4), ByteArray(8)) }
        val shared = ByteArray(4)
        assertFailsWith<IllegalArgumentException> { premultiplyAlpha(shared, shared) }
    }
}
