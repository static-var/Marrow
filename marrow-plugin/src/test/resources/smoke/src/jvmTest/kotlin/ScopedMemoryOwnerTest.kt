package probe

import critical.Critical
import kotlin.test.*

class ScopedMemoryOwnerTest {
    private fun onNewThread(stackSize: Long = 0, action: () -> Unit) {
        var result = Result.success(Unit)
        Thread(null, { result = runCatching(action) }, "test", stackSize).apply { start() }.join()
        result.getOrThrow()
    }

    private fun inEveryFrame(action: () -> Unit) {
        try {
            inEveryFrame(action)
        } catch (_: StackOverflowError) {
        }
        action()
    }

    private fun overflow(depth: Int): Int = overflow(depth + 1) + 1

    /** With a full stack, the JVM cannot find a native method that it did not call before. */
    @Test fun everyExitOnAFullStackEndsTheScope() {
        assertEquals(3, Probe.shadow(6, 2))
        val exits = listOf<() -> Unit>({}, { throw NoSuchElementException() }, { overflow(0) }, { Probe.shadow(6, 0) })
        for (exit in exits) onNewThread(stackSize = 256 * 1024) {
            val saved = ArrayList<Probe.Bytes>(10_000)
            val block: Probe.Memory.() -> Unit = {
                saved += bytes(1000)
                exit()
            }
            inEveryFrame {
                try {
                    Probe.withMemory(block)
                } catch (_: Throwable) {
                }
            }
            assertTrue(saved.size > 10)
            Probe.withMemory {
                for (buffer in saved) assertFailsWith<IllegalStateException> { buffer[0] }
                bytes(MEMORY_LIMIT - BUFFER_COST)
            }
        }
    }

    @Test fun openScopesOfAThreadShareOneLimit() {
        Probe.withMemory {
            val outer = this
            val first = bytes(MEMORY_LIMIT / 2 - BUFFER_COST)
            repeat(2) {
                Probe.withMemory {
                    assertFailsWith<IllegalArgumentException> { bytes(MEMORY_LIMIT / 2 - BUFFER_COST + 1) }
                    bytes(MEMORY_LIMIT / 2 - BUFFER_COST)
                    assertFailsWith<IllegalArgumentException> { bytes(0) }
                    assertFailsWith<IllegalArgumentException> { outer.bytes(0) }
                    onNewThread { Probe.withMemory { bytes(MEMORY_LIMIT - BUFFER_COST) } }
                }
            }
            assertEquals(0, first[0])
        }
    }

    @Test fun aBufferLivesAsLongAsTheScopeThatMadeIt() {
        Probe.withMemory {
            val outer = this
            val buffers = Probe.withMemory {
                List(100) { number ->
                    bytes(1)
                    outer.bytes(1).also { it[0] = number.toByte() }
                }
            }
            val out = bytes(1)
            for ((number, buffer) in buffers.withIndex()) {
                halveByte(buffer, 0, out)
                assertEquals((number / 2).toByte(), out[0])
            }
        }
    }

    @Test fun aThreadSeesOnlyItsOwnScopesAndTraps() {
        Probe.withMemory {
            val outer = this
            val buffer = bytes(1)
            val array = byteArrayOf(6)
            onNewThread {
                assertFailsWith<IllegalStateException> { buffer[0] }
                assertFailsWith<IllegalStateException> { bytes(0) }
                Probe.withMemory {
                    val own = bytes(1)
                    assertFailsWith<IllegalStateException> { halveByte(buffer, 0, own) }
                    assertFailsWith<IllegalStateException> { halveByte(buffer, 0, array) }
                    assertFailsWith<IllegalStateException> { halveByte(array, 0, buffer) }
                    assertFailsWith<IllegalStateException> { outer.halveByte(own, 0, array) }
                    assertFailsWith<IllegalStateException> { outer.halveByte(array, 0, own) }
                    assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
                    assertFailsWith<IllegalStateException> { own[0] }
                }
            }
            assertEquals(0, buffer[0])
            assertEquals(6, array[0])
            assertEquals(3, Probe.shadow(6, 2))
        }
    }

    @Test fun aTrapInACriticalCallClosesThePackage() {
        Critical.withMemory {
            val buffer = bytes(1)
            fill(buffer, 7u)
            assertFailsWith<ArithmeticException> { Critical.mix(ShortArray(1), 0, ShortArray(1), 0, IntArray(1)) }
            assertFailsWith<IllegalStateException> { buffer[0] }
            assertFailsWith<IllegalStateException> { Critical.fill(ByteArray(1), 7u) }
        }
        Critical.fill(ByteArray(1), 7u)
    }
}
