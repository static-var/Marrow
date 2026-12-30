package names

import kotlin.test.*

/** The binding object is `String`, one of its functions is `ByteArray(Int)` and a text parameter is `kotlin`. */
class NamesTest {
    @Test fun textTransformUsesTheKotlinTypes() {
        assertEquals("a\u00E9", String.copy("a\u00E9"))
        assertEquals(-3, String.ByteArray(3))
        val out = kotlin.ByteArray(2)
        assertEquals(2uL, String.copy(byteArrayOf(-1, 0), out))
        assertContentEquals(byteArrayOf(-1, 0), out)
    }

    @Test fun equalsWithTwoArgumentsCallsBlood() {
        String.equals("a", 0x61u)
        assertFailsWith<ArithmeticException> { String.equals("a", 0x62u) }
        assertFailsWith<ArithmeticException> { String.equals(byteArrayOf(-1), 0u) }
    }
}
