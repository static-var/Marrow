package dev.staticvar.marrow.samples.words

/**
 * Splits text into words at the ASCII space (U+0020) only. Tabs, line breaks and other Unicode spaces are part of a word.
 *
 * Blood receives the text as UTF-8. Text with an unpaired surrogate throws [CharacterCodingException].
 */
object Words {
    fun count(text: String): Int = Bindings.count(text.toUtf8()).toInt()

    /**
     * The mean word length in UTF-8 bytes, not characters, rounded down.
     *
     * @throws ArithmeticException if [text] has no words
     */
    fun averageBytes(text: String): Int = Bindings.average(text.toUtf8()).toInt()

    /** Removes spaces at both ends and leaves one space between words. */
    fun tidy(text: String): String {
        val input = text.toUtf8()
        // Tidying only removes bytes, so the output always fits in the size of the input.
        val output = ByteArray(input.size)
        val length = Bindings.tidy(input, output).toInt()
        return output.decodeToString(endIndex = length, throwOnInvalidSequence = true)
    }
}

private fun String.toUtf8() = encodeToByteArray(throwOnInvalidSequence = true)
