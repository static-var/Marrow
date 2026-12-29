package words_probe

import kotlin.test.*

class RawWordsTest {
    @Test fun countsWords() {
        assertEquals(3uL, RawWords.count("  one two   three ".encodeToByteArray()))
        assertEquals(0uL, RawWords.count(ByteArray(0)))
    }

    @Test fun averageOfNoWordsTraps() {
        assertFailsWith<ArithmeticException> { RawWords.average(ByteArray(0)) }
        assertEquals(2uL, RawWords.average("a bbb".encodeToByteArray()))
    }

    @Test fun reportsTheSizeItNeedsAndFillsWhatFits() {
        val text = " a  b ".encodeToByteArray()
        assertEquals(3uL, RawWords.tidy(text, ByteArray(0)))
        val short = ByteArray(2)
        assertEquals(3uL, RawWords.tidy(text, short))
        assertEquals("a ", short.decodeToString())
        val out = ByteArray(3)
        assertEquals(3uL, RawWords.tidy(text, out))
        assertEquals("a b", out.decodeToString())
        assertEquals(0uL, RawWords.tidy(ByteArray(0), ByteArray(0)))
    }

    @Test fun rejectsSharedArray() {
        val text = "a b".encodeToByteArray()
        assertFailsWith<IllegalArgumentException> { RawWords.tidy(text, text) }
    }
}
