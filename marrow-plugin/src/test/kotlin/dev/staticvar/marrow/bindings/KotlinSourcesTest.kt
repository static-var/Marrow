package dev.staticvar.marrow.bindings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class KotlinSourcesTest {
    @Test fun withMemoryOffersOnlyFunctionsWhoseSlicesAllHaveBytes() {
        fun offered(spec: BindingSpec) = spec.memoryFunctions.map { it.kotlinName }
        assertEquals(listOf("split", "mixed", "everyScalar", "expectByte", "fromHex", "claim", "halveByte", "halveUByte"), offered(probe))
        assertEquals(listOf("expectLength", "echo"), offered(hidden))
        assertFalse("withMemory" in commonKotlin(taken))
    }
}
