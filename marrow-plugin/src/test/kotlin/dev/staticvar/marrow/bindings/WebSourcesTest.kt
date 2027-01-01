package dev.staticvar.marrow.bindings

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class WebSourcesTest {
    private val targets = listOf(false, true)

    @Test fun implementsTheCommonDeclarations() {
        for (spec in listOf(marrow, words, probe, names, critical, taken, hidden)) {
            val expected = commonKotlin(spec).lines().filter { it.startsWith("    fun ") }.map { it.trim() }
            assertEquals(spec.functions.size + if (spec.memoryFunctions.isEmpty()) 0 else 1, expected.size)
            for (wasmJs in targets) {
                val actual = webKotlin(spec, module(), wasmJs).lines().filter { it.startsWith("    actual fun ") }
                assertEquals(expected, actual.map { it.trim().removePrefix("actual ").removeSuffix(" {") })
            }
        }
    }

    @Test fun rejectsALibraryThatNeedsImports() {
        // Every byte is the number of the import section, and the length takes two bytes.
        val custom = section(0, ByteArray(200) { 2 })
        val types = section(1, byteArrayOf(0))
        val functions = section(3, byteArrayOf(0))
        for (wasmJs in targets) {
            webKotlin(marrow, module(custom, types, functions), wasmJs)
            for (sections in listOf(arrayOf(types, section(2, byteArrayOf(0))), arrayOf(custom, types, section(2, byteArrayOf(0)), functions))) {
                val error = assertFailsWith<IllegalArgumentException> { webKotlin(marrow, module(*sections), wasmJs) }
                assertContains(error.message!!, "The Blood library 'marrow' imports functions")
            }
        }
    }

    /** Chrome has room for about 125 memories in one tab, with all its frames and workers. */
    @Test fun reservesNoMemoryBesidesThatOfBlood() {
        for (wasmJs in targets) assertFalse("WebAssembly.Memory" in webKotlin(probe, module(), wasmJs))
    }

    /** The magic number and the version, then the sections. */
    private fun module(vararg sections: ByteArray) =
        sections.fold(byteArrayOf(0, 'a'.code.toByte(), 's'.code.toByte(), 'm'.code.toByte(), 1, 0, 0, 0), ByteArray::plus)

    private fun section(number: Int, content: ByteArray): ByteArray {
        val length = if (content.size < 128) byteArrayOf(content.size.toByte()) else byteArrayOf((content.size or 128).toByte(), (content.size shr 7).toByte())
        return byteArrayOf(number.toByte()) + length + content
    }
}
