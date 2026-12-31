package com.example.workflows

/** The lossless run-length code of TIFF and Macintosh files. The data does not contain its decoded size. */
object PackBits {
    /** The largest output for [size] bytes. */
    fun maxEncodedSize(size: Int): Int {
        require(size >= 0) { "The size is negative" }
        val encoded = size + (size + 127L) / 128
        require(encoded <= Int.MAX_VALUE) { "The output does not fit in an array" }
        return encoded.toInt()
    }

    /** Writes to the start of [packed], which needs [maxEncodedSize] bytes. Returns the encoded size. */
    fun encode(bytes: ByteArray, packed: ByteArray): Int {
        require(packed.size >= maxEncodedSize(bytes.size)) { "The output is too small" }
        return Workflows.packBits(bytes, packed).toInt()
    }

    /**
     * Decodes the first [packedSize] bytes to the start of [bytes]. Returns the decoded size.
     *
     * @throws IllegalArgumentException if the data is malformed or does not fit. [bytes] can then hold partial output.
     */
    fun decode(packed: ByteArray, bytes: ByteArray, packedSize: Int = packed.size): Int {
        require(packedSize in 0..packed.size) { "The packed size is outside the array" }
        val size = Workflows.unpackBits(packed, packedSize.toULong(), bytes)
        require(size != -1L) { "The PackBits data is incomplete" }
        require(size != -2L) { "The output is too small" }
        return size.toInt()
    }
}
