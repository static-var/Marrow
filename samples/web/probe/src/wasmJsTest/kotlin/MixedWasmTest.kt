@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalWasmInterop::class)

package probe

import kotlin.test.*
import kotlin.wasm.ExperimentalWasmInterop
import kotlin.wasm.unsafe.wasmMemory

class MixedWasmTest {
    @Test fun mixedCallsNeverUseTheMemoryOfKotlin() {
        for (size in listOf(1, 1000, 70_000)) {
            val array = ByteArray(size) { 8 }
            val reads = readsOf(wasmMemory) {
                Probe.withMemory {
                    val buffer = bytes(size)
                    halveByte(array, 0, buffer)
                    halveByte(buffer, 0, array)
                }
            }
            assertEquals(0, reads)
            assertContentEquals(ByteArray(size) { 2 }, array)
        }
    }
}
