package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Slice
import dev.staticvar.marrow.bindings.Parameter.Value

internal fun commonKotlin(spec: BindingSpec) = buildString {
    appendFileHeader(spec)
    appendTypeImports(spec.signatureTypes + listOfNotNull("kotlin.String".takeIf { spec.functions.any { it.text != null } }))
    appendLine("internal expect object ${spec.objectName} {")
    spec.functions.forEach { appendLine("    ${it.kotlinSignature}") }
    appendLine("}")
    for (function in spec.functions) {
        when (function.text) {
            null -> {}
            TextOverload.INPUT -> appendTextInput(spec, function)
            TextOverload.TRANSFORM -> appendTextTransform(spec, function)
        }
    }
}

/**
 * The binding object, or a consumer's class in its package, hides a default import of the same name. JNI does not
 * notice the wrong type. A spec name cannot start with an underscore, so the object never hides these aliases.
 */
private fun StringBuilder.appendTypeImports(types: List<String>) {
    types.distinct().sorted().forEach { appendLine("import $it as _${it.substringAfterLast('.')}") }
    appendLine()
}

/** An expect object cannot contain code, so the overloads are extensions. */
private fun StringBuilder.appendTextInput(spec: BindingSpec, function: BoundFunction) {
    val parameters = function.parameters.joinToString { "${it.kotlinName}: ${if (it is Value) it.type.alias else "_String"}" }
    val arguments = function.parameters.joinToString { if (it is Value) it.kotlinName else it.encoded }
    appendLine()
    appendLine("internal fun ${spec.objectName}.${function.kotlinName}($parameters)${function.kotlinResult} =")
    appendLine("    this.${function.kotlinName}($arguments)")
}

/** Checks the length as a ULong, because a large one can become a valid Int. */
private fun StringBuilder.appendTextTransform(spec: BindingSpec, function: BoundFunction) {
    val text = function.parameters.first()
    appendLine()
    appendLine("internal fun ${spec.objectName}.${function.kotlinName}(${text.kotlinName}: _String): _String {")
    appendLine("    val _input = ${text.encoded}")
    appendLine("    val _output = _ByteArray(_input.size)")
    appendLine("    val _length = this.${function.kotlinName}(_input, _output)")
    appendLine("    check(_length <= _output.size.toULong()) { \"${function.symbol} returned \$_length bytes for an output of \${_output.size}\" }")
    appendLine("    return _output.decodeToString(endIndex = _length.toInt(), throwOnInvalidSequence = true)")
    appendLine("}")
}

internal fun jniKotlin(spec: BindingSpec) = externalKotlin(
    spec,
    listOf("java.lang.System"),
    """
        _System.loadLibrary("${spec.bloodLibrary}")
        _System.loadLibrary("${spec.jniLibrary}")
    """,
)

/** macOS keeps a loaded library mapped, so the extracted files can go as soon as both are loaded. */
internal fun jvmKotlin(spec: BindingSpec) = externalKotlin(
    spec,
    listOf("java.lang.System", "java.lang.UnsatisfiedLinkError", "java.nio.file.Files"),
    """
        if (_System.getProperty("os.name") != "Mac OS X" || _System.getProperty("os.arch") != "aarch64") {
            throw _UnsatisfiedLinkError("${spec.library} supports the JVM on macOS ARM64 only")
        }
        val directory = _Files.createTempDirectory("${spec.library}").toFile()
        try {
            val libraries = listOf("${spec.bloodDylib}", "${spec.jniDylib}").map { name ->
                val resource = javaClass.getResourceAsStream(name) ?: throw _UnsatisfiedLinkError("Missing resource ${'$'}name")
                directory.resolve(name).also { file -> resource.use { file.outputStream().use(it::copyTo) } }
            }
            libraries.forEach { _System.load(it.path) }
        } finally {
            directory.deleteRecursively()
        }
    """,
)

