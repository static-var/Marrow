@file:OptIn(ExperimentalWasmJsInterop::class)

package probe

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.js
import kotlin.random.Random
import kotlin.test.*

class MixedWebTest {
    @Test fun arraysOfEverySizeKeepEveryByteInItsPlace() {
        for (size in listOf(131_201, 65_537, 65_536, 65_535) + (130 downTo 0)) Probe.withMemory {
            val source = Random(size).nextBytes(size + 1)
            val halves = ByteArray(size) { (source[it + 1] / 2).toByte() }
            val buffer = bytes(size)
            val target = ByteArray(size)
            halveByte(source, 1, buffer)
            buffer.copyInto(target)
            assertContentEquals(halves, target)
            buffer.copyFrom(source.copyOfRange(1, size + 1))
            target.fill(0)
            halveByte(buffer, 0, target)
            assertContentEquals(halves, target)
        }
    }

    @Test fun arraysShareTheLimitWithTheBuffersOfAllOpenBlocks() {
        val room = 1000
        Probe.withMemory {
            val input = bytes(1)
            val out = bytes(1)
            bytes(MEMORY_LIMIT - input.size - out.size - room - 4 * BUFFER_COST)
            repeat(2) {
                Probe.withMemory {
                    halveByte(ByteArray(room), 0, out)
                    halveByte(ByteArray(room + 1), 1, out)
                    assertFailsWith<IllegalArgumentException> { halveByte(ByteArray(room + 1), 0, out) }
                    assertFailsWith<IllegalArgumentException> { split(input, ByteArray(room), ByteArray(1)) }
                    bytes(room)
                    assertFailsWith<IllegalArgumentException> { halveByte(ByteArray(1), 0, out) }
                    halveByte(input, 1, ByteArray(0))
                }
            }
        }
    }

    @Test fun theMemoryCanGrowForACopy() {
        val large = Random(1).nextBytes(3 shl 20)
        discardInstance()
        Probe.withMemory {
            val buffer = bytes(1)
            val out = bytes(1)
            val target = ByteArray(1)
            buffer[0] = -8
            halveByte(large, large.size - 1, out)
            halveByte(large, 0, out)
            assertEquals((large[0] / 2).toByte(), out[0])
            halveByte(buffer, 0, target)
            assertEquals(-4, target[0])
        }
    }

    @Test fun aCallFreesItsCopiesAndNeedsMemoryForThem() {
        watchBlood {
            Probe.withMemory {
                val input = bytes(3)
                val first = ByteArray(1) { 9 }
                val second = ByteArray(2) { 9 }
                input[2] = 4
                val calls = listOf({ split(input, first, second) }, { halveByte(second, 1, input) })
                for (call in calls) {
                    refuseNextBlock()
                    assertFailsWith<Error> { call() }
                    assertEquals(1, blocksInUse())
                }
                assertContentEquals(byteArrayOf(9, 9, 9), first + second)
                split(input, first, second)
                assertContentEquals(byteArrayOf(0, 0, 4), first + second)
                assertEquals(1, blocksInUse())
            }
            assertEquals(0, blocksInUse())
        }
    }

    @Test fun aFailedBlockFreesItsBuffersWhileTheOuterBlockStaysOpen() {
        val failure = Exception()
        watchBlood {
            Probe.withMemory {
                val out = bytes(1)
                val caught = assertFails {
                    Probe.withMemory {
                        bytes(1)
                        halveByte(byteArrayOf(8), 0, out)
                        assertEquals(2, blocksInUse())
                        throw failure
                    }
                }
                assertSame(failure, caught)
                assertEquals(1, blocksInUse())
                assertEquals(4, out[0])
            }
        }
    }

    @Test fun aFullStackLosesNoBlockAndNoByte() {
        val source = Random(2).nextBytes(1000)
        val halves = ByteArray(source.size) { (source[it] / 2).toByte() }
        val target = ByteArray(source.size)
        var wrong = 0
        fun halve() {
            target.fill(0)
            Probe.withMemory {
                val buffer = bytes(source.size)
                halveByte(source, 0, buffer)
                buffer.copyFrom(source)
                halveByte(buffer, 0, target)
            }
            if (!target.contentEquals(halves)) wrong++
        }
        watchBlood {
            assertNotEquals(0, failuresUntilItWorks(::halve))
            assertEquals(0, wrong)
            assertEquals(0, blocksInUse())
        }
    }
}

private fun failuresUntilItWorks(action: () -> Unit): Int = js("""{
    action();
    let failures = 0;
    let works = false;
    const fill = () => {
        try { fill() } catch (error) {}
        if (!works) try { action(); works = true } catch (error) { failures++ }
    };
    fill();
    if (!works) throw new Error('Every call failed');
    return failures;
}""")

private fun discardInstance() {
    assertFailsWith<ArithmeticException> { Probe.shadow(6, 0) }
}

private fun watchBlood(action: () -> Unit) {
    val stop = watchInstances()
    discardInstance()
    try {
        action()
    } finally {
        stop()
        discardInstance()
    }
}

private fun watchInstances(): () -> Unit = js("""{
    const { Instance } = WebAssembly;
    WebAssembly.Instance = function (module, imports) {
        const { exports } = new Instance(module, imports);
        if (!exports.blood_alloc) return { exports };
        const blocks = new Map();
        const watched = globalThis.watchedBlood = { blocks, refuses: false };
        const blood_alloc = (size, alignment) => {
            if (watched.refuses) return watched.refuses = false, 0;
            const pointer = exports.blood_alloc(size, alignment);
            blocks.set(pointer, size);
            return pointer;
        };
        const blood_free = (pointer, size) => {
            if (pointer !== 0 && blocks.get(pointer) !== size) throw new Error('There is no such block');
            blocks.delete(pointer);
            exports.blood_free(pointer, size);
        };
        return { exports: { ...exports, blood_alloc, blood_free } };
    };
    return () => { WebAssembly.Instance = Instance };
}""")

private fun blocksInUse(): Int = js("globalThis.watchedBlood.blocks.size")

private fun refuseNextBlock(): Unit = js("{ globalThis.watchedBlood.refuses = true }")
