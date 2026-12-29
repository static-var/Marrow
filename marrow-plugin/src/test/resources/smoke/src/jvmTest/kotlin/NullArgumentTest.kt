package words_probe

import java.lang.reflect.InvocationTargetException
import kotlin.test.*

class NullArgumentTest {
    @Test fun nullArraysThrow() {
        val bytes = ByteArray::class.java
        val tidy = RawWords::class.java.getMethod("tidy", bytes, bytes)
        for ((text, out) in listOf(null to ByteArray(1), ByteArray(1) to null, null to null)) {
            val error = assertFailsWith<InvocationTargetException> { tidy.invoke(RawWords, text, out) }
            assertIs<NullPointerException>(error.cause)
        }
    }
}
