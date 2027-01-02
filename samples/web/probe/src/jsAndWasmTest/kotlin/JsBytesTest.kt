@file:OptIn(ExperimentalWasmJsInterop::class)

package probe

import kotlin.test.*

class JsBytesTest {
    private val types = listOf("Uint8Array", "Uint8ClampedArray")

    @Test fun copiesTheWholeArrayAndNothingAroundIt() {
        for (type in types) Probe.withMemory {
            val source = newArray(type, 300)
            for (i in 0..<300) source[i] = i - 3
            val buffer = bytes(258)
            buffer[256] = 77
            buffer.copyFromJsBytes(source.part(3, 259))
            val copied = List(256) { it } + 77 + 0
            assertEquals(copied, List(258) { buffer[it].toUByte().toInt() })

            val destination = newArray(type, 300)
            for (i in 0..<300) destination[i] = 55
            buffer.copyIntoJsBytes(destination.part(5, 265))
            assertEquals(List(5) { 55 } + copied + List(37) { 55 }, List(300) { destination[it] })
        }
    }

    @Test fun copiesAfterTheMemoryOfBloodGrows() {
        resetToSmallMemory()
        Probe.withMemory {
            val buffer = bytes(1)
            val array = newArray("Uint8Array", 1)
            for (value in 1..2) {
                array[0] = value
                buffer.copyFromJsBytes(array)
                array[0] = 0
                buffer.copyIntoJsBytes(array)
                assertEquals(value, array[0])
                bytes(40 shl 20)
            }
        }
    }

    @Test fun anArrayCanBeLongerThanTheLargestInt() {
        val array = longArrayOrNull() ?: return
        Probe.withMemory {
            val buffer = bytes(1)
            buffer[0] = 7
            assertFailsWith<IndexOutOfBoundsException> { buffer.copyFromJsBytes(array) }
            buffer.copyIntoJsBytes(array)
            assertEquals(7, array[0])
        }
    }

    @Test fun refusesArraysOfTheWrongSizeAndChangesNothing() {
        for (type in types) Probe.withMemory {
            val buffer = bytes(3)
            buffer[0] = 7
            val short = newArray(type, 2)
            val long = newArray(type, 4)
            assertFailsWith<IndexOutOfBoundsException> { buffer.copyFromJsBytes(long) }
            assertFailsWith<IndexOutOfBoundsException> { buffer.copyIntoJsBytes(short) }
            assertEquals(7, buffer[0])
            assertEquals(0, short[0])
            buffer.copyIntoJsBytes(long)
            assertEquals(7, long[0])

            val empty = newArray(type, 0)
            assertFailsWith<IndexOutOfBoundsException> { buffer.copyIntoJsBytes(empty) }
            buffer.copyFromJsBytes(empty)
            bytes(0).copyFromJsBytes(empty)
            bytes(0).copyIntoJsBytes(empty)
            assertEquals(7, buffer[0])
        }
    }

    @Test fun refusesEverythingButTheBytesOfAnOrdinaryBuffer() {
        fun detached(array: String) = "(() => { const array = $array; array.buffer.transfer(); return array })()"
        val refused = listOf(
            "new Int8Array(0)", "new Uint16Array(0)", "new DataView(new ArrayBuffer(0))", "new ArrayBuffer(0)", "[]",
            "new Proxy(new Uint8Array(0), {})", "Object.create(Uint8Array.prototype)",
            "Object.setPrototypeOf(new Float32Array(0), Uint8Array.prototype)",
        ) + types.flatMap { type ->
            listOf(
                detached("new $type(0)"), detached("new $type(4)"), detached("new $type(4).subarray(4)"),
                "new $type(new ArrayBuffer(0, { maxByteLength: 8 }))",
                "new $type(new WebAssembly.Memory({ initial: 0, maximum: 1, shared: true }).buffer)",
            )
        }
        Probe.withMemory {
            val buffer = bytes(0)
            for (code in refused) {
                val array = evaluate(code)
                assertFailsWith<IllegalArgumentException>(code) { buffer.copyFromJsBytes(array) }
                assertFailsWith<IllegalArgumentException>(code) { buffer.copyIntoJsBytes(array) }
            }
            for (type in types) buffer.copyFromJsBytes(newArray(type, 0))
        }
    }

