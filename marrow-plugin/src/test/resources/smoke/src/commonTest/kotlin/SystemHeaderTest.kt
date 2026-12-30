import kotlin.test.*

class SystemHeaderTest {
    @Test fun librariesMayHaveTheNamesOfSystemHeaders() {
        assertEquals(3, stdio.Divider.divide(6, 2))
        assertEquals(3, string.Divider.divide(6, 2))
        val stdioTrap = assertFailsWith<ArithmeticException> { stdio.Divider.divide(1, 0) }
        assertEquals("Blood runtime trap: code 2 (division_by_zero) in stdio_divide", stdioTrap.message)
        val stringTrap = assertFailsWith<ArithmeticException> { string.Divider.divide(1, 0) }
        assertEquals("Blood runtime trap: code 2 (division_by_zero) in string_divide", stringTrap.message)
    }
}
