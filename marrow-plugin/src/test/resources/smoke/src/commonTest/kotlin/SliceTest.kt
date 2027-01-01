package probe

import kotlin.test.*

@OptIn(ExperimentalUnsignedTypes::class)
class SliceTest {
    @Test fun signedElements() {
        halves(byteArrayOf(9, -128, -3, 127), byteArrayOf(-64, -1, 63), ::ByteArray, { a, b -> assertContentEquals(a, b) }, Probe::halveByte)
        halves(
            shortArrayOf(9, Short.MIN_VALUE, -3, Short.MAX_VALUE), shortArrayOf(-16384, -1, 16383),
            ::ShortArray, { a, b -> assertContentEquals(a, b) }, Probe::halveShort,
        )
        halves(
            intArrayOf(9, Int.MIN_VALUE, -3, Int.MAX_VALUE), intArrayOf(-1073741824, -1, 1073741823),
            ::IntArray, { a, b -> assertContentEquals(a, b) }, Probe::halveInt,
        )
        halves(
            longArrayOf(9, Long.MIN_VALUE, -3, Long.MAX_VALUE), longArrayOf(-4611686018427387904, -1, 4611686018427387903),
            ::LongArray, { a, b -> assertContentEquals(a, b) }, Probe::halveLong,
        )
    }

    /** The same operation on the same bits gives other results than for signed elements. */
    @Test fun unsignedElementsUseTheRawBits() {
        halves(
            ubyteArrayOf(9u, 128u, 253u, 255u).asByteArray(), byteArrayOf(64, 126, 127),
            ::ByteArray, { a, b -> assertContentEquals(a, b) }, Probe::halveUByte,
        )
        halves(
            ushortArrayOf(9u, 32768u, 65533u, 65535u).asShortArray(), shortArrayOf(16384, 32766, 32767),
            ::ShortArray, { a, b -> assertContentEquals(a, b) }, Probe::halveUShort,
        )
        halves(
            uintArrayOf(9u, 1u shl 31, UInt.MAX_VALUE - 2u, UInt.MAX_VALUE).asIntArray(),
            intArrayOf(1 shl 30, Int.MAX_VALUE - 1, Int.MAX_VALUE),
            ::IntArray, { a, b -> assertContentEquals(a, b) }, Probe::halveUInt,
        )
        halves(
            ulongArrayOf(9u, 1uL shl 63, ULong.MAX_VALUE - 2u, ULong.MAX_VALUE).asLongArray(),
            longArrayOf(1L shl 62, Long.MAX_VALUE - 1, Long.MAX_VALUE),
            ::LongArray, { a, b -> assertContentEquals(a, b) }, Probe::halveULong,
        )
    }

    /** The assertions tell the zeros apart. */
    @Test fun floatingPointElements() {
        halves(
            floatArrayOf(9f, -0f, Float.NEGATIVE_INFINITY, 0.2f), floatArrayOf(-0f, Float.NEGATIVE_INFINITY, 0.1f),
            ::FloatArray, { a, b -> assertContentEquals(a, b) }, Probe::halveFloat,
        )
        halves(
            doubleArrayOf(9.0, -0.0, Double.NaN, 0.2), doubleArrayOf(-0.0, Double.NaN, 0.1),
            ::DoubleArray, { a, b -> assertContentEquals(a, b) }, Probe::halveDouble,
        )
    }

    /** [values] has one element to skip and then one for each in [expected]. */
    private fun <A> halves(values: A, expected: A, array: (Int) -> A, equal: (A, A) -> Unit, halve: (A, Int, A) -> Unit) {
        val out = array(3)
        halve(values, 1, out)
        equal(expected, out)

        halve(values, 4, array(0))
        halve(array(0), 0, array(0))
        assertFailsWith<ArithmeticException> { halve(values, 2, array(3)) }
        assertFailsWith<ArithmeticException> { halve(values, 4, array(1)) }
        assertFailsWith<ArithmeticException> { halve(array(0), 0, array(1)) }
        for (offset in listOf(-1, 5, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { halve(values, offset, array(0)) }
        }
        assertFailsWith<IllegalArgumentException> { halve(values, 0, values) }

        val again = array(3)
        halve(values, 1, again)
        equal(expected, again)
    }

    /** The JNI adapter copies up to 1024 bytes of input to the stack. */
    @Test fun shortAndLongInputs() {
        for (length in listOf(127, 128, 129, 1023, 1024, 1025)) {
            for (offset in listOf(0, 2001)) {
                val bytes = ByteArray(offset + length) { (it * 31).toByte() }
                val halfBytes = ByteArray(length)
                Probe.halveByte(bytes, offset, halfBytes)
                assertContentEquals(ByteArray(length) { ((it + offset) * 31).toByte().div(2).toByte() }, halfBytes)

                val longs = LongArray(offset + length) { it * -3_000_000_000 }
                val halfLongs = LongArray(length)
                Probe.halveLong(longs, offset, halfLongs)
                assertContentEquals(LongArray(length) { (it + offset) * -1_500_000_000L }, halfLongs)
            }
        }
    }

    @Test fun bytesKeepTheirPlaceInLongSlices() {
        for (length in listOf(1024, 1100)) {
            val bytes = ByteArray(length) { (it * 31).toByte() }
            val out = ByteArray(length)
            Probe.fromHex(bytes.toHexString(HexFormat.UpperCase).encodeToByteArray(), out)
            assertContentEquals(bytes, out)
            Probe.claim(ByteArray(0), out)
            assertContentEquals(bytes, out)
        }
    }

    @Test fun mixesElementTypesAndKeepsWhatTheOutputHeld() {
        val samples = shortArrayOf(99, 6, -8)
        val totals = longArrayOf(1L shl 40, -1, 5)
        val levels = FloatArray(2)
        assertEquals(2uL, Probe.accumulate(samples, 1, doubleArrayOf(0.5, 0.25), 2f, totals, levels))
        assertContentEquals(longArrayOf((1L shl 40) + 6, -9, 5), totals)
        assertContentEquals(floatArrayOf(6f, -4f), levels)
        assertFailsWith<ArithmeticException> { Probe.accumulate(samples, 1, doubleArrayOf(0.5), 2f, totals, levels) }
        assertEquals(0uL, Probe.accumulate(samples, 3, DoubleArray(0), 2f, LongArray(0), FloatArray(0)))
    }

    @Test fun signedAndUnsignedSlicesShareAnArrayOnlyForReading() {
        val values = intArrayOf(8, -8)
        val out = IntArray(2)
        Probe.select(values, values, out)
        assertContentEquals(intArrayOf(4, -8), out)
        assertFailsWith<IllegalArgumentException> { Probe.select(values, IntArray(2), values) }
        assertFailsWith<IllegalArgumentException> { Probe.select(IntArray(2), values, values) }
        assertContentEquals(intArrayOf(8, -8), values)
    }
}