    @Test fun refusesTheMemoryOfBlood() {
        resetToSmallMemory()
        val memory = memoryOfNewInstance { Probe.shadow(6, 2) }
        Probe.withMemory {
            repeat(2) {
                for (type in types) for (size in 0..1) {
                    val buffer = bytes(size)
                    val array = newArray(type, memory, size)
                    assertFailsWith<IllegalArgumentException> { buffer.copyFromJsBytes(array) }
                    assertFailsWith<IllegalArgumentException> { buffer.copyIntoJsBytes(array) }
                }
                bytes(40 shl 20) // The memory grows, so it has a new buffer.
            }
        }
    }

    @Test fun aClosedScopeRefusesEveryArray() {
        fun Probe.Bytes.assertClosed() {
            for (array in listOf(newArray("Uint8Array", 1), evaluate("[]"))) {
                assertFailsWith<IllegalStateException> { copyFromJsBytes(array) }
                assertFailsWith<IllegalStateException> { copyIntoJsBytes(array) }
            }
        }
        Probe.withMemory { bytes(1) }.assertClosed()
        Probe.withMemory { bytes(0) }.assertClosed()
        Probe.withMemory {
            val buffer = bytes(1)
            assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
            buffer.assertClosed()
        }
    }

    @Test fun neverUsesTheMembersOfTheArray() {
        for (type in types) Probe.withMemory {
            val array = newArray(type, 2)
            array[1] = 200
            val buffer = bytes(2)
            val uses = usesOfInheritedMembers(array) {
                buffer.copyFromJsBytes(array)
                buffer[0] = -1
                buffer.copyIntoJsBytes(array)
            }
            assertEquals(0, uses)
            assertEquals(listOf(255, 200), List(2) { array[it] })
        }
    }

    @Test fun aFullStackLeavesTheScopeOpen() {
        Probe.withMemory {
            val array = newArray("Uint8Array", 1)
            array[0] = 200
            val buffer = bytes(1)
            val failures = failuresWithLittleStack {
                buffer.copyFromJsBytes(array)
                buffer.copyIntoJsBytes(array)
            }
            assertTrue(failures in 1..<ATTEMPTS, "$failures of $ATTEMPTS attempts failed")
            assertEquals(-56, buffer[0])
        }
    }
}

private fun evaluate(code: String): JsAny = js("globalThis.eval(code)")

private fun newArray(type: String, size: Int): JsAny = js("new globalThis[type](size)")

private fun newArray(type: String, memory: JsAny, size: Int): JsAny = js("new globalThis[type](memory.buffer, 0, size)")

private fun longArrayOrNull(): JsAny? =
    js("""{
        try { return new Uint8Array(0x80000000) } catch (error) {
            if (error instanceof RangeError) return null;
            throw error;
        }
    }""")

private fun resetToSmallMemory() {
    assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
}

private fun memoryOfNewInstance(start: () -> Unit): JsAny =
    js("""{
        const { Instance } = WebAssembly;
        let memory;
        WebAssembly.Instance = function (module) {
            const instance = new Instance(module);
            memory = instance.exports.memory;
            return instance;
        };
        try { start() } finally { WebAssembly.Instance = Instance }
        return memory;
    }""")

private operator fun JsAny.get(index: Int): Int = at(this, index)

private operator fun JsAny.set(index: Int, value: Int) = put(this, index, value)

private fun JsAny.part(start: Int, end: Int): JsAny = part(this, start, end)

private fun at(array: JsAny, index: Int): Int = js("array[index]")

private fun put(array: JsAny, index: Int, value: Int) {
    js("array[index] = value")
}

private fun part(array: JsAny, start: Int, end: Int): JsAny = js("array.subarray(start, end)")

private fun usesOfInheritedMembers(array: JsAny, action: () -> Unit): Int =
    js("""{
        let uses = 0;
        const spy = new Proxy({}, {
            get() { uses++ },
            has() { uses++; return false },
            getPrototypeOf() { uses++; return null },
            getOwnPropertyDescriptor() { uses++ },
        });
        const objects = [array, array.buffer];
        const prototypes = objects.map(Object.getPrototypeOf);
        objects.forEach((object) => Object.setPrototypeOf(object, spy));
        try { action() } finally { objects.forEach((object, i) => Object.setPrototypeOf(object, prototypes[i])) }
        return uses;
    }""")
