package com.example.workflows

import java.io.ByteArrayInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.test.*

class StereoWavReaderTest {
    @Test fun javaReadsTheFormatAndSamples() {
        val left = ShortArray(4801) { (it * 13 - 30_000).toShort() }
        val right = ShortArray(4801) { (20_000 - it * 11).toShort() }
        val wav = ByteArray(StereoWav.size(left.size))
        StereoWav.mux(left, right, 48_000, wav)

        AudioSystem.getAudioInputStream(ByteArrayInputStream(wav)).use { audio ->
            assertTrue(audio.format.matches(AudioFormat(48_000f, 16, 2, true, false)), "${audio.format}")
            assertEquals(4801, audio.frameLength)
            val data = audio.readAllBytes()
            assertEquals(4801 * 4, data.size)
            fun sample(i: Int) = ((data[i * 2 + 1].toInt() shl 8) or (data[i * 2].toInt() and 0xFF)).toShort()
            for (i in left.indices) {
                assertEquals(left[i], sample(i * 2), "Left $i")
                assertEquals(right[i], sample(i * 2 + 1), "Right $i")
            }
        }
    }
}
