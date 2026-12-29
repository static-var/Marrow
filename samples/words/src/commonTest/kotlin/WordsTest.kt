package dev.staticvar.marrow.samples.words

import kotlin.test.*

class WordsTest {
    @Test fun splitsAtAsciiSpacesOnly() {
        assertEquals(3, Words.count("  one two   three "))
        assertEquals(1, Words.count("one\ttwo\nthree\u00A0four"))
    }

    @Test fun averagesUtf8BytesRoundedDown() {
        assertEquals(2, Words.averageBytes("a bbb"))
        assertEquals(3, Words.averageBytes("é 👋"))
        assertEquals(1, Words.averageBytes("a bb"))
    }

    @Test fun tidiesNonAsciiText() {
        assertEquals("héllo 👋 世界", Words.tidy("  héllo   👋 世界 "))
        assertEquals("a b", Words.tidy("a b"))
    }

    @Test fun acceptsTextWithoutWords() {
        for (text in listOf("", "   ")) {
            assertEquals(0, Words.count(text))
            assertEquals("", Words.tidy(text))
        }
    }

    @Test fun trapDoesNotAffectLaterCalls() {
        for (text in listOf("", "   ")) {
            assertFailsWith<ArithmeticException> { Words.averageBytes(text) }
            assertEquals(0, Words.count(text))
            assertEquals(2, Words.averageBytes("a bbb"))
            assertEquals("a b", Words.tidy(" a  b "))
        }
    }

    @Test fun rejectsTextThatUtf8CannotEncode() {
        assertFailsWith<CharacterCodingException> { Words.count("\uD83D") }
    }
}
