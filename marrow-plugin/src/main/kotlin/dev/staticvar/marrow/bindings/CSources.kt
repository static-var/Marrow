package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Slice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice

internal val BindingSpec.trapCode get() = "${runtimePrefix}_last_trap_code"
internal val BindingSpec.trapCodeDeclaration get() = runtimeDeclarations.getValue(trapCode)
internal val BindingSpec.trapText get() = "${runtimePrefix}_last_trap_msg"
internal val BindingSpec.trapTextDeclaration get() = runtimeDeclarations.getValue(trapText)

/** The declarations that Blood adds to the header of every package, by symbol. */
internal val LibraryNames.runtimeDeclarations: Map<String, String>
    get() = mapOf(
        "${runtimePrefix}_thread_enter" to "extern int32_t ${runtimePrefix}_thread_enter(void);",
        "${runtimePrefix}_thread_leave" to "extern void ${runtimePrefix}_thread_leave(void);",
        "${runtimePrefix}_last_trap_code" to "extern int32_t ${runtimePrefix}_last_trap_code(void);",
        "${runtimePrefix}_last_trap_msg" to "extern const char *${runtimePrefix}_last_trap_msg(void);",
        "${runtimePrefix}_cdylib_last_trap" to "extern int32_t ${runtimePrefix}_cdylib_last_trap(void);",
    )

private val Slice.pointer get() = pointerTo(element)
private val Slice.storagePointer get() = pointerTo(element.storage)
private fun Slice.pointerTo(type: Scalar) = if (this is ReadSlice) "const ${type.c} *" else "${type.c} *"

/** The declaration as Blood emits it. */
internal val BoundFunction.declaration: String
    get() {
        val arguments = parameters.joinToString {
            when (it) {
                is Value -> "${it.type.c} ${it.name}"
                is Slice -> "${it.pointer}${it.name}_ptr, size_t ${it.name}_len"
            }
        }
        return "extern ${returns?.c ?: "void"} $symbol(${arguments.ifEmpty { "void" }});"
    }

/**
 * The names of the C functions that wrap the Blood functions, and of the helpers. [throwNew] and [throwTrap] throw
 * Java exceptions. A Kotlin name starts with a letter, so the extra underscore keeps the packed bridges and
 * [trapMessage] apart from the other ones.
 */
internal class BridgeNames(private val start: String, helper: (String) -> String) {
    val throwNew = helper("throw_new")
    val throwTrap = helper("throw_trap")

    val memory = helper("memory")
    val scope = helper("Scope")
    val buffer = helper("Buffer")
    val findScope = helper("find_scope")
    val findBuffer = helper("find_buffer")
    val findByte = helper("find_byte")
    val throwRange = helper("throw_range")

    val slice = helper("Slice")
    val throwArgument = helper("throw_argument")
    val checkSlices = helper("check_slices")
    val openSlices = helper("open_slices")
    val closeSlices = helper("close_slices")

    val trapMessage = "${start}_trap_message"
    fun plain(function: BoundFunction) = "$start${function.kotlinName}"
    fun packed(function: BoundFunction) = "${start}_packed_${function.kotlinName}"
}

/** Names get longer until neither the header nor [excluded] contains them. Only the names of bridges contain `_bridge_`. */
internal fun bridgeNames(spec: BindingSpec, header: String, excluded: Set<String>): BridgeNames {
    val used = Regex("\\w+").findAll(header).map { it.value }.toSet() + excluded
    fun candidates(name: String) = generateSequence(name) { "${it}_" }
    fun unused(name: String) = candidates(name).first { it !in used }
    return candidates("${spec.bridgePrefix}_").map { BridgeNames(it, ::unused) }
        .first { names -> names.trapMessage !in used && spec.functions.none { names.plain(it) in used || names.packed(it) in used } }
}

