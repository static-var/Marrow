package consumer

import kotlin.test.*

class DivisionTest {
    @Test fun divides() {
        assertEquals(3, divide(6, 2))
        assertFailsWith<ArithmeticException> { divide(6, 0) }
    }
}
