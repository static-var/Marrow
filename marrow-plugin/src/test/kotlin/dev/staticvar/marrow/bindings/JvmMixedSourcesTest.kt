package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.INT64
import dev.staticvar.marrow.bindings.Scalar.UINT8
import java.lang.invoke.MethodType
import kotlin.test.Test
import kotlin.test.assertTrue

class JvmMixedSourcesTest {
    private val jvmTypes = mapOf(
        "_Int" to Int::class.java, "_Long" to Long::class.java, "_LongArray" to LongArray::class.java,
        "_ByteArray" to ByteArray::class.java, "_ByteArray?" to ByteArray::class.java,
    )

    /** Kotlin compiles a method with too many parameters, but the JVM then rejects its class and every scoped call of the library. */
    @Test fun nativeMethodsOfWideExportsFitInAJvmClass() {
        for (slices in listOf(50, 51, 84, 85, 120)) for (scalars in listOf(emptyList(), listOf(INT32), listOf(INT64, INT64))) {
            val parameters = List(slices) { ReadSlice("slice$it", UINT8) } + scalars.mapIndexed { i, type -> Value("value$i", type) }
            val kotlin = jniKotlin(BindingSpec("wide", "wide", "Wide", listOf(BoundFunction("wide_read", "read", parameters))))
            val methods = Regex("external fun \\w*read\\((.*)\\)").findAll(kotlin).map { it.groupValues[1].split(", ") }.toList()
            assertTrue(methods.size >= 2)
            for (method in methods) {
                // This throws if the receiver and the arguments need more than 255 slots.
                MethodType.methodType(Void.TYPE, listOf(Any::class.java) + method.map { jvmTypes.getValue(it.substringAfter(": ")) })
            }
        }
    }
}
