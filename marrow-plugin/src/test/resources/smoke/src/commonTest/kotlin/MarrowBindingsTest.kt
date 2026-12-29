package dev.staticvar.marrow

import kotlin.test.*

class MarrowBindingsTest {
    @Test fun trapThrowsAndDoesNotAffectTheNextCall() {
        assertEquals(-3, Bindings.divide(-9, 3))
        assertFailsWith<ArithmeticException> { Bindings.divide(1, 0) }
        assertEquals(0, Bindings.divide(1, 3))
    }

    @Test fun readsFromTheOffset() {
        val rgb = byteArrayOf(9, -1, 0, 0, 0, -1, 0)
        val gray = ByteArray(2)
        Bindings.grayscale(rgb, 1, gray)
        assertContentEquals(byteArrayOf(77, -107), gray)
        assertContentEquals(byteArrayOf(9, -1, 0, 0, 0, -1, 0), rgb)
    }

    @Test fun acceptsEmptyRanges() {
        Bindings.grayscale(ByteArray(0), 0, ByteArray(0))
        Bindings.grayscale(ByteArray(3), 3, ByteArray(0))
    }

    @Test fun tooLittleInputTraps() {
        assertFailsWith<ArithmeticException> { Bindings.grayscale(ByteArray(3), 1, ByteArray(1)) }
        assertFailsWith<ArithmeticException> { Bindings.grayscale(ByteArray(3), 3, ByteArray(1)) }
    }

    @Test fun rejectsInvalidArguments() {
        val rgb = ByteArray(3)
        for (offset in listOf(-1, 4, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { Bindings.grayscale(rgb, offset, ByteArray(0)) }
        }
        assertFailsWith<IllegalArgumentException> { Bindings.grayscale(rgb, 0, rgb) }
    }
}
