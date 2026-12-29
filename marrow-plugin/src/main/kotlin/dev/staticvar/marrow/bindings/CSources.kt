package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadBytes
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteBytes

internal val BindingSpec.trapCode get() = "${runtimePrefix}_last_trap_code"
internal val BindingSpec.trapCodeDeclaration get() = "extern int32_t $trapCode(void);"

/** The declaration as Blood emits it. */
internal val BoundFunction.declaration: String
    get() {
        val arguments = parameters.joinToString {
            when (it) {
                is Value -> "${it.type.c} ${it.name}"
                is ReadBytes -> "const uint8_t *${it.name}_ptr, size_t ${it.name}_len"
                is WriteBytes -> "uint8_t *${it.name}_ptr, size_t ${it.name}_len"
            }
        }
        return "extern ${returns?.c ?: "void"} $symbol(${arguments.ifEmpty { "void" }});"
    }

/**
 * Wraps each function so that it returns the trap code, read before anything else can run on the thread.
 * Repeating the declarations makes the C compiler reject a target whose header has different types.
 * Local names start with an underscore, which a symbol in a spec cannot.
 */
internal fun bridgeHeader(spec: BindingSpec) = buildString {
    appendLine("#pragma once")
    appendLine("#include \"${spec.bloodHeader}\"")
    appendLine()
    spec.functions.forEach { appendLine(it.declaration) }
    appendLine(spec.trapCodeDeclaration)
    for (function in spec.functions) {
        val parameters = function.parameters.mapIndexed { i, parameter ->
            when (parameter) {
                is Value -> "${parameter.type.c} _arg$i"
                is ReadBytes -> "const int8_t *_arg${i}_ptr, size_t _arg${i}_len"
                is WriteBytes -> "int8_t *_arg${i}_ptr, size_t _arg${i}_len"
            }
        } + listOfNotNull(function.returns?.let { "${it.c} *_result" })
        val arguments = function.parameters.withIndex().joinToString { (i, parameter) ->
            when (parameter) {
                is Value -> "_arg$i"
                is ReadBytes -> "(const uint8_t *)_arg${i}_ptr, _arg${i}_len"
                is WriteBytes -> "(uint8_t *)_arg${i}_ptr, _arg${i}_len"
            }
        }
        val assignment = if (function.returns == null) "" else "*_result = "
        appendLine()
        appendLine("static inline int32_t ${spec.bridgePrefix}_${function.kotlinName}(")
        appendLine("    ${parameters.joinToString().ifEmpty { "void" }}")
        appendLine(") {")
        appendLine("    $assignment${function.symbol}($arguments);")
        appendLine("    return ${spec.trapCode}();")
        appendLine("}")
    }
}

internal fun cinteropDefinition(spec: BindingSpec) = """
    package = ${spec.cinteropPackage}
    headers = ${spec.bridgePrefix}.h
    headerFilter = ${spec.bridgePrefix}.h
    staticLibraries = ${spec.staticLibrary}
""".trimIndent() + "\n"

internal fun jniSource(spec: BindingSpec) = buildString {
    appendLine("#include <jni.h>")
    appendLine("#include \"${spec.bridgePrefix}.h\"")
    appendLine()
    appendLine("static void throw_new(JNIEnv *env, const char *type, const char *message) {")
    appendLine("    if ((*env)->ExceptionCheck(env)) return;")
    appendLine("    jclass error = (*env)->FindClass(env, type);")
    appendLine("    if (error) (*env)->ThrowNew(env, error, message);")
    appendLine("}")
    for (function in spec.functions) {
        appendLine()
        appendJniFunction(spec, function)
    }
}

/** C names use the argument index because a parameter may have a name that this function already uses. */
private fun StringBuilder.appendJniFunction(spec: BindingSpec, function: BoundFunction) {
    val parameters = function.parameters.withIndex().toList()
    val slices = parameters.filter { it.value !is Value }
    val leave = if (function.returns == null) "return;" else "return 0;"

    fun reject(condition: String, type: String, message: String) {
        appendLine("    if ($condition) {")
        appendLine("        throw_new(env, \"java/lang/$type\", \"$message\");")
        appendLine("        $leave")
        appendLine("    }")
    }

    val signature = listOf("JNIEnv *env", "jobject self") + parameters.flatMap { (i, parameter) ->
        when (parameter) {
            is Value -> listOf("${parameter.type.jni} arg$i")
            else -> listOfNotNull("jbyteArray arg$i", "jint arg${i}_offset".takeIf { parameter.hasOffset })
        }
    }
    val symbol = listOf(spec.kotlinPackage, spec.objectName, function.kotlinName)
        .joinToString("_") { it.replace("_", "_1").replace('.', '_') }
    appendLine("JNIEXPORT ${function.returns?.jni ?: "void"} JNICALL Java_$symbol(")
    appendLine("    ${signature.joinToString()}")
    appendLine(") {")

    for ((i, parameter) in slices) reject("!arg$i", "NullPointerException", parameter.name)
    for ((a, b) in function.exclusivePairs) {
        reject("(*env)->IsSameObject(env, arg$a, arg$b)", "IllegalArgumentException", function.aliasMessage(a, b))
    }
    for ((i, parameter) in slices) {
        appendLine("    jsize arg${i}_size = (*env)->GetArrayLength(env, arg$i);")
        if (parameter.hasOffset) {
            reject("arg${i}_offset < 0 || arg${i}_offset > arg${i}_size", "IllegalArgumentException", parameter.offsetMessage)
        }
    }

    // Open each array only if the previous one opened, so the last pointer tells whether all of them did.
    for ((position, slice) in slices.withIndex()) {
        val open = "(*env)->GetByteArrayElements(env, arg${slice.index}, NULL)"
        val previous = slices.getOrNull(position - 1)
        appendLine("    jbyte *arg${slice.index}_bytes = ${if (previous == null) open else "arg${previous.index}_bytes ? $open : NULL"};")
    }
    // Releasing an array invalidates its pointer, so keep the outcome in a flag.
    slices.lastOrNull()?.let { appendLine("    int all_open = arg${it.index}_bytes != NULL;") }
    val arguments = parameters.map { (i, parameter) ->
        when {
            parameter is Value -> "(${parameter.type.c})arg$i"
            parameter.hasOffset -> "arg${i}_bytes + arg${i}_offset, (size_t)(arg${i}_size - arg${i}_offset)"
            else -> "arg${i}_bytes, (size_t)arg${i}_size"
        }
    } + listOfNotNull(function.returns?.let { "&result" })
    function.returns?.let { appendLine("    ${it.c} result = 0;") }
    appendLine("    int32_t trap = 0;")
    appendLine("    ${if (slices.isEmpty()) "" else "if (all_open) "}trap = ${spec.bridgePrefix}_${function.kotlinName}(${arguments.joinToString()});")
    for ((i, parameter) in slices.reversed()) {
        val mode = if (parameter is WriteBytes) "0" else "JNI_ABORT"
        appendLine("    if (arg${i}_bytes) (*env)->ReleaseByteArrayElements(env, arg$i, arg${i}_bytes, $mode);")
    }
    if (slices.isNotEmpty()) {
        appendLine("    if (!all_open) throw_new(env, \"java/lang/OutOfMemoryError\", \"Cannot access byte array\");")
    }
    appendLine("    if (trap) throw_new(env, \"java/lang/ArithmeticException\", \"$TRAP_MESSAGE\");")
    function.returns?.let { appendLine("    return (${it.jni})result;") }
    appendLine("}")
}
