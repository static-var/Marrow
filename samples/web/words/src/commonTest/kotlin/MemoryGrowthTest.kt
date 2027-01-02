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

    @Test fun readsAnArrayFromMemoryThatGrewDuringTheCall() {
        val text = "ab  ".repeat(25_000).encodeToByteArray()
        val tidied = ("ab ".repeat(24_999) + "ab").encodeToByteArray()
        repeat(2) {
            val out = ByteArray(tidied.size)
            Bindings.withMemory {
                val input = bytes(text.size)
                input.copyFrom(text)
                tidy(input, out)
            }
            assertContentEquals(tidied, out)
            assertFailsWith<ArithmeticException> { Words.averageBytes("") }
        }
    }
}
