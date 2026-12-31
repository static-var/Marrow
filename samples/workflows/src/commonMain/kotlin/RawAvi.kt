package com.example.workflows

/**
 * Writes AVI files with uncompressed RGB video and one channel of 16-bit PCM.
 * Each frame is followed by the audio that plays with it.
 */
class RawAvi(val width: Int, val height: Int, val frameRate: Int, val sampleRate: Int) {
    init {
        require(width in 1..MAX_SIDE && height in 1..MAX_SIDE) { "The sides must be from 1 to $MAX_SIDE" }
        require(frameRate in 1..240) { "The frame rate must be from 1 to 240" }
        require(sampleRate in 8_000..192_000) { "The sample rate must be from 8000 to 192000" }
    }

    /** The audio samples that [mux] needs for [frames]. A partial sample at the end is dropped. */
    fun sampleCount(frames: Int): Int {
        require(frames > 0) { "The video needs at least one frame" }
        val samples = frames.toLong() * sampleRate / frameRate
        require(samples <= Int.MAX_VALUE) { "The audio does not fit in an array" }
        return samples.toInt()
    }

    /** The file size for [frames]. */
    fun size(frames: Int): Int {
        val stride = (width * 3L + 3) / 4 * 4
        val size = HEADERS_SIZE + frames * (stride * height + FRAME_HEADERS_SIZE) + sampleCount(frames) * 2L
        require(size <= Int.MAX_VALUE) { "The file does not fit in an array" }
        return size.toInt()
    }

    /**
     * Writes a file to the start of [avi], which needs [size] bytes. Returns the file size.
     *
     * [rgb] holds whole frames without padding, from the top row down. [pcm] needs [sampleCount] samples.
     */
    fun mux(rgb: ByteArray, pcm: ShortArray, avi: ByteArray): Int {
        val frameSize = width * 3L * height
        require(rgb.size % frameSize == 0L) { "The RGB data needs whole frames" }
        val frames = (rgb.size / frameSize).toInt()
        require(pcm.size == sampleCount(frames)) { "The audio and video need the same duration" }
        require(rgb !== avi) { "Use separate input and output arrays" }
        require(avi.size >= size(frames)) { "The output is too small" }
        return Workflows.muxAvi(
            rgb, pcm, width.toUInt(), height.toUInt(), frameRate.toUInt(), sampleRate.toUInt(), avi,
        ).toInt()
    }

    private companion object {
        /** The stream header stores each side in 16 signed bits. */
        const val MAX_SIDE = 32_767

        /** The file headers and the index header. */
        const val HEADERS_SIZE = 332L

        /** Two chunk headers and two index entries. */
        const val FRAME_HEADERS_SIZE = 48L
    }
}
