package com.example.audio

/** Turns little-endian PCM16 bytes into samples for playback. 0 percent mutes them and 100 percent keeps their volume. */
fun preparePlayback(pcm: ByteArray, gainPercent: Int = 100): ShortArray {
    require(gainPercent in 0..200) { "Gain must be from 0 to 200 percent, not $gainPercent" }
    val samples = ShortArray(AudioInput.countSamples(pcm))
    AudioDecoder.decodePcm16(pcm, samples)
    AudioPlayer.applyGain(samples, gainPercent)
    return samples
}
