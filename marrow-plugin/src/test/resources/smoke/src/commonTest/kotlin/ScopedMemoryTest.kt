package probe

import kotlin.random.Random
import kotlin.test.*

internal const val MEMORY_LIMIT = 96 shl 20
internal const val BUFFER_COST = 64

class ScopedMemoryTest {
    @Test fun passesABufferFromOneCallToTheNext() {
        val halves = ByteArray(2)
        val first = Probe.withMemory {
            val input = bytes(4)
            val middle = bytes(3)
            val out = bytes(2)
            input.copyFrom(byteArrayOf(9, -2, -128, 127))
            halveByte(input, 1, middle)
            middle[2] = -2
            halveUByte(middle, 1, out)
            out.copyInto(halves)
            middle[0]
        }
        assertEquals(-1, first)
        assertContentEquals(byteArrayOf(96, 127), halves)
    }

    @Test fun returnsNullFromTheBlock() {
        assertNull(Probe.withMemory<Byte?> { null })
    }

    @Test fun startsWithZerosAndKeepsEveryByteInItsPlace() {
        val sizeThatWasmCopiesInBlocks = 1100
        val formerData = ByteArray(sizeThatWasmCopiesInBlocks) { (it % 251 + 1).toByte() }
        val copy = formerData.copyOf()
        Probe.halveByte(formerData, 0, ByteArray(formerData.size))
        repeat(2) {
            Probe.withMemory {
                val buffer = bytes(formerData.size)
                buffer.copyInto(copy)
                assertContentEquals(ByteArray(formerData.size), copy)
                buffer.copyFrom(formerData)
                assertContentEquals(formerData, ByteArray(formerData.size) { buffer[it] })
                buffer.copyInto(copy)
                assertContentEquals(formerData, copy)
            }
        }
    }

    @Test fun acceptsEmptyRanges() {
        Probe.withMemory {
            val input = bytes(3)
            val empty = bytes(0)
            val out = bytes(0)
            input.copyFrom(byteArrayOf(1, 2, 3))
            empty.copyFrom(ByteArray(0))
            assertEquals(7uL, mixed(7uL, input, 3, 1, out, empty, 0, 0))
            assertEquals(7uL, mixed(7uL, ByteArray(3), 3, 1, out, ByteArray(0), 0, 0))
            assertEquals(7uL, mixed(7uL, input, 3, 1, ByteArray(0), empty, 0, 0))
            out.copyInto(ByteArray(0))
        }
    }

    @Test fun invalidArgumentsLeaveTheScopeOpenAndInputsMayShareABuffer() {
        Probe.withMemory {
            val input = bytes(4)
            val out = bytes(2)
            input.copyFrom(byteArrayOf(50, 1, 2, 3))
            for (offset in listOf(-1, 5, Int.MIN_VALUE, Int.MAX_VALUE)) {
                assertFailsWith<IllegalArgumentException> { halveByte(input, offset, out) }
            }
            assertFailsWith<IllegalArgumentException> { halveByte(input, 0, input) }
            assertFailsWith<IllegalArgumentException> { split(input, out, out) }
            assertFailsWith<IllegalArgumentException> { bytes(-1) }
            for (index in listOf(-1, 4)) {
                assertFailsWith<IndexOutOfBoundsException> { input[index] }
                assertFailsWith<IndexOutOfBoundsException> { input[index] = 9 }
            }
            assertFailsWith<IndexOutOfBoundsException> { input.copyFrom(ByteArray(5)) }
            assertFailsWith<IndexOutOfBoundsException> { input.copyInto(ByteArray(3)) }
            assertFailsWith<IllegalArgumentException> { Probe.halveByte(ByteArray(1), -1, ByteArray(1)) }
            assertEquals(11uL, mixed(0uL, input, 1, 2, out, input, 2, 8))
            assertEquals(4, out[1])
        }
    }

