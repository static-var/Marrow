package probe

import kotlin.js.json
import kotlin.test.*

class MixedJsTest {
    @Test fun outputsMustNotOverlap() {
        val whole = ByteArray(8)
        fun part(start: Int, size: Int) = whole.part(start, size)
        Probe.withMemory {
            val input = bytes(8)
            for (i in 0..<8) input[i] = (i + 1).toByte()
            val overlapping = listOf(part(0, 4) to part(3, 4), part(3, 4) to part(0, 4), whole to part(2, 1), part(1, 2) to part(1, 2))
            for ((first, second) in overlapping) assertFailsWith<IllegalArgumentException> { split(input, first, second) }
            part(4, 0).let { empty -> assertFailsWith<IllegalArgumentException> { split(input, empty, empty) } }
            assertContentEquals(ByteArray(8), whole)
            split(input, part(4, 4), part(1, 3))
            assertContentEquals(byteArrayOf(0, 5, 6, 7, 1, 2, 3, 4), whole)
            split(input, part(4, 0), whole)
            assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), whole)
        }
    }

    @Test fun callsUseTheBytesOfAnArrayAndNoneOfItsMembers() {
        val whole = ByteArray(8)
        val array = whole.part(1, 3).forbidMembers()
        val other = whole.part(5, 2).forbidMembers()
        Probe.withMemory {
            val buffer = bytes(3)
            val short = bytes(2)
            buffer.copyFrom(byteArrayOf(8, 16, 24))
            buffer.copyInto(array)
            assertContentEquals(byteArrayOf(0, 8, 16, 24, 0, 0, 0, 0), whole)
            assertFailsWith<IndexOutOfBoundsException> { short.copyFrom(array) }
            assertFailsWith<IndexOutOfBoundsException> { bytes(4).copyInto(array) }
            assertFailsWith<IllegalArgumentException> { halveByte(array, 4, short) }
            halveByte(array, 1, short)
            halveByte(buffer, 0, array)
            buffer.copyFrom(array)
            assertEquals(listOf<Byte>(4, 8, 12, 8, 12), List(3) { buffer[it] } + List(2) { short[it] })
            split(bytes(5).apply { copyFrom(byteArrayOf(1, 2, 3, 4, 5)) }, array, other)
        }
        assertContentEquals(byteArrayOf(0, 1, 2, 3, 0, 4, 5, 0), whole)
    }
}

private fun ByteArray.part(start: Int, size: Int) = asDynamic().subarray(start, start + size).unsafeCast<ByteArray>()

private fun ByteArray.forbidMembers() = also {
    for (member in listOf("length", "byteLength", "byteOffset", "buffer", "constructor", "set", "subarray", "slice")) {
        js("Object").defineProperty(it, member, json("get" to { fail("A call used $member") }))
    }
}
