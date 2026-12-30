package taken

import kotlin.test.*

class TakenTest {
    @Test fun exportsMayHaveTheNamesOfCFunctions() {
        assertEquals(-3, Taken.divide(-7, 2))
        assertFailsWith<ArithmeticException> { Taken.divide(1, 0) }
    }

    @Test fun namesMayStartLikeThoseOfPackedCalls() {
        assertEquals(1uL, Taken.packed_divide(ULong.MAX_VALUE, 2uL))
        assertFailsWith<ArithmeticException> { Taken.packed_divide(1uL, 0uL) }
    }
}
