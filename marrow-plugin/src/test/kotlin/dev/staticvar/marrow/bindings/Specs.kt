package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadBytes
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteBytes
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.UINT64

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
    ),
)

fun resource(path: String) = object {}.javaClass.getResource("/$path")!!
