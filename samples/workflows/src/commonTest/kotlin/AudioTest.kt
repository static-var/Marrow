package com.example.workflows

import kotlin.test.*

class AudioTest {
    @Test fun averagesWithoutOverflow() {
        val mono = ShortArray(6)
        downmixStereo(
            shortArrayOf(32767, 32767, -32768, -32768, 32767, -32768, 1, 2, -1, -2, 100, -300),
            mono,
        )
        assertContentEquals(shortArrayOf(32767, -32768, 0, 1, -1, -100), mono)
    }

    @Test fun downmixesALongerBuffer() {
        val mono = ShortArray(4801)
        downmixStereo(ShortArray(mono.size * 2) { i -> (if (i % 2 == 0) i * 3 else -i).toShort() }, mono)
        // Frame i has the samples 6i and -(2i + 1), so the average is (4i - 1) / 2.
        for (i in mono.indices) assertEquals(if (i == 0) 0 else 2 * i - 1, mono[i].toInt(), "Frame $i")
    }

    @Test fun checksSizes() {
        downmixStereo(ShortArray(0), ShortArray(0))
        assertFailsWith<IllegalArgumentException> { downmixStereo(ShortArray(3), ShortArray(1)) }
        assertFailsWith<IllegalArgumentException> { downmixStereo(ShortArray(2), ShortArray(2)) }
    }
}