/**
 * Wraps each function so that it returns the trap code, read before anything else can run on the thread.
 * Repeating the declarations makes the C compiler reject a target whose header has different types.
 * Slices take pointers to what the Kotlin array stores, which may differ from the Blood element in sign.
 * Local names start with an underscore, which a symbol in a spec cannot.
 */
internal fun bridgeHeader(spec: BindingSpec, names: BridgeNames) = buildString {
    appendLine("#pragma once")
    appendLine("#include \"${spec.bloodHeader}\"")
    appendLine()
    spec.functions.forEach { appendLine(it.declaration) }
    appendLine(spec.trapCodeDeclaration)
    appendLine(spec.trapTextDeclaration)
    appendLine()
    appendTrapMessage(spec, names)
    for (function in spec.functions) {
        val parameters = function.bridgeParameters + listOfNotNull(function.returns?.let { "${it.c} *_result" })
        val arguments = function.parameters.withIndex().joinToString { (i, parameter) ->
            when (parameter) {
                is Value -> "_arg$i"
                is Slice -> "(${parameter.pointer})_arg${i}_ptr, _arg${i}_len"
            }
        }
        val assignment = if (function.returns == null) "" else "*_result = "
        appendLine()
        appendLine("static inline int32_t ${names.plain(function)}(")
        appendLine("    ${parameters.joinToString().ifEmpty { "void" }}")
        appendLine(") {")
        appendLine("    $assignment${function.symbol}($arguments);")
        appendLine("    return ${spec.trapCode}();")
        appendLine("}")
    }
}

/**
 * Describes the last trap on this thread. Blood writes `trap: <reason> in <function> at <file>`, and only the reason,
 * such as `division_by_zero`, goes into the message. Any other text leaves the code and the symbol.
 * The builtins need no system header, whose name the Blood header may have.
 */
private fun StringBuilder.appendTrapMessage(spec: BindingSpec, names: BridgeNames) {
    appendLine("static inline void ${names.trapMessage}(char *_out, const char *_symbol, int32_t _code) {")
    appendLine("    const char *_text = ${spec.trapText}();")
    appendLine("    const char *_reason = _text && !__builtin_strncmp(_text, \"trap: \", 6) ? _text + 6 : \"\";")
    appendLine("    size_t _length = __builtin_strspn(_reason, \"abcdefghijklmnopqrstuvwxyz0123456789_\");")
    appendLine("    if (_length > 64 || __builtin_strncmp(_reason + _length, \" in \", 4)) _length = 0;")
    appendLine("    __builtin_snprintf(_out, $TRAP_MESSAGE_BYTES, \"Blood runtime trap: code %d%s%.*s%s in %s\",")
    appendLine("        _code, _length ? \" (\" : \"\", (int)_length, _reason, _length ? \")\" : \"\", _symbol);")
    appendLine("}")
}

private val BoundFunction.bridgeParameters
    get() = parameters.mapIndexed { i, parameter ->
        when (parameter) {
            is Value -> "${parameter.type.c} _arg$i"
            is Slice -> "${parameter.storagePointer}_arg${i}_ptr, size_t _arg${i}_len"
        }
    }

internal fun cinteropDefinition(spec: BindingSpec, names: BridgeNames) = buildString {
    appendLine("package = ${spec.cinteropPackage}")
    appendLine("headers = ${spec.bridgePrefix}.h")
    appendLine("headerFilter = ${spec.bridgePrefix}.h")
    appendLine("staticLibraries = ${spec.staticLibrary}")
    val packed = spec.functions.filter { it.returnsPacked }
    if (packed.isNotEmpty()) appendLine("---")
    packed.forEach { appendPackedBridge(names, it) }
}

/**
 * Returns the trap code in the high half and the bits of the result in the low half, so that Kotlin/Native
 * needs no memory for the result.
 */