private fun externalKotlin(spec: BindingSpec, loadTypes: List<String>, load: String) = buildString {
    appendFileHeader(spec)
    appendTypeImports(spec.signatureTypes + loadTypes + "kotlin.jvm.JvmName")
    appendLine("internal actual object ${spec.objectName} {")
    appendLine("    init {")
    appendLine(load.trimIndent().prependIndent("        "))
    appendLine("    }")
    for (function in spec.functions) {
        appendLine()
        // Kotlin mangles JVM names that involve unsigned types. JNI needs the plain name.
        appendLine("    @_JvmName(\"${function.kotlinName}\")")
        appendLine("    actual external ${function.kotlinSignature}")
    }
    appendLine("}")
}

internal fun nativeKotlin(spec: BindingSpec) = buildString {
    appendLine("@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)")
    appendFileHeader(spec)
    spec.functions.forEach { appendLine("import ${spec.cinteropPackage}.${spec.bridgePrefix}_${it.kotlinName}") }
    appendLine("import kotlinx.cinterop.*")
    appendTypeImports(
        spec.signatureTypes + spec.functions.mapNotNull { it.returns }.map { "kotlinx.cinterop.${it.kotlin}Var" } + "kotlin.ArithmeticException",
    )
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
    val scopes = listOfNotNull("memScoped {".takeIf { function.returns != null }) +
        function.slices.map { (i, slice) -> "${slice.kotlinName}.usePinned { _arg$i ->" }
    val arguments = function.parameters.withIndex().flatMap { (i, parameter) ->
        val name = parameter.kotlinName
        val offset = parameter.offsetName
        when {
            parameter is Value -> listOf(name)
            parameter.hasOffset -> listOf("if ($offset < $name.size) _arg$i.addressOf($offset) else null", "($name.size - $offset).convert()")
            else -> listOf("if ($name.isEmpty()) null else _arg$i.addressOf(0)", "$name.size.convert()")
        }
    } + listOfNotNull(function.returns?.let { "_result.ptr" })

    fun indent(depth: Int) = "    ".repeat(depth + 2)
    val indent = indent(scopes.size)
    scopes.forEachIndexed { depth, scope -> appendLine("${indent(depth)}$scope") }
    if (function.returns != null) appendLine("${indent}val _result = alloc<${function.returns.alias}Var>()")
    appendLine("${indent}val _trap = ${spec.bridgePrefix}_${function.kotlinName}(")
    arguments.forEach { appendLine("$indent    $it,") }
    appendLine("$indent)")
    appendLine("${indent}if (_trap != 0) throw _ArithmeticException(\"$TRAP_MESSAGE\")")
    if (function.returns != null) appendLine("${indent}return _result.value")
    scopes.indices.reversed().forEach { depth -> appendLine("${indent(depth)}}") }
    appendLine("    }")
}

private val BindingSpec.signatureTypes
    get() = functions.flatMap { function ->
        function.parameters.flatMap { it.kotlinArguments }.map { (_, type) -> type } + listOfNotNull(function.returns?.kotlin)
    }.map { "kotlin.$it" }

private val BoundFunction.kotlinSignature
    get() = "fun $kotlinName(${parameters.flatMap { it.kotlinArguments }.joinToString { (name, type) -> "$name: _$type" }})$kotlinResult"

/** The name and the type of each Kotlin argument. */
private val Parameter.kotlinArguments
    get() = when (this) {
        is Value -> listOf(kotlinName to type.kotlin)
        is Slice -> listOfNotNull(kotlinName to "${element.storage.kotlin}Array", (offsetName to "Int").takeIf { hasOffset })
    }

private val BoundFunction.kotlinResult get() = returns?.let { ": ${it.alias}" }.orEmpty()

private val Scalar.alias get() = "_$kotlin"

private val Parameter.encoded get() = "$kotlinName.encodeToByteArray(throwOnInvalidSequence = true)"

private val Parameter.kotlinName get() = if (name in kotlinKeywords) "`$name`" else name
