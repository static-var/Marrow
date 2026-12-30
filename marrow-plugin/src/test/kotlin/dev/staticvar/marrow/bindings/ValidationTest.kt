package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadBytes
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteBytes
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.UINT32
import dev.staticvar.marrow.bindings.Scalar.UINT64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

class ValidationTest {
    private val marrowHeader = resource("headers/marrow.h").readText()
    private val wordsHeader = resource("headers/words.h").readText()

    @Test fun acceptsTheEmittedHeaders() {
        generateBindings(marrow, marrowHeader)
        generateBindings(words, wordsHeader)
    }

    @Test fun rejectsDeclarationsThatDiffer() {
        val changes = listOf(
            marrow.copy(functions = listOf(divide.copy(returns = UINT64))),
            marrow.copy(functions = listOf(divide.copy(returns = UINT32))),
            marrow.copy(functions = listOf(divide.copy(returns = null))),
            marrow.copy(functions = listOf(divide.copy(parameters = divide.parameters.reversed()))),
            marrow.copy(functions = listOf(divide.copy(parameters = listOf(Value("a", INT32), Value("b", UINT64))))),
            marrow.copy(functions = listOf(divide.copy(parameters = divide.parameters.dropLast(1)))),
            marrow.copy(functions = listOf(grayscale.copy(parameters = listOf(WriteBytes("rgb"), WriteBytes("gray"))))),
            marrow.copy(functions = listOf(grayscale.copy(parameters = listOf(ReadBytes("rgb"), ReadBytes("gray"))))),
            marrow.copy(functions = listOf(divide.copy(symbol = "marrow_div"))),
            marrow.copy(functions = listOf(divide.copy(symbol = "divide"))),
            marrow.copy(library = "other"),
        )
        for (spec in changes) {
            assertFailsWith<IllegalArgumentException>(spec.toString()) { generateBindings(spec, marrowHeader) }
        }
    }

    @Test fun rejectsCallbacksAndShowsTheRealDeclaration() {
        val each = BoundFunction("words_each", "each", listOf(ReadBytes("text")))
        val error = assertFailsWith<IllegalArgumentException> {
            generateBindings(words.copy(functions = listOf(tidy, each)), wordsHeader)
        }
        assertContains(error.message!!, "blood_cfn_t visit")
    }

    @Test fun rejectsNamesThatCannotBeGenerated() {
        for (name in listOf("", "a b", "1a", "_a", "a;", "é", "\"")) {
            assertFailsWith<IllegalArgumentException>(name) { marrow.copy(library = name) }
            assertFailsWith<IllegalArgumentException>(name) { marrow.copy(kotlinPackage = "dev.$name") }
            assertFailsWith<IllegalArgumentException>(name) { marrow.copy(objectName = name) }
            assertFailsWith<IllegalArgumentException>(name) { divide.copy(symbol = name) }
            assertFailsWith<IllegalArgumentException>(name) { divide.copy(kotlinName = name) }
            assertFailsWith<IllegalArgumentException>(name) { divide.copy(parameters = listOf(Value(name, INT32))) }
        }
        assertFailsWith<IllegalArgumentException> { divide.copy(kotlinName = "fun") }
    }

    @Test fun rejectsAmbiguousSelections() {
        assertFailsWith<IllegalArgumentException> { marrow.copy(functions = emptyList()) }
        assertFailsWith<IllegalArgumentException> { marrow.copy(functions = listOf(divide, grayscale.copy(kotlinName = "divide"))) }
        assertFailsWith<IllegalArgumentException> {
            grayscale.copy(parameters = listOf(ReadBytes("rgb", offset = true), Value("rgbOffset", INT32)))
        }
    }
}
