package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadBytes
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteBytes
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

val divide = BoundFunction("marrow_divide", "divide", listOf(Value("a", INT32), Value("b", INT32)), INT32)
val grayscale = BoundFunction("marrow_grayscale", "grayscale", listOf(ReadBytes("rgb", offset = true), WriteBytes("gray")))
val marrow = BindingSpec("marrow", "dev.staticvar.marrow", "Bindings", listOf(divide, grayscale))

val tidy = BoundFunction("words_tidy", "tidy", listOf(ReadBytes("text"), WriteBytes("out")), UINT64)
val words = BindingSpec(
    "words", "words_probe", "RawWords",
    listOf(
        BoundFunction("words_count", "count", listOf(ReadBytes("text")), UINT64),
        BoundFunction("words_average", "average", listOf(ReadBytes("text")), UINT64),
        tidy,
    ),
)

val probe = BindingSpec(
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
        BoundFunction("probe_split", "split", listOf(ReadBytes("object"), WriteBytes("result"), WriteBytes("trap"))),
        BoundFunction(
            "probe_mixed", "mixed",
            listOf(
                Value("base", UINT64), ReadBytes("left", offset = true), Value("divisor", INT32),
                WriteBytes("out"), ReadBytes("right", offset = true), Value("last", INT32),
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
                Value("negate", BOOL), Value("big", INT64), ReadBytes("text"), Value("wide", UINT32), WriteBytes("out"),
                Value("tiny", INT8), Value("small", UINT8), Value("x", FLOAT), Value("low", INT16),
                Value("high", UINT16), Value("y", DOUBLE), Value("half", BOOL), Value("delta", INT32),
                Value("whole", UINT64),
            ),
            DOUBLE,
        ),
    ),
)

private fun binary(symbol: String, kotlinName: String, type: Scalar) =
    BoundFunction(symbol, kotlinName, listOf(Value("a", type), Value("b", type)), type)

fun resource(path: String) = object {}.javaClass.getResource("/$path")!!
