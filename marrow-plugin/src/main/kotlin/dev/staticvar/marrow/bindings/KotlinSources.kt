package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Value

internal fun commonKotlin(spec: BindingSpec) = buildString {
    appendFileHeader(spec)
    appendLine("internal expect object ${spec.objectName} {")
    spec.functions.forEach { appendLine("    ${it.kotlinSignature}") }
    appendLine("}")
}

internal fun jniKotlin(spec: BindingSpec) = buildString {
    appendFileHeader(spec)
    appendLine("internal actual object ${spec.objectName} {")
    appendLine("    init {")
    appendLine("        System.loadLibrary(\"${spec.bloodLibrary}\")")
    appendLine("        System.loadLibrary(\"${spec.jniLibrary}\")")
    appendLine("    }")
    for (function in spec.functions) {
        appendLine()
        // Kotlin mangles JVM names that involve ULong. JNI needs the plain name.
        appendLine("    @JvmName(\"${function.kotlinName}\")")
        appendLine("    actual external ${function.kotlinSignature}")
    }
    appendLine("}")
}

internal fun nativeKotlin(spec: BindingSpec) = buildString {
    appendLine("@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)")
    appendFileHeader(spec)
    spec.functions.forEach { appendLine("import ${spec.cinteropPackage}.${spec.bridgePrefix}_${it.kotlinName}") }
    appendLine("import kotlinx.cinterop.*")
    appendLine()
    appendLine("internal actual object ${spec.objectName} {")
    spec.functions.forEachIndexed { index, function ->
        if (index > 0) appendLine()
        appendNativeFunction(spec, function)
    }
    appendLine("}")
}

private fun StringBuilder.appendFileHeader(spec: BindingSpec) {
    appendLine("@file:Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
    appendLine()
    appendLine("package ${spec.kotlinPackage}")
    appendLine()
}

/** Local names start with an underscore, which a parameter name in a spec cannot. */
private fun StringBuilder.appendNativeFunction(spec: BindingSpec, function: BoundFunction) {
    appendLine("    actual ${function.kotlinSignature} {")
    for ((a, b) in function.exclusivePairs) {
        val (first, second) = function.parameters[a].kotlinName to function.parameters[b].kotlinName
        appendLine("        require($first !== $second) { \"${function.aliasMessage(a, b)}\" }")
    }
    for (parameter in function.parameters.filter { it.hasOffset }) {
        appendLine("        require(${parameter.offsetName} in 0..${parameter.kotlinName}.size) { \"${parameter.offsetMessage}\" }")
    }
    val arguments = function.parameters.flatMap {
        val name = it.kotlinName
        val offset = it.offsetName
        when {
            it is Value -> listOf(name)
            it.hasOffset -> listOf("if ($offset < $name.size) $name.refTo($offset) else null", "($name.size - $offset).convert()")
            else -> listOf("if ($name.isEmpty()) null else $name.refTo(0)", "$name.size.convert()")
        }
    } + listOfNotNull(function.returns?.let { "_result.ptr" })

    val indent = if (function.returns == null) "        " else "            "
    if (function.returns != null) {
        appendLine("        memScoped {")
        appendLine("${indent}val _result = alloc<${function.returns.kotlin}Var>()")
    }
    appendLine("${indent}val _trap = ${spec.bridgePrefix}_${function.kotlinName}(")
    arguments.forEach { appendLine("$indent    $it,") }
    appendLine("$indent)")
    appendLine("${indent}if (_trap != 0) throw ArithmeticException(\"$TRAP_MESSAGE\")")
    if (function.returns != null) {
        appendLine("${indent}return _result.value")
        appendLine("        }")
    }
    appendLine("    }")
}

private val BoundFunction.kotlinSignature: String
    get() {
        val arguments = parameters.flatMap {
            when (it) {
                is Value -> listOf("${it.kotlinName}: ${it.type.kotlin}")
                else -> listOfNotNull("${it.kotlinName}: ByteArray", "${it.offsetName}: Int".takeIf { _ -> it.hasOffset })
            }
        }
        return "fun $kotlinName(${arguments.joinToString()})${returns?.let { ": ${it.kotlin}" }.orEmpty()}"
    }

private val Parameter.kotlinName get() = if (name in kotlinKeywords) "`$name`" else name
