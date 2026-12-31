package com.example.workflows

import kotlin.test.*

class StereoWavTest {
    @Test fun writesTheHeaderAndLittleEndianFrames() {
        val wav = ByteArray(StereoWav.size(2))
        StereoWav.mux(shortArrayOf(0x1234, -32768), shortArrayOf(-2, 32767), 44_100, wav)
        val expected = "RIFF".encodeToByteArray() + bytes(44, 0, 0, 0) + "WAVEfmt ".encodeToByteArray() +
            bytes(16, 0, 0, 0, 1, 0, 2, 0) + // format size, PCM, channels
            bytes(0x44, 0xAC, 0, 0, 0x10, 0xB1, 2, 0) + // 44,100 frames and 176,400 bytes per second
            bytes(4, 0, 16, 0) + // bytes per frame, bits per sample
            "data".encodeToByteArray() + bytes(8, 0, 0, 0) +
            bytes(0x34, 0x12, 0xFE, 0xFF, 0x00, 0x80, 0xFF, 0x7F)
        assertContentEquals(expected, wav)
    }

    @Test fun acceptsSilenceAndOneSourceForBothChannels() {
        val empty = ByteArray(StereoWav.size(0))
        StereoWav.mux(ShortArray(0), ShortArray(0), 48_000, empty)
        assertContentEquals(bytes(36, 0, 0, 0), empty.copyOfRange(4, 8))
        assertContentEquals(bytes(0, 0, 0, 0), empty.copyOfRange(40, 44))

        val mono = shortArrayOf(258)
        val wav = ByteArray(StereoWav.size(1))
        StereoWav.mux(mono, mono, 48_000, wav)
        assertContentEquals(bytes(2, 1, 2, 1), wav.copyOfRange(44, 48))
    }

    @Test fun rejectsWrongSizesAndRates() {
        val channel = ShortArray(2)
        assertFailsWith<IllegalArgumentException> { StereoWav.mux(channel, ShortArray(1), 48_000, ByteArray(52)) }
        for (size in listOf(51, 53)) {
            assertFailsWith<IllegalArgumentException> { StereoWav.mux(channel, channel, 48_000, ByteArray(size)) }
        }
        for (rate in listOf(0, -1, 1_073_741_824)) {
            assertFailsWith<IllegalArgumentException> { StereoWav.mux(channel, channel, rate, ByteArray(52)) }
        }
        assertEquals(2_147_483_644, StereoWav.size(536_870_900))
        for (frames in listOf(-1, 536_870_901)) assertFailsWith<IllegalArgumentException> { StereoWav.size(frames) }
    }
}
