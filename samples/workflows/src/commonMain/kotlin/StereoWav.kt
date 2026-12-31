package com.example.workflows

/** A complete WAV file with two channels of 16-bit PCM. */
object StereoWav {
    private const val HEADER_SIZE = 44
    private const val FRAME_SIZE = 4

    /** The header stores the bytes per second in 32 bits. */
    private const val MAX_SAMPLE_RATE = (0xFFFF_FFFFL / FRAME_SIZE).toInt()

    /** The file size for [frames] samples per channel. */
    fun size(frames: Int): Int {
        require(frames in 0..(Int.MAX_VALUE - HEADER_SIZE) / FRAME_SIZE) { "The file does not fit in an array" }
        return HEADER_SIZE + frames * FRAME_SIZE
    }

    /** Interleaves two channels and writes the file to [wav], which needs exactly [size] bytes. */
    fun mux(left: ShortArray, right: ShortArray, sampleRate: Int, wav: ByteArray) {
        require(left.size == right.size) { "The channels need the same number of samples" }
        require(sampleRate in 1..MAX_SAMPLE_RATE) { "The sample rate must be from 1 to $MAX_SAMPLE_RATE" }
        require(wav.size == size(left.size)) { "The output has the wrong size" }
        Workflows.muxStereoWav(left, right, sampleRate.toUInt(), wav)
    }
}
