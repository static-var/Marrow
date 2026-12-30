package hidden_test

import hidden.echo
import hidden.expectLength
import hidden.ULong as Hidden
import kotlin.test.*

class HiddenTest {
    @Test fun scalarsKeepTheirKotlinTypes() {
        val largest: ULong = Hidden.largest()
        assertEquals(ULong.MAX_VALUE, largest)
        assertEquals(-1065.25, Hidden.sum(-1, -2, -3, -4, 5u, 10u, 20u, 1040u, 0.25f, 0.0, true))
        assertEquals(-0.25f, Hidden.halve(-0.5f))
    }

    @Test fun slicesKeepTheirArrayTypes() {
        val out = DoubleArray(5)
        Hidden.gather(byteArrayOf(0, -1), 1, shortArrayOf(-2), intArrayOf(-3), longArrayOf(-4), floatArrayOf(0.5f), out)
        assertContentEquals(doubleArrayOf(255.0, -2.0, -3.0, -4.0, 0.5), out)
        assertFailsWith<IllegalArgumentException> {
            Hidden.gather(ByteArray(1), 2, ShortArray(1), IntArray(1), LongArray(1), FloatArray(1), out)
        }
    }

    @Test fun textKeepsItsKotlinType() {
        assertEquals("a\u00E9", Hidden.echo("a\u00E9"))
        Hidden.expectLength("a\u00E9", 3u)
        assertFailsWith<ArithmeticException> { Hidden.expectLength("a", 3u) }
    }
}
