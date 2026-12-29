package dev.staticvar.marrow

import java.util.concurrent.Executors
import kotlin.test.*

class ConcurrencyTest {
    @Test fun trapsAreThreadLocal() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = List(4) { worker ->
                pool.submit {
                    repeat(1000) {
                        if (worker % 2 == 0) assertFailsWith<ArithmeticException> { Marrow.divide(it, 0) }
                        assertEquals(it, Marrow.divide(it * 3, 3))
                    }
                }
            }
            jobs.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
    }
}
