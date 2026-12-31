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

    @Test fun functionsMayHaveTheNamesOfCFunctions() {
        assertEquals(42, Probe.shadow(84, 2))
        assertEquals(1337uL, Probe.probe_bridge__packed_shadow(84, 2))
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

    @Test fun signedIntegersKeepTheirSignAndTrapOnOverflow() {
        for (value in Byte.MIN_VALUE..Byte.MAX_VALUE) assertEquals(value.toByte(), Probe.divideByte(value.toByte(), 1))
        assertEquals(-42, Probe.divideByte(-127, 3))
        assertFailsWith<ArithmeticException> { Probe.divideByte(Byte.MIN_VALUE, -1) }

        for (value in listOf(Short.MIN_VALUE, -1, 0, 128, Short.MAX_VALUE)) assertEquals(value, Probe.divideShort(value, 1))
        assertEquals(-4681, Probe.divideShort(Short.MIN_VALUE, 7))
        assertFailsWith<ArithmeticException> { Probe.divideShort(Short.MIN_VALUE, -1) }

        for (value in listOf(Long.MIN_VALUE, -1, 0, 1L shl 32, Long.MAX_VALUE)) assertEquals(value, Probe.divideLong(value, 1))
        assertEquals(-1317624576693539401, Probe.divideLong(Long.MIN_VALUE, 7))
        assertFailsWith<ArithmeticException> { Probe.divideLong(Long.MIN_VALUE, -1) }
    }

    @Test fun unsignedIntegersKeepTheirHighBits() {
        for (value in UByte.MIN_VALUE..UByte.MAX_VALUE) assertEquals(value.toUByte(), Probe.divideUByte(value.toUByte(), 1u))
        assertEquals(36u, Probe.divideUByte(255u, 7u))
        assertEquals(1u, Probe.divideUByte(255u, 254u))
        assertFailsWith<ArithmeticException> { Probe.divideUByte(255u, 0u) }

        for (value in listOf<UShort>(0u, 32768u, 65535u)) assertEquals(value, Probe.divideUShort(value, 1u))
        assertEquals(1u, Probe.divideUShort(65535u, 65534u))
        assertFailsWith<ArithmeticException> { Probe.divideUShort(65535u, 0u) }

        for (value in listOf(0u, 1u shl 31, UInt.MAX_VALUE)) assertEquals(value, Probe.divideUInt(value, 1u))
        assertEquals(1u, Probe.divideUInt(UInt.MAX_VALUE, UInt.MAX_VALUE - 1u))
        assertFailsWith<ArithmeticException> { Probe.divideUInt(UInt.MAX_VALUE, 0u) }
    }

    /** `toBits` tells the zeros apart and gives every NaN the same value. It also rounds `1f / 3f`, which Kotlin/JS does not. */
    @Test fun floatingPointKeepsItsValue() {
        val floats = listOf(0f, -0f, Float.MIN_VALUE, -Float.MAX_VALUE, 0.1f, Float.NEGATIVE_INFINITY, Float.NaN)
        for (value in floats) assertEquals(value.toBits(), Probe.divideFloat(value, 1f).toBits())
        assertEquals((1f / 3f).toBits(), Probe.divideFloat(1f, 3f).toBits())
        assertEquals(Float.NEGATIVE_INFINITY, Probe.divideFloat(1f, -0f))
        assertTrue(Probe.divideFloat(Float.fromBits(0xFFC12345.toInt()), 1f).isNaN())

        val doubles = listOf(0.0, -0.0, Double.MIN_VALUE, -Double.MAX_VALUE, 0.1, Double.NEGATIVE_INFINITY, Double.NaN)
        for (value in doubles) assertEquals(value.toBits(), Probe.divideDouble(value, 1.0).toBits())
        assertEquals(1.0 / 3.0, Probe.divideDouble(1.0, 3.0))
        assertEquals(Double.NEGATIVE_INFINITY, Probe.divideDouble(1.0, -0.0))
    }

    /** The functions return an Int, a Long and nothing. */
    @Test fun trapsNameTheExportTheCodeAndTheReason() {
        fun trap(call: () -> Unit) = assertFailsWith<ArithmeticException> { call() }.message
        val values = byteArrayOf(8)
        val out = ByteArray(1)
        repeat(2) {
            assertEquals("Blood runtime trap: code 2 (division_by_zero) in probe_shadow", trap { Probe.shadow(6, 0) })
            assertEquals(3, Probe.shadow(6, 2))
            assertEquals("Blood runtime trap: code 2 (division_by_zero) in probe_divide_i64", trap { Probe.divideLong(1, 0) })
            assertEquals("Blood runtime trap: code 1 (integer_overflow) in probe_divide_i64", trap { Probe.divideLong(Long.MIN_VALUE, -1) })
            assertEquals(3, Probe.divideLong(6, 2))
            assertEquals("Blood runtime trap: code 4 (bounds_check) in probe_halve_i8", trap { Probe.halveByte(values, 1, out) })
            assertEquals("Blood runtime trap: code 9 (assertion_failed) in probe_expect_byte", trap { Probe.expectByte(0u, values, 9u) })
            Probe.halveByte(values, 0, out)
            assertContentEquals(byteArrayOf(4), out)
        }
    }

    @Test fun returnsAShortNextToSlices() {
        val values = shortArrayOf(7, 300, -32768)
        val out = ShortArray(1)
        assertEquals(Short.MIN_VALUE, Probe.last(values, 1, out))
        assertContentEquals(shortArrayOf(300), out)
        assertFailsWith<ArithmeticException> { Probe.last(values, 3, ShortArray(0)) }
        assertFailsWith<ArithmeticException> { Probe.last(values, 2, ShortArray(2)) }
        assertFailsWith<IllegalArgumentException> { Probe.last(values, 4, out) }
        assertFailsWith<IllegalArgumentException> { Probe.last(values, 0, values) }
        assertEquals(Short.MIN_VALUE, Probe.last(values, 2, ShortArray(0)))
    }

    /** In Kotlin/JS, `assertTrue` and `assertFalse` also accept numbers. */
    @Test fun booleansKeepTheirValueAndOrder() {
        assertEquals(true, Probe.andNot(true, false))
        assertEquals(false, Probe.andNot(false, true))
        assertEquals(false, Probe.andNot(true, true))
        assertEquals(false, Probe.andNot(false, false))
    }

    @Test fun passesEveryScalarBetweenSlices() {
        val text = byteArrayOf(-1, 2, 3)
        fun call(negate: Boolean, half: Boolean, out: ByteArray) = Probe.everyScalar(
            negate, -5_000_000_000_000, text, 4_000_000_000u, out, -100, 200u, 0.25f, -30_000, 60_000u, 0.125, half,
            -2_000_000_000, 1uL shl 40,
        )
        val out = ByteArray(2)
        assertEquals(-3_898_488_342_123.625, call(negate = false, half = false, out))
        assertContentEquals(byteArrayOf(-1, 2), out)
        assertEquals(3_898_488_342_123.625, call(negate = true, half = false, out))
        assertEquals(-3_898_488_342_123.125, call(negate = false, half = true, out))
        assertFailsWith<ArithmeticException> { call(negate = false, half = false, ByteArray(4)) }
        assertFailsWith<IllegalArgumentException> { call(negate = false, half = false, text) }
    }
}
