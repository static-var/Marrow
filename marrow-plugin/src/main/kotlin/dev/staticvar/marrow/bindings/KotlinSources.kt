package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Slice
import dev.staticvar.marrow.bindings.Parameter.Value

internal fun commonKotlin(spec: BindingSpec) = buildString {
    // The default class name for the overloads can be the name of another binding object. No object name starts with an underscore.
    appendLine("@file:kotlin.jvm.JvmName(\"_${spec.objectName}\")")
    appendFileHeader(spec)
    appendImports(
        spec.signatureTypes + memoryImports + listOf(
            "kotlin.String", "kotlin.check", "kotlin.text.decodeToString", "kotlin.text.encodeToByteArray", "kotlin.toULong",
        ),
    )
    appendLine("internal expect object ${spec.objectName} {")
    spec.functions.forEach { appendLine("    ${it.kotlinSignature}") }
    if (spec.hasMemory) {
        appendLine("    fun <R> withMemory(block: Memory.() -> R): R")
        appendMemoryTypes(spec)
    }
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
 * The binding object, or a consumer's declaration in its package, hides a default import or a star import of the same name.
 * JNI does not notice the wrong type. A spec name cannot start with an underscore, so the object never hides these aliases.
 * The generated code uses an alias for every Kotlin or Java name that is not a member. File annotations have qualified names.
 */
private fun StringBuilder.appendImports(names: List<String>) {
    names.distinct().sorted().forEach { appendLine("import $it as _${it.substringAfterLast('.')}") }
    appendLine()
}

/** An expect object cannot contain code, so the overloads are extensions. */
private fun StringBuilder.appendTextInput(spec: BindingSpec, function: BoundFunction) {
    val parameters = function.parameters.joinToString { "${it.escapedName}: ${if (it is Value) it.type.alias else "_String"}" }
    val arguments = function.parameters.joinToString { if (it is Value) it.escapedName else it.encoded }
    appendLine()
    appendLine("internal fun ${spec.objectName}.${function.kotlinName}($parameters)${function.kotlinResult} =")
    appendLine("    this.${function.kotlinName}($arguments)")
}

/** Checks the length as a ULong, because a large one can become a valid Int. */
private fun StringBuilder.appendTextTransform(spec: BindingSpec, function: BoundFunction) {
    val text = function.parameters.first()
    appendLine()
    appendLine("internal fun ${spec.objectName}.${function.kotlinName}(${text.escapedName}: _String): _String {")
    appendLine("    val _input = ${text.encoded}")
    appendLine("    val _output = _ByteArray(_input.size)")
    appendLine("    val _length = this.${function.kotlinName}(_input, _output)")
    appendLine("    _check(_length <= _output.size._toULong()) { \"${function.symbol} returned \$_length bytes for an output of \${_output.size}\" }")
    appendLine("    return _output._decodeToString(endIndex = _length.toInt(), throwOnInvalidSequence = true)")
    appendLine("}")
}

internal val memoryImports = listOf("kotlin.Byte", "kotlin.ByteArray", "kotlin.IndexOutOfBoundsException", "kotlin.Int", "kotlin.require")

internal const val MEMORY_LIMIT_MIB = 96
internal const val BUFFER_COST_BYTES = 64

internal val BindingSpec.trappedMessage get() = "$objectName is closed after a failed call. Leave the outermost withMemory block on this thread first"

/**
 * A new buffer has only zeros. A copy takes the whole source and writes it to the start of the target, which can be longer.
 *
 * Every member except `size` throws `IllegalStateException` after the block and on another thread. A trap closes all open blocks
 * of the package on its thread. Until the outermost one ends, the functions of the object throw this exception too.
 */
internal fun StringBuilder.appendMemoryTypes(spec: BindingSpec, modifier: String = "", platformMembers: List<String> = emptyList()) {
    fun appendType(name: String, members: List<String>, others: List<String> = emptyList()) {
        appendLine()
        appendLine("    ${modifier}sealed interface $name {")
        (members.map { modifier + it } + others).forEach { appendLine("        $it") }
        appendLine("    }")
    }
    val calls = spec.memoryFunctions.flatMap { call -> listOf(call.memorySignature) + call.mixedArraySets.map { call.memorySignature(it) } }
    appendType("Memory", listOf("fun bytes(size: _Int): Bytes") + calls)
    appendType(
        "Bytes",
        listOf(
            "val size: _Int",
            "operator fun get(index: _Int): _Byte",
            "operator fun set(index: _Int, value: _Byte)",
            "fun copyFrom(source: _ByteArray)",
            "fun copyInto(destination: _ByteArray)",
        ),
        platformMembers,
    )
}

internal fun StringBuilder.appendArgumentChecks(function: BoundFunction, kind: String, indent: String) {
    appendAliasChecks(function, kind, indent)
    appendOffsetChecks(function, indent)
}

internal fun StringBuilder.appendAliasChecks(function: BoundFunction, kind: String, indent: String) {
    for ((a, b) in function.exclusivePairs) {
        val (first, second) = function.parameters[a].escapedName to function.parameters[b].escapedName
        appendLine("${indent}_require($first !== $second) { \"${function.aliasMessage(a, b, kind)}\" }")
    }
}

internal fun StringBuilder.appendOffsetChecks(function: BoundFunction, indent: String) {
    for (parameter in function.parameters.filter { it.hasOffset }) {
        appendLine("${indent}_require(${parameter.offsetName} in 0..${parameter.escapedName}.size) { \"${parameter.offsetMessage}\" }")
    }
}

internal val memoryChecks = """
    private fun _checkIndex(_index: _Int, _size: _Int) {
        if (_index !in 0..<_size) throw _IndexOutOfBoundsException("Index " + _index + " is outside a buffer of " + _size + " bytes")
    }

    private fun _checkCopy(_length: _Int, _space: _Int) {
        if (_length > _space) throw _IndexOutOfBoundsException("Cannot copy " + _length + " bytes to " + _space + " bytes")
    }
"""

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
    listOf(
        "java.lang.System", "java.lang.UnsatisfiedLinkError", "java.nio.file.Files", "kotlin.also", "kotlin.collections.listOf",
        "kotlin.collections.map", "kotlin.io.copyTo", "kotlin.io.deleteRecursively", "kotlin.io.outputStream", "kotlin.io.resolve",
        "kotlin.io.use", "kotlin.jvm.javaClass",
    ),
    """
        if (_System.getProperty("os.name") != "Mac OS X" || _System.getProperty("os.arch") != "aarch64") {
            throw _UnsatisfiedLinkError("${spec.library} supports the JVM on macOS ARM64 only")
        }
        val directory = _Files.createTempDirectory("${spec.library}").toFile()
        try {
            val libraries = _listOf("${spec.bloodDylib}", "${spec.jniDylib}")._map { name ->
                val resource = _javaClass.getResourceAsStream(name) ?: throw _UnsatisfiedLinkError("Missing resource ${'$'}name")
                directory._resolve(name)._also { file -> resource._use { file._outputStream()._use(it::_copyTo) } }
            }
            for (library in libraries) _System.load(library.path)
        } finally {
            directory._deleteRecursively()
        }
    """,
)

