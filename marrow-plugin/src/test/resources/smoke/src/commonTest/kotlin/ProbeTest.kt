package probe

import kotlin.test.*

class ProbeTest {
    @Test fun keepsAllUnsignedBits() {
        assertEquals(ULong.MAX_VALUE, Probe.largest())
        assertEquals(ULong.MAX_VALUE - 1uL, Probe.names(ULong.MAX_VALUE - 1uL, 1, 2, 3))
    }

    @Test fun parametersMayHaveTheNamesOfCFunctions() {
        assertEquals(3, Probe.shadow(6, 2))
        assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
    }

    @Test fun writesTwoOutputs() {
        val first = ByteArray(1)
        val second = ByteArray(2)
        Probe.split(byteArrayOf(1, 2, 3), first, second)
        assertContentEquals(byteArrayOf(1), first)
        assertContentEquals(byteArrayOf(2, 3), second)
        assertFailsWith<IllegalArgumentException> { Probe.split(ByteArray(3), first, first) }
    }

    @Test fun mixesScalarsWithSlices() {
        val base = ULong.MAX_VALUE - 100uL
        val bytes = byteArrayOf(50, 1, 2, 3)
        val out = ByteArray(2)
        assertEquals(base + 11uL, Probe.mixed(base, bytes, 1, 2, out, bytes, 2, 8))
        assertContentEquals(byteArrayOf(4, 4), out)
        assertEquals(base + 3uL, Probe.mixed(base, bytes, 4, 0, ByteArray(0), bytes, 3, 8))
        assertEquals(base, Probe.mixed(base, ByteArray(0), 0, 2, out, bytes, 4, 6))
        assertContentEquals(byteArrayOf(3, 3), out)
        assertFailsWith<ArithmeticException> { Probe.mixed(base, bytes, 1, 0, out, bytes, 2, 8) }
        assertFailsWith<IllegalArgumentException> { Probe.mixed(base, bytes, 5, 2, out, bytes, 0, 8) }
        assertFailsWith<IllegalArgumentException> { Probe.mixed(base, bytes, 0, 2, bytes, out, 0, 8) }
    }
}
