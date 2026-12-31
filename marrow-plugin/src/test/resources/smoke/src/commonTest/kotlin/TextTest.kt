package probe

import kotlin.test.*

/** The unpaired surrogates come from `Char`, because an incremental Kotlin/JS build changes them to '?' in a string literal. */
class TextTest {
    @Test fun passesUtf8BetweenScalars() {
        val text = "a\u0000\u00E9\uD83D\uDC4B"
        val bytes = listOf(0x61, 0x00, 0xC3, 0xA9, 0xF0, 0x9F, 0x91, 0x8B)
        bytes.forEachIndexed { i, byte -> Probe.expectByte(i.toULong(), text, byte.toUByte()) }
        assertFailsWith<ArithmeticException> { Probe.expectByte(0u, text, 0x62u) }
        assertFailsWith<ArithmeticException> { Probe.expectByte(bytes.size.toULong(), text, 0u) }
        assertFailsWith<ArithmeticException> { Probe.expectByte(0u, "", 0u) }
        assertFailsWith<CharacterCodingException> { Probe.expectByte(0u, "a${Char(0xD83D)}", 0x61u) }
    }

    @Test fun decodesOnlyTheReportedBytes() {
        assertEquals("", Probe.fromHex(""))
        assertEquals("a\u0000\u00E9\uD83D\uDC4B", Probe.fromHex("6100C3A9F09F918B"))
        assertFailsWith<CharacterCodingException> { Probe.fromHex("61${Char(0xDC4B)}") }
    }

    @Test fun rejectsOutputThatIsNotUtf8ButKeepsTheRawBytes() {
        for (hex in listOf("FF", "80", "C080", "EDA080", "F4908080", "61C3", "F09F91")) {
            assertFailsWith<CharacterCodingException>(hex) { Probe.fromHex(hex) }
        }
        val out = ByteArray(2)
        assertEquals(2uL, Probe.fromHex("C080".encodeToByteArray(), out))
        assertContentEquals(byteArrayOf(-64, -128), out)
    }

    /** As an Int, the last three lengths are 0, 1 and -1. */
    @Test fun rejectsALengthBeyondTheOutput() {
        assertEquals("\u0000", Probe.claim("1"))
        assertEquals("\u0000\u0000", Probe.claim("02"))
        for (length in listOf("2", "03", "4294967296", "4294967297", "18446744073709551615")) {
            assertFailsWith<IllegalStateException>(length) { Probe.claim(length) }
            assertEquals(length.toULong(), Probe.claim(length.encodeToByteArray(), ByteArray(0)))
        }
    }

    @Test fun trapKeepsItsException() {
        assertFailsWith<ArithmeticException> { Probe.claim("99999999999999999999") }
        assertEquals("", Probe.claim(""))
    }
}
