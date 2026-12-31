package com.example.workflows

import kotlin.test.*

class VideoTest {
    @Test fun addsAbsoluteDifferencesOfUnsignedSamples() {
        assertEquals(255 + 255 + 1 + 0, planeDifference(bytes(0, 255, 127, 200), bytes(255, 0, 128, 200)))
        assertEquals(1920L * 1080 * 255, planeDifference(ByteArray(1920 * 1080), ByteArray(1920 * 1080) { -1 }))
        assertEquals(0, planeDifference(ByteArray(0), ByteArray(0)))
        val plane = ByteArray(1001) { it.toByte() }
        assertEquals(0, planeDifference(plane, plane))
    }

    @Test fun blendsAndRounds() {
        val blended = ByteArray(5)
        // 64/256 of the way: 63.75, 191.25, 100, 0.5 and 254.25.
        blendPlanes(bytes(0, 255, 100, 0, 255), bytes(255, 0, 100, 2, 252), 64, blended)
        assertContentEquals(bytes(64, 191, 100, 1, 254), blended)
    }

    @Test fun endWeightsReturnTheInputs() {
        val from = ByteArray(1001) { it.toByte() }
        val to = ByteArray(1001) { (it * 5 + 9).toByte() }
        val blended = ByteArray(1001)
        blendPlanes(from, to, 0, blended)
        assertContentEquals(from, blended)
        blendPlanes(from, to, 256, blended)
        assertContentEquals(to, blended)
    }

    @Test fun rejectsWrongSizesAndWeights() {
        assertFailsWith<IllegalArgumentException> { planeDifference(ByteArray(2), ByteArray(3)) }
        assertFailsWith<IllegalArgumentException> { blendPlanes(ByteArray(2), ByteArray(3), 1, ByteArray(2)) }
        assertFailsWith<IllegalArgumentException> { blendPlanes(ByteArray(2), ByteArray(2), 1, ByteArray(3)) }
        for (weight in listOf(-1, 257)) {
            assertFailsWith<IllegalArgumentException> { blendPlanes(ByteArray(2), ByteArray(2), weight, ByteArray(2)) }
        }
    }
}
