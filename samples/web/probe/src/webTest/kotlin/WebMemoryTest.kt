@file:OptIn(ExperimentalWasmJsInterop::class)

package probe

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.js
import kotlin.test.*

class WebMemoryTest {
    @Test fun aFullStackEndsTheBlock() {
        val saved = mutableListOf<Probe.Bytes>()
        val failures = failuresWithLittleStack {
            Probe.withMemory {
                saved += bytes(1)
                fillStack(0)
            }
        }
        assertEquals(ATTEMPTS, failures)
        assertTrue(saved.size > 1, "No block started")
        for (buffer in saved) assertFailsWith<IllegalStateException> { buffer[0] }
        assertEquals(3, Probe.shadow(6, 2))
        assertEquals(0, Probe.withMemory { bytes(1)[0] })
    }

    @Test fun aNestedBlockThatCannotStartLeavesTheOuterBlockOpen() {
        Probe.withMemory {
            val buffer = bytes(1)
            val failures = failuresWithLittleStack { Probe.withMemory {} }
            assertTrue(failures in 1..<ATTEMPTS, "$failures of $ATTEMPTS attempts failed")
            assertEquals(0, buffer[0])
        }
    }

    @Test fun buffersOutliveGrowthAndShareTheLimitWithNestedScopes() {
        Probe.withMemory {
            val input = bytes(2)
            val out = bytes(1)
            input[1] = -8
            bytes(40 shl 20)
            assertEquals(-8, input[1])
            Probe.withMemory {
                assertFailsWith<IllegalArgumentException> { bytes(MEMORY_LIMIT - BUFFER_COST) }
                bytes(1)
            }
            halveByte(input, 1, out)
            assertEquals(-4, out[0])
        }
    }

    /** Blood can address 4 GiB, so the blocks fit only if each one frees its buffers. */
    @Test fun everyBlockReturnsItsMemoryAndItsBudget() {
        Probe.withMemory {
            repeat(50) {
                Probe.withMemory {
                    bytes(0)
                    bytes(MEMORY_LIMIT - 3 * BUFFER_COST - 1)
                    bytes(1)
                    assertFailsWith<IllegalArgumentException> { bytes(0) }
                }
            }
        }
    }
}

private fun fillStack(depth: Int): Int = if (depth < 0) 0 else fillStack(depth + 1) + fillStack(depth + 2)

internal const val ATTEMPTS = 400

/** One call comes before, because V8 compiles no code when the stack is almost full. */
internal fun failuresWithLittleStack(action: () -> Unit): Int = failuresWithLittleStack(ATTEMPTS, action)

private fun failuresWithLittleStack(attempts: Int, action: () -> Unit): Int =
    js("""{
        try { action() } catch (error) {}
        let left = attempts;
        let failures = 0;
        const fill = () => {
            try { fill() } catch (error) {}
            if (left-- > 0) try { action() } catch (error) { failures++ }
        };
        fill();
        return failures;
    }""")