private fun StringBuilder.appendPackedBridge(names: BridgeNames, function: BoundFunction) {
    val arguments = function.parameters.mapIndexed { i, parameter ->
        if (parameter is Value) "_arg$i" else "_arg${i}_ptr, _arg${i}_len"
    } + "&_result.value"
    appendLine("static inline uint64_t ${names.packed(function)}(")
    appendLine("    ${function.bridgeParameters.joinToString().ifEmpty { "void" }}")
    appendLine(") {")
    appendLine("    union { uint32_t bits; ${function.returns!!.c} value; } _result = { 0 };")
    appendLine("    uint32_t _trap = (uint32_t)${names.plain(function)}(${arguments.joinToString()});")
    appendLine("    return (uint64_t)_trap << 32 | _result.bits;")
    appendLine("}")
}

internal fun jniSource(spec: BindingSpec, names: BridgeNames) = buildString {
    appendLine("#include <jni.h>")
    appendLine("#include \"${spec.bridgePrefix}.h\"")
    appendLine()
    appendLine("static __attribute__((cold, noinline)) void ${names.throwNew}(JNIEnv *env, const char *type, const char *message) {")
    appendLine("    if ((*env)->ExceptionCheck(env)) return;")
    appendLine("    jclass error = (*env)->FindClass(env, type);")
    appendLine("    if (error) (*env)->ThrowNew(env, error, message);")
    appendLine("}")
    if (spec.hasMemory) append(jniMemorySource(spec, names))
    if (spec.memoryFunctions.any { it.mixedJniCalls.isNotEmpty() }) append(jniMixedSource(names))
    appendLine()
    // Inlining this would put the buffer in the stack frame of every call.
    appendLine("static __attribute__((cold, noinline)) void ${names.throwTrap}(JNIEnv *env, const char *symbol, int32_t code) {")
    if (spec.hasMemory) appendLine("    ${names.markTrapped}")
    appendLine("    char message[$TRAP_MESSAGE_BYTES];")
    appendLine("    ${names.trapMessage}(message, symbol, code);")
    appendLine("    ${names.throwNew}(env, \"java/lang/ArithmeticException\", message);")
    appendLine("}")
    for (function in spec.functions) {
        appendLine()
        appendJniFunction(spec, names, function)
    }
    for (function in spec.memoryFunctions.filter { it.hasScopedJniCall }) {
        appendLine()
        appendJniMemoryFunction(spec, names, function)
    }
    for (function in spec.memoryFunctions.filter { it.mixedJniCalls.isNotEmpty() }) {
        appendLine()
        appendJniMixedFunction(spec, names, function)
    }
}

internal fun BindingSpec.jniSymbol(method: String, type: String = objectName) =
    "Java_" + listOf(kotlinPackage, type, method).joinToString("_") { it.replace("_", "_1").replace('.', '_').replace("$", "_00024") }

internal val BoundFunction.jniResult get() = returns?.jni ?: "void"

internal fun StringBuilder.appendRejection(names: BridgeNames, function: BoundFunction, condition: String, type: String, message: String) {
    appendLine("    if ($condition) {")
    appendLine("        ${names.throwNew}(env, \"java/lang/$type\", \"$message\");")
    appendLine("        ${function.jniLeave}")
    appendLine("    }")
}

internal val BoundFunction.jniLeave get() = if (returns == null) "return;" else "return 0;"

/** The stack space that one JNI function shares between the copies of its inputs. */
internal const val STACK_BYTES = 1024

