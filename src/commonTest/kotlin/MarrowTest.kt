package dev.staticvar.marrow

import kotlin.random.Random
import kotlin.test.*

class MarrowTest {
    @Test fun trapDoesNotPoisonNextCall() {
        assertEquals(-3, Marrow.divide(-9, 3))
        assertFailsWith<ArithmeticException> { Marrow.divide(1, 0) }
        assertEquals(0, Marrow.divide(1, 3))
        assertEquals(7, Marrow.divide(21, 3))
    }

    @Test fun primaryColors() {
        val output = ByteArray(5)
        Marrow.grayscale(byteArrayOf(0,0,0, -1,-1,-1, -1,0,0, 0,-1,0, 0,0,-1), output)
        assertContentEquals(byteArrayOf(0, -1, 77, -107, 29), output)
    }

    @Test fun compareRandomPixels() {
        val random = Random(731)
        for (n in (0..33) + listOf(4096, 349525)) {
            val input = random.nextBytes(3 * n + 2)
            val original = input.copyOf()
            fun channel(i: Int) = input[i].toInt() and 255
            for (offset in 0..2) {
                val output = ByteArray(n)
                Marrow.grayscale(input, output, offset)
                assertContentEquals(original, input)
                val expected = ByteArray(n) {
                    val i = offset + 3 * it
                    ((77 * channel(i) + 150 * channel(i + 1) + 29 * channel(i + 2) + 128) shr 8).toByte()
                }
                assertContentEquals(expected, output)
            }
        }
    }

    @Test fun rejectsInvalidBuffers() {
        val bytes = ByteArray(3)
        assertFailsWith<IllegalArgumentException> { Marrow.grayscale(bytes, bytes) }
        assertFailsWith<IllegalArgumentException> { Marrow.grayscale(bytes, ByteArray(1), 1) }
        assertFailsWith<IllegalArgumentException> { Marrow.grayscale(bytes, ByteArray(0), -1) }
        assertFailsWith<IllegalArgumentException> { Marrow.grayscale(bytes, ByteArray(0), Int.MAX_VALUE) }
    }
}
