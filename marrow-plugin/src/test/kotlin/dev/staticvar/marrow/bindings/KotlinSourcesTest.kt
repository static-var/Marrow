package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import dev.staticvar.marrow.bindings.Scalar.UINT8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KotlinSourcesTest {
    @Test fun withMemoryOffersOnlyFunctionsWhoseSlicesAllHaveBytes() {
        fun offered(spec: BindingSpec) = spec.memoryFunctions.map { it.kotlinName }
        assertEquals(listOf("split", "mixed", "everyScalar", "expectByte", "fromHex", "claim", "halveByte", "halveUByte"), offered(probe))
        assertEquals(listOf("expectLength", "echo"), offered(hidden))
        assertFalse("withMemory" in commonKotlin(taken))
    }

    /** Each letter is a slice: `a` for an array of the caller, `b` for a buffer. The slices that Blood reads come first. */
    @Test fun aScopedCallTakesOneArrayOrAllThatBloodReadsOrWrites() {
        fun offered(reads: Int, writes: Int) = commonKotlin(mix(reads, writes)).lines().filter { it.startsWith("        fun all(") }
            .map { call -> call.split(", ").joinToString("") { if ("_ByteArray" in it) "a" else "b" } }.sorted()
        assertEquals(listOf("b"), offered(1, 0))
        assertEquals(listOf("ab", "ba", "bb"), offered(1, 1))
        assertEquals(listOf("ab", "ba", "bb"), offered(2, 0))
        assertEquals(listOf("abb", "baa", "bab", "bba", "bbb"), offered(1, 2))
        assertEquals(listOf("aabb", "abbb", "babb", "bbaa", "bbab", "bbba", "bbbb"), offered(2, 2))
        assertEquals(103, offered(50, 50).size)
    }

    @Test fun codeForManySlicesStaysSmallEnoughToCompile() {
        fun length(slices: Int) = mix(slices / 2, slices / 2).let { nativeKotlin(it, bridgeNames(it, "", emptySet())).length }
        assertTrue(length(64) < 5 * length(32))
    }

    private fun mix(reads: Int, writes: Int): BindingSpec {
        val slices = List(reads) { ReadSlice("read$it", UINT8) } + List(writes) { WriteSlice("write$it", UINT8) }
        return BindingSpec("mix", "mix", "Mix", listOf(BoundFunction("mix_all", "all", slices)))
    }
}