/** C names use the argument index because a parameter may have a name that this function already uses. */
private fun StringBuilder.appendJniFunction(spec: BindingSpec, names: BridgeNames, function: BoundFunction) {
    val parameters = function.parameters.withIndex().toList()
    val slices = function.slices
    fun reject(condition: String, type: String, message: String) = appendRejection(names, function, condition, type, message)

    val signature = listOf("JNIEnv *env", "jobject self") + parameters.flatMap { (i, parameter) ->
        when (parameter) {
            is Value -> listOf("${parameter.type.jni} arg$i")
            is Slice -> listOfNotNull("${parameter.element.storage.jni}Array arg$i", "jint arg${i}_offset".takeIf { parameter.hasOffset })
        }
    }
    appendLine("JNIEXPORT ${function.jniResult} JNICALL ${spec.jniSymbol(function.kotlinName)}(")
    appendLine("    ${signature.joinToString()}")
    appendLine(") {")

    if (spec.hasMemory) reject("${names.memory}.trapped", "IllegalStateException", spec.trappedMessage)
    for ((i, parameter) in slices) reject("!arg$i", "NullPointerException", parameter.name)
    for ((i) in slices) appendLine("    jsize arg${i}_size = (*env)->GetArrayLength(env, arg$i);")
    // Arrays of different sizes are different arrays, so most calls need no JNI call to compare them.
    for ((a, b) in function.exclusivePairs) {
        reject("arg${a}_size == arg${b}_size && (*env)->IsSameObject(env, arg$a, arg$b)", "IllegalArgumentException", function.aliasMessage(a, b))
    }
    for ((i) in slices.filter { it.value.hasOffset }) {
        reject("arg${i}_offset < 0 || arg${i}_offset > arg${i}_size", "IllegalArgumentException", function.parameters[i].offsetMessage)
    }

    function.jvmCriticalMaxBytes?.let { appendCriticalCall(spec, names, function, it) }

    // Opening an array can copy it to the heap, so copy a short input to the stack instead.
    val inputs = slices.filter { it.value is ReadSlice }
    val copyBytes = STACK_BYTES / inputs.size.coerceAtLeast(1)
    val copiesInputs = copyBytes >= Long.SIZE_BYTES
    for ((i, parameter) in inputs) {
        val storage = parameter.element.storage
        val offset = if (parameter.hasOffset) "arg${i}_offset" else "0"
        appendLine("    jsize arg${i}_length = arg${i}_size - $offset;")
        if (!copiesInputs) continue
        appendLine("    ${storage.jni} arg${i}_copy[$copyBytes / sizeof(${storage.jni})];")
        appendLine("    int arg${i}_copied = arg${i}_length * sizeof(${storage.jni}) <= sizeof arg${i}_copy;")
        appendLine("    if (arg${i}_copied && arg${i}_length) {")
        appendLine("        (*env)->Get${storage.kotlin}ArrayRegion(env, arg$i, $offset, arg${i}_length, arg${i}_copy);")
        appendLine("        if ((*env)->ExceptionCheck(env)) ${function.jniLeave}")
        appendLine("    }")
    }
    // Open an array only if all previous ones opened. Releasing an array invalidates its pointer, so keep the outcome in a flag.
    if (slices.isNotEmpty()) appendLine("    int all_open = 1;")
    for ((i, parameter) in slices) {
        val storage = parameter.element.storage
        val elements = "arg${i}_elements"
        val (needed, ready) = if (copiesInputs && parameter is ReadSlice) " && !arg${i}_copied" to "(arg${i}_copied || $elements)" else "" to elements
        appendLine("    ${storage.jni} *$elements = all_open$needed ? (*env)->Get${storage.kotlin}ArrayElements(env, arg$i, NULL) : NULL;")
        appendLine("    all_open = all_open && $ready;")
    }
    // The casts matter for jlong, which can be another 64-bit type than int64_t.
    val arguments = parameters.map { (i, parameter) ->
        when (parameter) {
            is Value -> "(${parameter.type.c})arg$i"
            is ReadSlice -> {
                val elements = "arg${i}_elements" + if (parameter.hasOffset) " + arg${i}_offset" else ""
                val source = if (copiesInputs) "arg${i}_copied ? arg${i}_copy : $elements" else elements
                "(${parameter.storagePointer})($source), (size_t)arg${i}_length"
            }
            is WriteSlice -> "(${parameter.storagePointer})arg${i}_elements, (size_t)arg${i}_size"
        }
    } + listOfNotNull(function.returns?.let { "&result" })
    function.returns?.let { appendLine("    ${it.c} result = 0;") }
    appendLine("    int32_t trap = 0;")
    appendLine("    ${if (slices.isEmpty()) "" else "if (all_open) "}trap = ${names.plain(function)}(${arguments.joinToString()});")
    // Other JNI calls can run code that replaces the trap. JNI allows the releases while the exception is pending.
    appendLine("    if (trap) ${names.throwTrap}(env, \"${function.symbol}\", trap);")
    for ((i, parameter) in slices.reversed()) {
        val mode = if (parameter is WriteSlice) "0" else "JNI_ABORT"
        val release = "Release${parameter.element.storage.kotlin}ArrayElements"
        appendLine("    if (arg${i}_elements) (*env)->$release(env, arg$i, arg${i}_elements, $mode);")
    }
    if (slices.isNotEmpty()) {
        appendLine("    if (!all_open) ${names.throwNew}(env, \"java/lang/OutOfMemoryError\", \"Cannot access array elements\");")
    }
    function.returns?.let { appendLine("    return (${it.jni})result;") }
    appendLine("}")
}