private fun externalKotlin(spec: BindingSpec, loadImports: List<String>, load: String) = buildString {
    appendFileHeader(spec)
    appendImports(spec.signatureTypes + loadImports + memoryImports + jvmMemoryImports + "kotlin.jvm.JvmName")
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
    if (spec.hasMemory) appendJvmMemory(spec)
    appendLine("}")
}

/** The object can have a function with the name of a bridge, so the bridges have aliases like the types. */
internal fun nativeKotlin(spec: BindingSpec, names: BridgeNames) = buildString {
    fun bridge(function: BoundFunction) = if (function.returnsPacked) names.packed(function) else names.plain(function)

    appendLine("@file:kotlin.OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)")
    appendFileHeader(spec)
    (spec.functions.map(::bridge) + names.trapMessage).forEach { appendLine("import ${spec.cinteropPackage}.$it as _$it") }
    if (spec.hasMemory) appendLine("import ${spec.kotlinPackage}.${spec.objectName} as _Bindings")
    appendImports(
        spec.signatureTypes + spec.functions.mapNotNull { it.resultInMemory }.map { "kotlinx.cinterop.${it.kotlin}Var" } +
            listOf("kotlin.ArithmeticException", "kotlin.Int", "kotlin.String", "kotlin.fromBits", "kotlin.require") +
            listOf("ByteVar", "addressOf", "alloc", "allocArray", "convert", "memScoped", "ptr", "toKString", "usePinned", "value")
                .map { "kotlinx.cinterop.$it" } +
            if (spec.hasMemory) nativeMemoryImports else emptyList(),
    )
    appendLine("internal actual object ${spec.objectName} {")
    spec.functions.forEachIndexed { index, function ->
        if (index > 0) appendLine()
        appendNativeFunction(function, "_${bridge(function)}", spec.hasMemory)
    }
    appendLine()
    appendLine("    private fun _trapError(_symbol: _String, _code: _Int): _ArithmeticException = _memScoped {")
    if (spec.hasMemory) appendLine("        $NATIVE_MARK_TRAPPED")
    appendLine("        val _message = _allocArray<_ByteVar>($TRAP_MESSAGE_BYTES)")
    appendLine("        _${names.trapMessage}(_message, _symbol, _code)")
    appendLine("        _ArithmeticException(_message._toKString())")
    appendLine("    }")
    if (spec.hasMemory) appendNativeMemory(spec)
    appendLine("}")
    if (spec.hasMemory) appendNativeMemoryState()
}