    @Test fun innerScopeEndsAlone() {
        Probe.withMemory {
            val outer = bytes(1)
            val out = bytes(1)
            outer[0] = -8
            val inner = Probe.withMemory { bytes(1) }
            assertFailsWith<IllegalStateException> { inner[0] }
            assertFailsWith<IllegalArgumentException> { Probe.withMemory { halveByte(bytes(1), 2, bytes(1)) } }
            assertEquals(3, Probe.shadow(6, 2))
            halveByte(outer, 0, out)
            assertEquals(-4, out[0])
        }
    }

    @Test fun trapClosesThePackageUntilTheOutermostScopeEnds() {
        val traps = listOf<() -> Unit>(
            { Probe.shadow(6, 0) },
            { Probe.withMemory { halveByte(bytes(2), 1, bytes(2)) } },
            { Probe.withMemory { halveByte(ByteArray(2), 1, bytes(2)) } },
            { Probe.withMemory { halveByte(bytes(2), 1, ByteArray(2)) } },
        )
        for (trap in traps) {
            Probe.withMemory {
                val input = bytes(1)
                val out = bytes(1)
                fun assertClosed() {
                    assertFailsWith<IllegalStateException> { input[0] }
                    assertFailsWith<IllegalStateException> { bytes(0) }
                    assertFailsWith<IllegalStateException> { halveByte(input, 0, out) }
                    assertFailsWith<IllegalStateException> { halveByte(input, 0, ByteArray(1)) }
                    assertFailsWith<IllegalStateException> { halveByte(ByteArray(1), -1, out) }
                    assertFailsWith<IllegalStateException> { Probe.shadow(6, 2) }
                    assertFailsWith<IllegalStateException> { Probe.halveByte(ByteArray(1), 0, ByteArray(1)) }
                    assertFailsWith<IllegalStateException> { Probe.halveByte(ByteArray(1), -1, ByteArray(1)) }
                    assertFailsWith<IllegalStateException> { ByteArray(1).let { Probe.halveByte(it, 0, it) } }
                    assertFailsWith<IllegalStateException> { Probe.withMemory { fail("The block ran") } }
                }
                Probe.withMemory {
                    val inner = bytes(1)
                    assertFailsWith<ArithmeticException> { trap() }
                    assertFailsWith<IllegalStateException> { inner[0] }
                    assertClosed()
                }
                assertClosed()
            }
            assertEquals(3, Probe.shadow(6, 2))
            Probe.withMemory { halveByte(bytes(1), 0, bytes(1)) }
        }
    }

    @Test fun savedBuffersAndClosuresExpire() {
        var (buffer, empty, allocate) = Probe.withMemory { Triple(bytes(2), bytes(0), { bytes(0) }) }
        fun leave(exit: () -> Unit) = Probe.withMemory {
            buffer = bytes(2)
            empty = bytes(0)
            allocate = { bytes(0) }
            exit()
        }
        fun assertExpired() {
            assertFailsWith<IllegalStateException> { buffer[0] }
            Probe.withMemory {
                val fresh = bytes(2)
                assertFailsWith<IllegalStateException> { buffer[0] }
                assertFailsWith<IllegalStateException> { buffer[0] = 1 }
                assertFailsWith<IllegalStateException> { empty.copyFrom(ByteArray(0)) }
                assertFailsWith<IllegalStateException> { empty.copyInto(ByteArray(0)) }
                assertFailsWith<IllegalStateException> { allocate() }
                assertFailsWith<IllegalStateException> { halveByte(buffer, 0, fresh) }
                assertFailsWith<IllegalStateException> { halveByte(fresh, 0, buffer) }
                assertFailsWith<IllegalStateException> { halveByte(buffer, 0, ByteArray(2)) }
                assertFailsWith<IllegalStateException> { halveByte(ByteArray(2), 0, buffer) }
                assertFailsWith<IllegalStateException> { halveByte(empty, 0, ByteArray(0)) }
                assertFailsWith<IllegalStateException> { halveByte(ByteArray(0), 0, empty) }
            }
            assertEquals(2, buffer.size)
        }

        assertExpired()
        assertFailsWith<NoSuchElementException> { leave { throw NoSuchElementException() } }
        assertExpired()
        assertFailsWith<ArithmeticException> { leave { Probe.shadow(6, 0) } }
        assertExpired()
    }