/**
 * Makes the whole call and returns if the arrays are small enough. The arguments are valid at this point.
 * From the first Get to the last Release, the only JNI calls are those that open and close critical arrays.
 */
private fun StringBuilder.appendCriticalCall(spec: BindingSpec, names: BridgeNames, function: BoundFunction, maxBytes: Int) {
    val slices = function.slices
    val bytes = slices.joinToString(" + ") { (i, slice) -> "(uint64_t)arg${i}_size * sizeof(${slice.element.storage.jni})" }
    appendLine("#ifndef __ANDROID__")
    appendLine("    if ($bytes <= $maxBytes) {")
    appendLine("        int all_open = 1;")
    for ((i, slice) in slices) {
        appendLine("        ${slice.element.storage.jni} *arg${i}_critical = all_open ? (*env)->GetPrimitiveArrayCritical(env, arg$i, NULL) : NULL;")
        appendLine("        all_open = arg${i}_critical != NULL;")
    }
    val arguments = function.parameters.mapIndexed { i, parameter ->
        when (parameter) {
            is Value -> "(${parameter.type.c})arg$i"
            is Slice -> {
                val offset = if (parameter.hasOffset) "arg${i}_offset" else "0"
                "(${parameter.storagePointer})(arg${i}_critical + $offset), (size_t)(arg${i}_size - $offset)"
            }
        }
    } + listOfNotNull(function.returns?.let { "&result" })
    function.returns?.let { appendLine("        ${it.c} result = 0;") }
    appendLine("        int32_t trap = 0;")
    appendLine("        if (all_open) trap = ${names.plain(function)}(${arguments.joinToString()});")
    if (spec.hasMemory) appendLine("        if (trap) ${names.markTrapped}")
    // A release can run code that replaces the trap, so describe it first.
    appendLine("        char message[$TRAP_MESSAGE_BYTES];")
    appendLine("        if (trap) ${names.trapMessage}(message, \"${function.symbol}\", trap);")
    for ((i, slice) in slices.reversed()) {
        val mode = if (slice is WriteSlice) "0" else "JNI_ABORT"
        appendLine("        if (arg${i}_critical) (*env)->ReleasePrimitiveArrayCritical(env, arg$i, arg${i}_critical, $mode);")
    }
    appendLine("        if (trap) ${names.throwNew}(env, \"java/lang/ArithmeticException\", message);")
    appendLine("        if (!all_open) ${names.throwNew}(env, \"java/lang/OutOfMemoryError\", \"Cannot access array elements\");")
    appendLine("        return${function.returns?.let { " (${it.jni})result" }.orEmpty()};")
    appendLine("    }")
    appendLine("#endif")
}
