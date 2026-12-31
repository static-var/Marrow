package dev.staticvar.marrow.samples.words

import kotlin.test.*

class MemoryGrowthTest {
    /** The list of words needs more memory than the text, so the memory grows during the call. A trap discards all of it. */
    @Test fun readsTheResultFromMemoryThatGrewDuringTheCall() {
        val text = "ab  ".repeat(25_000)
        val tidied = "ab ".repeat(24_999) + "ab"
        repeat(2) {
            assertTrue(Words.tidy(text) == tidied)
            assertFailsWith<ArithmeticException> { Words.averageBytes("") }
        }
    }
}
