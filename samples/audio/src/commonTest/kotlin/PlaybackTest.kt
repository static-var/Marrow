package com.example.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals

class PlaybackTest {
    // The samples 1000, -1000, 32767 and -32768, then half of another sample.
    private val pcm = byteArrayOf(0xE8.toByte(), 0x03, 0x18, 0xFC.toByte(), 0xFF.toByte(), 0x7F, 0x00, 0x80.toByte(), 0x01)

    @Test fun decodesCompleteSamples() {
        assertContentEquals(shortArrayOf(1000, -1000, 32767, -32768), preparePlayback(pcm))
    }

    @Test fun changesTheVolume() {
        assertContentEquals(shortArrayOf(500, -500, 16383, -16384), preparePlayback(pcm, gainPercent = 50))
        assertContentEquals(shortArrayOf(2000, -2000, 32767, -32768), preparePlayback(pcm, gainPercent = 200))
        assertContentEquals(ShortArray(4), preparePlayback(pcm, gainPercent = 0))
    }
}