    @Test fun anEndedScopeCannotUseOpenBuffers() {
        val ended = Probe.withMemory { this }
        Probe.withMemory {
            val input = bytes(1)
            val out = bytes(1)
            assertFailsWith<IllegalStateException> { ended.halveByte(input, 0, out) }
            assertFailsWith<IllegalStateException> { ended.halveByte(input, 0, ByteArray(1)) }
            assertFailsWith<IllegalStateException> { ended.halveByte(ByteArray(1), 0, out) }
            halveByte(input, 0, out)
        }
    }

    @Test fun arraysStartAndEndAChainOfCalls() {
        for (size in listOf(1, 1024, 1025, 70_000)) Probe.withMemory {
            val input = ByteArray(size + 3)
            val middle = bytes(size)
            val out = ByteArray(size)
            for (frame in 1..2) {
                Random(frame).nextBytes(input)
                halveByte(input, 3, middle)
                middle[0] = 100
                halveByte(middle, 0, out)
                assertContentEquals(ByteArray(size) { if (it == 0) 50 else (input[it + 3] / 4).toByte() }, out)
            }
        }
    }

    @Test fun eachInputCanBeAnArray() {
        val base = ULong.MAX_VALUE - 100uL
        val left = byteArrayOf(50, 1, 2, 3)
        val right = byteArrayOf(60, 70, 10, 20)
        val outArray = ByteArray(2)
        Probe.withMemory {
            val leftBuffer = bytes(4).apply { copyFrom(left) }
            val rightBuffer = bytes(4).apply { copyFrom(right) }
            val out = bytes(2)
            assertEquals(base + 36uL, mixed(base, left, 1, 2, out, rightBuffer, 2, 8))
            assertContentEquals(byteArrayOf(4, 4), out.toByteArray())
            assertEquals(base + 36uL, mixed(base, leftBuffer, 1, 2, out, right, 2, 10))
            assertContentEquals(byteArrayOf(5, 5), out.toByteArray())
            assertEquals(base + 36uL, mixed(base, left, 1, 2, out, right, 2, 12))
            assertContentEquals(byteArrayOf(6, 6), out.toByteArray())
            assertEquals(base + 11uL, mixed(base, left, 1, 2, out, left, 2, 14))
            assertContentEquals(byteArrayOf(7, 7), out.toByteArray())
            assertEquals(base + 11uL, mixed(base, leftBuffer, 1, 2, outArray, leftBuffer, 2, 16))
            assertContentEquals(byteArrayOf(8, 8), outArray)
        }
    }

    @Test fun eachOutputCanBeAnArray() {
        val first = ByteArray(1)
        val rest = ByteArray(2)
        Probe.withMemory {
            val input = bytes(3)
            val firstBuffer = bytes(1)
            val restBuffer = bytes(2)
            split(byteArrayOf(1, 2, 3), firstBuffer, restBuffer)
            assertContentEquals(byteArrayOf(1, 2, 3), firstBuffer.toByteArray() + restBuffer.toByteArray())
            input.copyFrom(byteArrayOf(4, 5, 6))
            split(input, first, restBuffer)
            assertContentEquals(byteArrayOf(4, 5, 6), first + restBuffer.toByteArray())
            input.copyFrom(byteArrayOf(7, 8, 9))
            split(input, firstBuffer, rest)
            assertContentEquals(byteArrayOf(7, 8, 9), firstBuffer.toByteArray() + rest)
            input.copyFrom(byteArrayOf(10, 11, 12))
            split(input, first, rest)
            assertContentEquals(byteArrayOf(10, 11, 12), first + rest)
        }
    }

