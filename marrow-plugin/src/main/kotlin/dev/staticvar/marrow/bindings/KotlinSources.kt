package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Slice
import dev.staticvar.marrow.bindings.Parameter.Value

internal fun commonKotlin(spec: BindingSpec) = buildString {
    appendFileHeader(spec)
    if (spec.functions.any { it.text != null }) appendTextImports()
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
 * A spec can also use the names `String`, `ByteArray` and `kotlin`, but not a name that starts with an underscore.
 * An alias hides the original name, so the array signatures need `ByteArray` as a separate import.
 */
private fun StringBuilder.appendTextImports() {
    appendLine("import kotlin.ByteArray")
    appendLine("import kotlin.ByteArray as _ByteArray")
    appendLine("import kotlin.String as _String")
    appendLine()
}

/** An expect object cannot contain code, so the overloads are extensions. */
private fun StringBuilder.appendTextInput(spec: BindingSpec, function: BoundFunction) {
    val parameters = function.parameters.joinToString { "${it.kotlinName}: ${if (it is Value) it.type.kotlin else "_String"}" }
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
    """
        System.loadLibrary("${spec.bloodLibrary}")
        System.loadLibrary("${spec.jniLibrary}")
    """,
)

/** macOS keeps a loaded library mapped, so the extracted files can go as soon as both are loaded. */
internal fun jvmKotlin(spec: BindingSpec) = externalKotlin(
    spec,
    """
        if (System.getProperty("os.name") != "Mac OS X" || System.getProperty("os.arch") != "aarch64") {
            throw UnsatisfiedLinkError("${spec.library} supports the JVM on macOS ARM64 only")
        }
        val directory = java.nio.file.Files.createTempDirectory("${spec.library}").toFile()
        try {
            val libraries = listOf("${spec.bloodDylib}", "${spec.jniDylib}").map { name ->
                val resource = javaClass.getResourceAsStream(name) ?: throw UnsatisfiedLinkError("Missing resource ${'$'}name")
                directory.resolve(name).also { file -> resource.use { file.outputStream().use(it::copyTo) } }
            }
            libraries.forEach { System.load(it.path) }
        } finally {
            directory.deleteRecursively()
        }
    """,
)

private fun externalKotlin(spec: BindingSpec, load: String) = buildString {
    appendFileHeader(spec)
    appendLine("internal actual object ${spec.objectName} {")
    appendLine("    init {")
    appendLine(load.trimIndent().prependIndent("        "))
    appendLine("    }")
    for (function in spec.functions) {
        appendLine()
        // Kotlin mangles JVM names that involve unsigned types. JNI needs the plain name.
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
    if (function.returns != null) appendLine("${indent}val _result = alloc<${function.returns.kotlin}Var>()")
    appendLine("${indent}val _trap = ${spec.bridgePrefix}_${function.kotlinName}(")
    arguments.forEach { appendLine("$indent    $it,") }
    appendLine("$indent)")
    appendLine("${indent}if (_trap != 0) throw ArithmeticException(\"$TRAP_MESSAGE\")")
    if (function.returns != null) appendLine("${indent}return _result.value")
    scopes.indices.reversed().forEach { depth -> appendLine("${indent(depth)}}") }
    appendLine("    }")
}

private val BoundFunction.kotlinSignature: String
    get() {
        val arguments = parameters.flatMap {
            when (it) {
                is Value -> listOf("${it.kotlinName}: ${it.type.kotlin}")
                is Slice -> listOfNotNull("${it.kotlinName}: ${it.element.storage.kotlin}Array", "${it.offsetName}: Int".takeIf { _ -> it.hasOffset })
            }
        }
        return "fun $kotlinName(${arguments.joinToString()})$kotlinResult"
    }

private val BoundFunction.kotlinResult get() = returns?.let { ": ${it.kotlin}" }.orEmpty()

private val Parameter.encoded get() = "$kotlinName.encodeToByteArray(throwOnInvalidSequence = true)"

private val Parameter.kotlinName get() = if (name in kotlinKeywords) "`$name`" else name
