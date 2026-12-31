package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import dev.staticvar.marrow.bindings.Scalar.BOOL
import dev.staticvar.marrow.bindings.Scalar.DOUBLE
import dev.staticvar.marrow.bindings.Scalar.FLOAT
import dev.staticvar.marrow.bindings.Scalar.INT16
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.INT64
import dev.staticvar.marrow.bindings.Scalar.INT8
import dev.staticvar.marrow.bindings.Scalar.UINT16
import dev.staticvar.marrow.bindings.Scalar.UINT32
import dev.staticvar.marrow.bindings.Scalar.UINT64
import dev.staticvar.marrow.bindings.Scalar.UINT8

internal val divide = BoundFunction("marrow_divide", "divide", listOf(Value("a", INT32), Value("b", INT32)), INT32)
internal val grayscale = BoundFunction("marrow_grayscale", "grayscale", listOf(ReadSlice("rgb", UINT8, offset = true), WriteSlice("gray", UINT8)))
internal val marrow = BindingSpec("marrow", "dev.staticvar.marrow", "Bindings", listOf(divide, grayscale))

internal val tidy = BoundFunction("words_tidy", "tidy", listOf(ReadSlice("text", UINT8), WriteSlice("out", UINT8)), UINT64)
internal val words = BindingSpec(
    "words", "words_probe", "RawWords",
    listOf(
        BoundFunction("words_count", "count", listOf(ReadSlice("text", UINT8)), UINT64),
        BoundFunction("words_average", "average", listOf(ReadSlice("text", UINT8)), UINT64),
        tidy,
    ),
)

internal val probe = BindingSpec(
    "probe", "probe", "Probe",
    listOf(
        BoundFunction("probe_largest", "largest", emptyList(), UINT64),
        BoundFunction(
            "probe_names", "names",
            listOf(Value("object", UINT64), Value("register_", INT32), Value("env", INT32), Value("result", INT32)),
            UINT64,
        ),
        BoundFunction(
            "probe_shadow", "shadow",
            listOf(Value("probe_shadow", INT32), Value("probe_rt_last_trap_code", INT32)),
            INT32,
        ),
        BoundFunction("probe_other", "probe_bridge__packed_shadow", listOf(Value("a", INT32), Value("b", INT32)), UINT64),
        BoundFunction("probe_split", "split", listOf(ReadSlice("object", UINT8), WriteSlice("result", UINT8), WriteSlice("trap", UINT8))),
        BoundFunction(
            "probe_mixed", "mixed",
            listOf(
                Value("base", UINT64), ReadSlice("left", UINT8, offset = true), Value("divisor", INT32),
                WriteSlice("out", UINT8), ReadSlice("right", UINT8, offset = true), Value("last", INT32),
            ),
            UINT64,
        ),
        binary("probe_divide_i8", "divideByte", INT8),
        binary("probe_divide_i16", "divideShort", INT16),
        binary("probe_divide_i64", "divideLong", INT64),
        binary("probe_divide_u8", "divideUByte", UINT8),
        binary("probe_divide_u16", "divideUShort", UINT16),
        binary("probe_divide_u32", "divideUInt", UINT32),
        binary("probe_divide_f32", "divideFloat", FLOAT),
        binary("probe_divide_f64", "divideDouble", DOUBLE),
        binary("probe_and_not", "andNot", BOOL),
        BoundFunction(
            "probe_every_scalar", "everyScalar",
            listOf(
                Value("negate", BOOL), Value("big", INT64), ReadSlice("text", UINT8), Value("wide", UINT32), WriteSlice("out", UINT8),
                Value("tiny", INT8), Value("small", UINT8), Value("x", FLOAT), Value("low", INT16),
                Value("high", UINT16), Value("y", DOUBLE), Value("half", BOOL), Value("delta", INT32),
                Value("whole", UINT64),
            ),
            DOUBLE,
        ),
        BoundFunction(
            "probe_accumulate", "accumulate",
            listOf(
                ReadSlice("samples", INT16, offset = true), ReadSlice("weights", DOUBLE), Value("gain", FLOAT),
                WriteSlice("totals", INT64), WriteSlice("levels", FLOAT),
            ),
            UINT64,
        ),
        BoundFunction("probe_last", "last", listOf(ReadSlice("values", INT16, offset = true), WriteSlice("out", INT16)), INT16),
        BoundFunction(
            "probe_select", "select",
            listOf(ReadSlice("values", INT32), ReadSlice("mask", UINT32), WriteSlice("out", UINT32)),
        ),
        BoundFunction(
            "probe_expect_byte", "expectByte",
            listOf(Value("index", UINT64), ReadSlice("object", UINT8), Value("expected", UINT8)),
            text = TextOverload.INPUT,
        ),
        BoundFunction("probe_from_hex", "fromHex", listOf(ReadSlice("object", UINT8), WriteSlice("out", UINT8)), UINT64, TextOverload.TRANSFORM),
        BoundFunction("probe_claim", "claim", listOf(ReadSlice("digits", UINT8), WriteSlice("out", UINT8)), UINT64, TextOverload.TRANSFORM),
        halve("probe_halve_i8", "halveByte", INT8),
        halve("probe_halve_i16", "halveShort", INT16),
        halve("probe_halve_i32", "halveInt", INT32),
        halve("probe_halve_i64", "halveLong", INT64),
        halve("probe_halve_u8", "halveUByte", UINT8),
        halve("probe_halve_u16", "halveUShort", UINT16),
        halve("probe_halve_u32", "halveUInt", UINT32),
        halve("probe_halve_u64", "halveULong", UINT64),
        halve("probe_halve_f32", "halveFloat", FLOAT),
        halve("probe_halve_f64", "halveDouble", DOUBLE),
    ),
)

