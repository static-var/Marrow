package critical

import kotlin.test.*

/** The JVM opens critical arrays for up to 64 bytes in `mix` and for every size in `fill`. */
class CriticalTest {
    @Test fun givesTheSameResultsOnBothSidesOfTheLimit() {
        for (length in listOf(0, 1, 7, 8, 9, 2000)) {
            val left = ShortArray(length) { (it * 7 - 20).toShort() }
            val right = ShortArray(length) { (it * -3).toShort() }
            val expected = IntArray(length) { (left[it] + right[it]) / 2 }
            val out = IntArray(length) { 99 }
            assertEquals(expected.sum().toLong(), Critical.mix(left, 0, right, 2, out))
            assertContentEquals(expected, out)
            assertContentEquals(ShortArray(length) { (it * 7 - 20).toShort() }, left)
        }
    }

    @Test fun readsFromTheOffsetAndSharesInputs() {
        val values = shortArrayOf(1, 20, 300)
        val out = IntArray(2)
        assertEquals(341, Critical.mix(values, 1, values, 1, out))
        assertContentEquals(intArrayOf(21, 320), out)
        assertEquals(0, Critical.mix(values, 3, values, 1, IntArray(0)))
    }

    @Test fun rejectsInvalidArguments() {
        val values = ShortArray(3)
        for (offset in listOf(-1, 4)) assertFailsWith<IllegalArgumentException> { Critical.mix(values, offset, values, 1, IntArray(1)) }
    }

    @Test fun trapsKeepEarlierWritesAndAllowTheNextCall() {
        for (length in listOf(4, 1000)) {
            val left = ShortArray(length) { 8 }
            val right = ShortArray(length - 1) { 2 }
            val out = IntArray(length)
            val trap = assertFailsWith<ArithmeticException> { Critical.mix(left, 0, right, 5, out) }
            assertEquals("Blood runtime trap: code 4 (bounds_check) in critical_mix", trap.message)
            assertContentEquals(IntArray(length) { if (it < length - 1) 2 else 0 }, out)
            assertFailsWith<ArithmeticException> { Critical.mix(left, 0, left, 0, out) }
            assertEquals(4L * length, Critical.mix(left, 0, left, 4, out))
        }
    }

    @Test fun fillsAnOutputWithoutInputs() {
        for (length in listOf(0, 5, 100_000)) {
            val out = ByteArray(length)
            Critical.fill(out, 200u)
            assertContentEquals(ByteArray(length) { -56 }, out)
        }
    }
}
