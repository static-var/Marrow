package com.example.workflows

/** Averages each pair of interleaved PCM16 samples. Rounds toward zero. */
fun downmixStereo(stereo: ShortArray, mono: ShortArray) {
    require(stereo.size.toLong() == mono.size * 2L) { "Stereo data needs 2 samples per mono sample" }
    Workflows.downmixStereo(stereo, mono)
}