/** Names that also occur in the generated Kotlin code. */
internal val names = BindingSpec(
    "names", "names", "String",
    listOf(
        BoundFunction("names_copy", "copy", listOf(ReadSlice("kotlin", UINT8), WriteSlice("out", UINT8)), UINT64, TextOverload.TRANSFORM),
        BoundFunction("names_negate", "ByteArray", listOf(Value("value", INT32)), INT32),
        BoundFunction("names_expect_first", "equals", listOf(ReadSlice("text", UINT8), Value("expected", UINT8)), text = TextOverload.INPUT),
    ),
)

/** One call of `mix` with 8, 8 and 8 elements has exactly the largest size for critical arrays. */
internal val critical = BindingSpec(
    "critical", "critical", "Critical",
    listOf(
        BoundFunction(
            "critical_mix", "mix",
            listOf(ReadSlice("left", INT16, offset = true), ReadSlice("right", INT16), Value("divisor", INT32), WriteSlice("out", INT32)),
            INT64,
            jvmCriticalMaxBytes = 64,
        ),
        BoundFunction("critical_fill", "fill", listOf(WriteSlice("out", UINT8), Value("value", UINT8)), jvmCriticalMaxBytes = Int.MAX_VALUE),
    ),
)

/** The header takes names that the generated C code would use. The Kotlin names differ only in the part that marks a packed call. */
internal val taken = BindingSpec(
    "taken", "taken", "Taken",
    listOf(
        BoundFunction("taken_quotient", "divide", listOf(Value("a", INT32), Value("b", INT32)), INT32),
        BoundFunction("taken_remainder", "packed_divide", listOf(Value("a", UINT64), Value("b", UINT64)), UINT64),
    ),
)

/** The Blood headers of these libraries have the names of system headers. */
internal val stdio = divider("stdio")
internal val string = divider("string")

/** The binding object has the name of a type in its own signatures. */
internal val hidden = BindingSpec(
    "hidden", "hidden", "ULong",
    listOf(
        BoundFunction("hidden_largest", "largest", emptyList(), UINT64),
        BoundFunction(
            "hidden_sum", "sum",
            listOf(
                Value("a", INT8), Value("b", INT16), Value("c", INT32), Value("d", INT64),
                Value("e", UINT8), Value("f", UINT16), Value("g", UINT32), Value("h", UINT64),
                Value("x", FLOAT), Value("y", DOUBLE), Value("negate", BOOL),
            ),
            DOUBLE,
        ),
        BoundFunction("hidden_bridge__packed_halve", "halve", listOf(Value("value", FLOAT)), FLOAT),
        BoundFunction(
            "hidden_gather", "gather",
            listOf(
                ReadSlice("bytes", UINT8, offset = true), ReadSlice("shorts", INT16), ReadSlice("ints", INT32),
                ReadSlice("longs", INT64), ReadSlice("floats", FLOAT), WriteSlice("doubles", DOUBLE),
            ),
        ),
        BoundFunction(
            "hidden_expect_length", "expectLength",
            listOf(ReadSlice("text", UINT8), Value("length", UINT64)),
            text = TextOverload.INPUT,
        ),
        BoundFunction("hidden_echo", "echo", listOf(ReadSlice("text", UINT8), WriteSlice("out", UINT8)), UINT64, TextOverload.TRANSFORM),
    ),
)

/** Asks for this spec without the types, which [resolve] must find in the header. */
internal fun BindingSpec.request(excluded: Set<String>) = BindingRequest(
    library, kotlinPackage, objectName,
    functions.associate { function ->
        function.symbol to ExportSettings(
            function.kotlinName,
            function.text,
            function.parameters.filter { it.hasOffset }.map { it.name }.toSet(),
            function.jvmCriticalMaxBytes,
        )
    },
    excluded,
)

private fun divider(library: String) =
    BindingSpec(library, library, "Divider", listOf(binary("${library}_divide", "divide", INT32)))

private fun binary(symbol: String, kotlinName: String, type: Scalar) =
    BoundFunction(symbol, kotlinName, listOf(Value("a", type), Value("b", type)), type)

private fun halve(symbol: String, kotlinName: String, element: Scalar) =
    BoundFunction(symbol, kotlinName, listOf(ReadSlice("values", element, offset = true), WriteSlice("out", element)))

fun resource(path: String) = object {}.javaClass.getResource("/$path")!!
