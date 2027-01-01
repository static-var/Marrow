@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalWasmInterop::class)

package probe

import kotlin.js.js
import kotlin.random.Random
import kotlin.test.*
import kotlin.wasm.ExperimentalWasmInterop
import kotlin.wasm.unsafe.wasmMemory

class WasmCopyTest {
    @Test fun everySizeKeepsEveryByteInItsPlace() {
        for (size in 0..300) Probe.withMemory {
            val source = Random(size).nextBytes(size)
            val buffer = bytes(size + 1)
            buffer[size] = 77
            buffer.copyFrom(source)
            assertContentEquals(source + 77, ByteArray(size + 1) { buffer[it] })
            val target = ByteArray(size + 9) { 55 }
            buffer.copyInto(target)
            assertContentEquals(source + 77 + ByteArray(8) { 55 }, target)
        }
    }

    @Test fun copiesNeverUseTheMemoryOfKotlin() {
        val source = Random(1).nextBytes(1000)
        val target = ByteArray(source.size)
        assertNotEquals(0, readsOf(wasmMemory) { Probe.halveByte(source, 0, target) })
        Probe.withMemory {
            val buffer = bytes(source.size)
            val reads = readsOf(wasmMemory) {
                val failures = failuresWithLittleStack {
                    buffer.copyFrom(source)
                    buffer.copyInto(target)
                }
                assertTrue(failures in 1..<ATTEMPTS, "$failures of $ATTEMPTS attempts failed")
            }
            assertEquals(0, reads)
        }
        assertContentEquals(source, target)
    }
}

/** Kotlin and JavaScript can exchange data in [memory] only if JavaScript reads its buffer. */
private fun readsOf(memory: JsAny, action: () -> Unit): Int =
    js("""{
        const { get } = Object.getOwnPropertyDescriptor(WebAssembly.Memory.prototype, 'buffer');
        let reads = 0;
        Object.defineProperty(memory, 'buffer', { configurable: true, get() { reads++; return get.call(memory) } });
        try { action() } finally { delete memory.buffer }
        return reads;
    }""")