private fun StringBuilder.appendFileHeader(spec: BindingSpec) {
    appendLine("@file:kotlin.Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
    appendLine()
    appendLine("package ${spec.kotlinPackage}")
    appendLine()
}

/** Local names start with an underscore, which a parameter name in a spec cannot. */
private fun StringBuilder.appendNativeFunction(function: BoundFunction, bridge: String, hasMemory: Boolean) {
    appendLine("    actual ${function.kotlinSignature} {")
    if (hasMemory) appendLine("        $NATIVE_CHECK_NOT_TRAPPED")
    appendArgumentChecks(function, "arrays", "        ")
    val inMemory = function.resultInMemory
    val scopes = listOfNotNull("_memScoped {".takeIf { inMemory != null }) +
        function.slices.map { (i, slice) -> "${slice.escapedName}._usePinned { _arg$i ->" }
    val arguments = function.parameters.withIndex().flatMap { (i, parameter) ->
        val name = parameter.escapedName
        val offset = parameter.offsetName
        when {
            parameter is Value -> listOf(name)
            parameter.hasOffset -> listOf("if ($offset < $name.size) _arg$i._addressOf($offset) else null", "($name.size - $offset)._convert()")
            else -> listOf("if ($name.size == 0) null else _arg$i._addressOf(0)", "$name.size._convert()")
        }
    } + listOfNotNull(inMemory?.let { "_result._ptr" })

    fun indent(depth: Int) = "    ".repeat(depth + 2)
    val indent = indent(scopes.size)
    scopes.forEachIndexed { depth, scope -> appendLine("${indent(depth)}$scope") }
    if (inMemory != null) appendLine("${indent}val _result = _alloc<${inMemory.alias}Var>()")
    appendLine("${indent}val ${if (function.returnsPacked) "_packed" else "_trap"} = $bridge(")
    arguments.forEach { appendLine("$indent    $it,") }
    appendLine("$indent)")
    if (function.returnsPacked) appendLine("${indent}val _trap = (_packed shr 32).toInt()")
    appendLine("${indent}if (_trap != 0) throw _trapError(\"${function.symbol}\", _trap)")
    if (function.returns != null) appendLine("${indent}return ${if (inMemory != null) "_result._value" else function.returns.unpacked}")
    scopes.indices.reversed().forEach { depth -> appendLine("${indent(depth)}}") }
    appendLine("    }")
}

/** The result type if Blood writes the result to memory that Kotlin allocates. */
private val BoundFunction.resultInMemory get() = returns.takeUnless { returnsPacked }

/** Reads the result from the low bytes of `_packed`. The bytes between a smaller result and the trap code have no meaning. */
private val Scalar.unpacked
    get() = when (this) {
        Scalar.BOOL -> "_packed.toByte() != 0.toByte()"
        Scalar.FLOAT -> "$alias._fromBits(_packed.toInt())"
        else -> "_packed.to$kotlin()"
    }

private val BindingSpec.signatureTypes
    get() = functions.flatMap { function ->
        function.parameters.flatMap { it.kotlinArguments }.map { (_, type) -> type } + listOfNotNull(function.returns?.kotlin)
    }.map { "kotlin.$it" }

private val BoundFunction.kotlinSignature get() = memorySignature(parameters.indices.toSet())

internal val BoundFunction.memorySignature get() = memorySignature(emptySet())

internal fun BoundFunction.memorySignature(arrays: Set<Int>): String {
    val arguments = parameters.withIndex().flatMap { (i, parameter) ->
        parameter.kotlinArguments.map { (name, type) -> "$name: ${if (type == "ByteArray" && i !in arrays) "Bytes" else "_$type"}" }
    }
    return "fun $kotlinName(${arguments.joinToString()})$kotlinResult"
}

/** The name and the type of each Kotlin argument. */
private val Parameter.kotlinArguments
    get() = when (this) {
        is Value -> listOf(escapedName to type.kotlin)
        is Slice -> listOfNotNull(escapedName to "${element.storage.kotlin}Array", (offsetName to "Int").takeIf { hasOffset })
    }

internal val BoundFunction.kotlinResult get() = returns?.let { ": ${it.alias}" }.orEmpty()

private val Scalar.alias get() = "_$kotlin"

private val Parameter.encoded get() = "$escapedName._encodeToByteArray(throwOnInvalidSequence = true)"

internal val Parameter.escapedName get() = if (name in kotlinKeywords) "`$name`" else name
