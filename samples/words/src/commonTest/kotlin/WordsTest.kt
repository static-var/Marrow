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

    /** The unpaired surrogates come from `Char`, because an incremental Kotlin/JS build changes them to '?' in a string literal. */
    @Test fun rejectsTextThatUtf8CannotEncode() {
        val high = Char(0xD83D)
        val low = Char(0xDC4B)
        for (text in listOf("$high", "a $low b", "$low$high")) {
            assertFailsWith<CharacterCodingException> { Words.count(text) }
            assertFailsWith<CharacterCodingException> { Words.averageBytes(text) }
            assertFailsWith<CharacterCodingException> { Words.tidy(text) }
        }
    }

    @Test fun keepsZeroCharacters() {
        assertEquals(3, Words.averageBytes("a\u0000b"))
        assertEquals("a\u0000b \u0000", Words.tidy(" a\u0000b  \u0000"))
    }

    @Test fun rawCallsAcceptBytesThatAreNotText() {
        val bytes = byteArrayOf(-1, 32, 32, 0, -64)
        assertEquals(2uL, Bindings.count(bytes))
        val out = ByteArray(4)
        assertEquals(4uL, Bindings.tidy(bytes, out))
        assertContentEquals(byteArrayOf(-1, 32, 0, -64), out)
    }
}
