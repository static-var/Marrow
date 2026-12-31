package com.example.workflows

import kotlin.random.Random
import kotlin.test.*

class PackBitsTest {
    /** The example from Apple Technical Note TN1023. */
    private val unpacked = bytes(
        0xAA, 0xAA, 0xAA, 0x80, 0x00, 0x2A, 0xAA, 0xAA, 0xAA, 0xAA, 0x80, 0x00,
        0x2A, 0x22, 0xAA, 0xAA, 0xAA, 0xAA, 0xAA, 0xAA, 0xAA, 0xAA, 0xAA, 0xAA,
    )
    private val packed = bytes(
        0xFE, 0xAA, 0x02, 0x80, 0x00, 0x2A, 0xFD, 0xAA, 0x03, 0x80, 0x00, 0x2A, 0x22, 0xF7, 0xAA,
    )

    private fun encode(bytes: ByteArray): ByteArray {
        val out = ByteArray(PackBits.maxEncodedSize(bytes.size))
        return out.copyOf(PackBits.encode(bytes, out))
    }

    private fun decode(packed: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        return out.copyOf(PackBits.decode(packed, out))
    }

    /** A direct reading of the format, separate from the Blood decoder. */
    private fun referenceDecode(packed: ByteArray): ByteArray {
        val out = mutableListOf<Byte>()
        val input = packed.iterator()
        while (input.hasNext()) {
            val header = input.next().toInt()
            if (header >= 0) repeat(header + 1) { out += input.next() }
            else if (header != -128) input.next().let { value -> repeat(1 - header) { out += value } }
        }
        return out.toByteArray()
    }

    @Test fun matchesThePublishedExample() {
        assertContentEquals(packed, encode(unpacked))
        assertContentEquals(unpacked, decode(packed, unpacked.size))
    }

    @Test fun splitsLongPackets() {
        assertContentEquals(bytes(0x81, 7), encode(ByteArray(128) { 7 }))
        assertContentEquals(bytes(0x81, 7, 0x00, 7), encode(ByteArray(129) { 7 }))
        assertContentEquals(bytes(0x81, 7, 0xFF, 7), encode(ByteArray(130) { 7 }))
        val distinct = ByteArray(129) { it.toByte() }
        assertContentEquals(bytes(127) + distinct.copyOf(128) + bytes(0, 128), encode(distinct))
        assertEquals(131, PackBits.maxEncodedSize(129))
    }

    @Test fun startsARunAtTheThirdEqualByte() {
        assertContentEquals(bytes(0, 1, 0xFE, 7), encode(bytes(1, 7, 7, 7)))
        assertContentEquals(bytes(3, 1, 7, 7, 2), encode(bytes(1, 7, 7, 2)))
    }

    @Test fun restoresDataWithRunsAndLiterals() {
        val random = Random(1)
        for (size in listOf(0, 1, 2, 3, 127, 128, 129, 255, 256, 257, 5000)) for (symbols in listOf(1, 2, 3, 256)) {
            val bytes = ByteArray(size) { random.nextInt(symbols).toByte() }
            val packed = encode(bytes)
            assertContentEquals(bytes, referenceDecode(packed), "Encoding $size bytes with $symbols symbols")
            assertContentEquals(bytes, decode(packed, size), "Decoding $size bytes with $symbols symbols")
        }
    }

    @Test fun reusesLargerBuffers() {
        val packed = ByteArray(PackBits.maxEncodedSize(300)) { 0x55 }
        val bytes = ByteArray(300)
        for (size in listOf(300, 10, 0)) {
            val source = ByteArray(size) { (it / 4).toByte() }
            val packedSize = PackBits.encode(source, packed)
            assertEquals(size, PackBits.decode(packed, bytes, packedSize))
            assertContentEquals(source, bytes.copyOf(size))
        }
    }

    @Test fun skipsTheReservedHeader() {
        assertContentEquals(bytes(5, 5, 6), decode(bytes(128, 0xFF, 5, 128, 0, 6, 128), 3))
    }

    @Test fun rejectsIncompleteData() {
        for (data in listOf(bytes(0), bytes(2, 1, 2), bytes(127), bytes(0xFF), bytes(0, 1, 0x81))) {
            assertFailsWith<IllegalArgumentException>(data.toList().toString()) { decode(data, 1000) }
        }
        // The rest of the array is not part of the data.
        assertFailsWith<IllegalArgumentException> { PackBits.decode(bytes(1, 5, 6), ByteArray(10), packedSize = 2) }
    }

    @Test fun rejectsOutputThatDoesNotFit() {
        assertFailsWith<IllegalArgumentException> { decode(packed, unpacked.size - 1) }
        assertFailsWith<IllegalArgumentException> { decode(bytes(2, 1, 2, 3), 2) }
        assertFailsWith<IllegalArgumentException> { decode(bytes(0x81, 1), 0) }
        assertFailsWith<IllegalArgumentException> { PackBits.encode(ByteArray(129), ByteArray(130)) }
    }

    @Test fun rejectsInvalidSizes() {
        for (size in listOf(-1, 4)) {
            assertFailsWith<IllegalArgumentException> { PackBits.decode(ByteArray(3), ByteArray(3), size) }
        }
        assertFailsWith<IllegalArgumentException> { PackBits.maxEncodedSize(-1) }
        assertFailsWith<IllegalArgumentException> { PackBits.maxEncodedSize(Int.MAX_VALUE) }
    }
}