    @Test fun passesEveryScalarBetweenAnArrayAndABuffer() {
        val out = ByteArray(2)
        Probe.withMemory {
            val middle = bytes(2)
            val total = everyScalar(
                false, -5_000_000_000_000, byteArrayOf(-1, 2, 3), 4_000_000_000u, middle, -100, 200u, 0.25f, -30_000, 60_000u,
                0.125, true, -2_000_000_000, 1uL shl 40,
            )
            assertEquals(-3_898_488_342_123.125, total)
            val negated = everyScalar(
                true, -5_000_000_000_000, middle, 4_000_000_000u, out, -100, 200u, 0.25f, -30_000, 60_000u,
                0.125, false, -2_000_000_000, 1uL shl 40,
            )
            assertEquals(3_898_488_342_123.625, negated)
        }
        assertContentEquals(byteArrayOf(-1, 2), out)
    }

    @Test fun invalidCallsChangeNoArrayAndNoBuffer() {
        val values = byteArrayOf(50, 1, 2, 3)
        Probe.withMemory {
            val input = bytes(4).apply { copyFrom(values) }
            val out = bytes(2)
            for (offset in listOf(-1, 5, Int.MIN_VALUE, Int.MAX_VALUE)) {
                assertFailsWith<IllegalArgumentException> { halveByte(values, offset, out) }
                assertFailsWith<IllegalArgumentException> { halveByte(input, offset, values) }
            }
            assertFailsWith<IllegalArgumentException> { split(values, out, out) }
            assertFailsWith<IllegalArgumentException> { split(input, values, values) }
            assertFailsWith<IllegalArgumentException> { mixed(0uL, input, 0, 1, input, values, 0, 8) }
            assertContentEquals(ByteArray(2), out.toByteArray())
            assertContentEquals(byteArrayOf(50, 1, 2, 3), input.toByteArray())
        }
        assertContentEquals(byteArrayOf(50, 1, 2, 3), values)
    }

    @Test fun arraysShowExactlyWhatBloodWrote() {
        val untouched = byteArrayOf(7, 8)
        val first = byteArrayOf(9, 9)
        val rest = byteArrayOf(9, 9)
        Probe.withMemory {
            val digits = bytes(2).apply { copyFrom("42".encodeToByteArray()) }
            assertEquals(42uL, claim(digits, untouched))
            val input = bytes(3).apply { copyFrom(byteArrayOf(1, 2, 3)) }
            assertFailsWith<ArithmeticException> { split(input, first, rest) }
        }
        assertContentEquals(byteArrayOf(7, 8), untouched)
        assertContentEquals(byteArrayOf(1, 2), first)
        assertContentEquals(byteArrayOf(3, 9), rest)
    }

    @Test fun arraysMixWithBuffersOfEveryOpenScope() {
        val out = ByteArray(1)
        Probe.withMemory {
            val outer = this
            val outerBuffer = bytes(1)
            val expired = Probe.withMemory {
                val innerBuffer = bytes(1)
                halveByte(byteArrayOf(-8), 0, outerBuffer)
                halveByte(outerBuffer, 0, out)
                assertEquals(-2, out[0])
                outer.halveByte(byteArrayOf(12), 0, innerBuffer)
                outer.halveByte(innerBuffer, 0, out)
                assertEquals(3, out[0])
                innerBuffer
            }
            assertFailsWith<IllegalStateException> { halveByte(out, 0, expired) }
            assertFailsWith<IllegalStateException> { halveByte(expired, 0, out) }
            assertEquals(3, out[0])
            assertEquals(-4, outerBuffer[0])
        }
    }
}

private fun Probe.Bytes.toByteArray() = ByteArray(size) { this[it] }
