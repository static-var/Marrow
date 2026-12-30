package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import dev.staticvar.marrow.bindings.Scalar.BOOL
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.INT8
import dev.staticvar.marrow.bindings.Scalar.UINT32
import dev.staticvar.marrow.bindings.Scalar.UINT64
import dev.staticvar.marrow.bindings.Scalar.UINT8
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
            marrow.copy(functions = listOf(grayscale.copy(parameters = listOf(WriteSlice("rgb", UINT8), WriteSlice("gray", UINT8))))),
            marrow.copy(functions = listOf(grayscale.copy(parameters = listOf(ReadSlice("rgb", UINT8), ReadSlice("gray", UINT8))))),
            marrow.copy(functions = listOf(divide.copy(symbol = "marrow_div"))),
            marrow.copy(functions = listOf(divide.copy(symbol = "divide"))),
            marrow.copy(library = "other"),
        )
        for (spec in changes) {
            assertFailsWith<IllegalArgumentException>(spec.toString()) { generateBindings(spec, marrowHeader) }
        }
    }

    @Test fun rejectsSliceElementsThatDiffer() {
        val header = """
            extern void probe_halve_i32(const int32_t *values_ptr, size_t values_len, int32_t *out_ptr, size_t out_len);
            extern int32_t probe_rt_last_trap_code(void);
            extern const char *probe_rt_last_trap_msg(void);
        """.trimIndent()
        fun bind(values: Scalar, out: Scalar) {
            val halve = BoundFunction("probe_halve_i32", "halve", listOf(ReadSlice("values", values), WriteSlice("out", out)))
            generateBindings(probe.copy(functions = listOf(halve)), header)
        }
        bind(INT32, INT32)
        for (other in Scalar.entries - INT32 - BOOL) {
            assertFailsWith<IllegalArgumentException>("$other") { bind(other, INT32) }
            assertFailsWith<IllegalArgumentException>("$other") { bind(INT32, other) }
        }
    }

    @Test fun rejectsBooleanSlices() {
        for (slice in listOf(ReadSlice("flags", BOOL), WriteSlice("flags", BOOL))) {
            val error = assertFailsWith<IllegalArgumentException> { BoundFunction("probe_flags", "flags", listOf(slice)) }
            assertContains(error.message!!, "Slice 'flags' in 'probe_flags' cannot have BOOL elements")
        }
    }

    @Test fun rejectsTextOverloadsForOtherShapes() {
        fun bind(text: TextOverload, vararg parameters: Parameter, returns: Scalar? = UINT64) =
            BoundFunction("probe_text", "text", parameters.toList(), returns, text)

        val input = ReadSlice("text", UINT8)
        val out = WriteSlice("out", UINT8)
        bind(TextOverload.INPUT, input, returns = null)
        bind(TextOverload.INPUT, Value("a", INT32), input, Value("b", BOOL))
        bind(TextOverload.TRANSFORM, input, out)

        val others = listOf(ReadSlice("text", UINT8, offset = true), ReadSlice("text", INT8), WriteSlice("text", UINT8), Value("text", UINT8))
        for (other in others) {
            assertFailsWith<IllegalArgumentException>("$other") { bind(TextOverload.INPUT, other) }
            assertFailsWith<IllegalArgumentException>("$other") { bind(TextOverload.TRANSFORM, other, out) }
        }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.INPUT) }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.INPUT, input, ReadSlice("key", UINT8)) }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.INPUT, input, out) }

        assertFailsWith<IllegalArgumentException> { bind(TextOverload.TRANSFORM, input) }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.TRANSFORM, out, input) }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.TRANSFORM, input, ReadSlice("out", UINT8)) }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.TRANSFORM, input, WriteSlice("out", INT8)) }
        assertFailsWith<IllegalArgumentException> { bind(TextOverload.TRANSFORM, input, out, Value("limit", INT32)) }
        for (returns in Scalar.entries - UINT64 + null) {
            assertFailsWith<IllegalArgumentException>("$returns") { bind(TextOverload.TRANSFORM, input, out, returns = returns) }
        }
    }

    @Test fun rejectsATextOverloadThatAnyEqualsHides() {
        fun bind(text: TextOverload?, vararg parameters: Parameter) =
            BoundFunction("probe_equals", "equals", parameters.toList(), UINT64, text)

        val input = ReadSlice("text", UINT8)
        val out = WriteSlice("out", UINT8)
        for (hidden in listOf({ bind(TextOverload.INPUT, input) }, { bind(TextOverload.TRANSFORM, input, out) })) {
            assertContains(assertFailsWith<IllegalArgumentException> { hidden() }.message!!, "Choose another Kotlin name")
        }
        bind(TextOverload.INPUT, input, Value("seed", INT32))
        bind(null, input)
        bind(null, input, out)
    }

    @Test fun rejectsCallbacksAndShowsTheRealDeclaration() {
        val each = BoundFunction("words_each", "each", listOf(ReadSlice("text", UINT8)))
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
            grayscale.copy(parameters = listOf(ReadSlice("rgb", UINT8, offset = true), Value("rgbOffset", INT32)))
        }
    }
}
