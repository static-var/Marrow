@file:OptIn(ExperimentalNativeApi::class, ExperimentalStdlibApi::class, NativeRuntimeApi::class, ObsoleteWorkersApi::class)

package probe

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.test.*

class NativeMemoryTest {
    @Test fun anotherThreadCannotUseTheScope() {
        Probe.withMemory {
            val outer = this
            val input = bytes(1)
            val out = bytes(1)
            val array = byteArrayOf(6)
            input[0] = 8
            val uses = listOf<() -> Unit>(
                { input[0] },
                { input[0] = 1 },
                { input.copyFrom(ByteArray(0)) },
                { input.copyInto(ByteArray(1)) },
                { bytes(0) },
                { halveByte(input, 0, out) },
                { Probe.withMemory { halveByte(input, 0, bytes(1)) } },
                { Probe.withMemory { halveByte(input, 0, array) } },
                { Probe.withMemory { halveByte(array, 0, out) } },
                { Probe.withMemory { outer.halveByte(bytes(1), 0, array) } },
                { Probe.withMemory { outer.halveByte(array, 0, bytes(1)) } },
            )
            for (use in uses) assertFailsWith<IllegalStateException> { onAnotherThread(use) }
            assertEquals(6, array[0])
            assertEquals(0, out[0])
            halveByte(input, 0, out)
            assertEquals(4, out[0])
        }
    }

    @Test fun trapClosesOnlyTheScopesOfItsThread() {
        fun failOnAnotherThread() = onAnotherThread {
            Probe.withMemory {
                assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
                assertFailsWith<IllegalStateException> { Probe.shadow(6, 2) }
            }
            assertEquals(3, Probe.shadow(6, 2))
        }
        Probe.withMemory {
            val buffer = bytes(1)
            failOnAnotherThread()
            assertEquals(0, buffer[0])
            assertEquals(3, Probe.shadow(6, 2))

            assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
            failOnAnotherThread()
            assertFailsWith<IllegalStateException> { buffer[0] }
            assertFailsWith<IllegalStateException> { Probe.shadow(6, 2) }
        }
        assertEquals(3, Probe.shadow(6, 2))
    }

    @Test fun openScopesShareTheLimit() {
        Probe.withMemory {
            val outer = this
            bytes(MEMORY_LIMIT / 2 - BUFFER_COST)
            Probe.withMemory {
                bytes(MEMORY_LIMIT / 4 - BUFFER_COST)
                outer.bytes(MEMORY_LIMIT / 4 - BUFFER_COST)
                assertFailsWith<IllegalArgumentException> { bytes(0) }
                assertEquals(MEMORY_LIMIT / 4, onAnotherThread { Probe.withMemory { bytes(MEMORY_LIMIT / 4).size } })
            }
            assertFailsWith<IllegalArgumentException> { bytes(MEMORY_LIMIT / 4 - BUFFER_COST + 1) }
            bytes(MEMORY_LIMIT / 4 - BUFFER_COST)[0] = 1
            assertFailsWith<IllegalArgumentException> { bytes(0) }
        }
        Probe.withMemory { bytes(MEMORY_LIMIT - BUFFER_COST) }
    }

    @Test fun savedObjectsKeepNoArray() {
        val size = MEMORY_LIMIT / 2
        val before = heapBytes()
        var inside = 0L
        val saved = Probe.withMemory {
            val buffer = bytes(size)
            inside = heapBytes()
            listOf(this, buffer, { buffer[0] })
        }
        assertTrue(inside - before > size / 2, "The heap does not show an array in use")
        assertTrue(heapBytes() - before < size / 2, "A saved object keeps the array")
        assertEquals(size, (saved[1] as Probe.Bytes).size)
    }

    @Test fun anOpenScopeKeepsNoArrayOfTheCaller() {
        Probe.withMemory {
            val buffer = bytes(1)
            val held = ByteArray(1)
            // A stack frame keeps its arrays alive, so only `held` is in this one.
            val calls = listOf<() -> WeakReference<ByteArray>>(
                { WeakReference(held) },
                { WeakReference(ByteArray(1).also { halveByte(it, 0, buffer) }) },
                { WeakReference(ByteArray(1).also { halveByte(buffer, 0, it) }) },
            )
            val arrays = calls.map { it() }
            GC.collect()
            assertEquals(listOf(held, null, null), arrays.map { it.value })
        }
    }

    private fun <R> onAnotherThread(action: () -> R): R {
        val worker = Worker.start()
        try {
            return worker.execute(TransferMode.SAFE, { action }) { runCatching(it) }.result.getOrThrow()
        } finally {
            worker.requestTermination().result
        }
    }

    private fun heapBytes(): Long {
        GC.collect()
        return GC.lastGCInfo!!.memoryUsageAfter.values.sumOf { it.totalObjectsSizeBytes }
    }
}
