package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Slice
import dev.staticvar.marrow.bindings.Parameter.Value

internal val BridgeNames.markTrapped get() = "$memory.trapped = $memory.innermost != NULL;"

internal val jvmMemoryImports = listOf(
    "java.util.function.LongFunction", "kotlin.IllegalArgumentException", "kotlin.Long", "kotlin.LongArray", "kotlin.longArrayOf",
)

internal fun StringBuilder.appendJvmMemory(spec: BindingSpec) {
    appendLine()
    appendLine("    actual fun <R> withMemory(block: Memory.() -> R): R = _Body(block)._run()")
    appendMemoryTypes(spec, "actual ")
    append(bodySource)
    append(scopeSource)
    for (function in spec.memoryFunctions) {
        if (function.hasScopedJniCall) appendJvmMemoryCall(function)
        if (function.mixedJniCalls.isNotEmpty()) appendJvmMixedCalls(function)
    }
    appendLine("    }")
    append(bufferSource)
}

/** C calls `apply`. R8 keeps the name of a method from the platform, so an app needs no rule for it. */
private val bodySource = """
    private class _Body<R>(private val _body: Memory.() -> R) : _LongFunction<R> {
        override fun apply(value: _Long): R = _Scope(value)._body()
        external fun _run(): R
    }
"""

private val scopeSource = """
    private class _Scope(private val _scope: _Long) : Memory {
        override fun bytes(size: _Int): Bytes = _Buffer(_scope, _allocate(_scope, size), size)
        private external fun _allocate(_scope: _Long, _size: _Int): _Int

        private fun _buffer(_bytes: Bytes): _Buffer =
            _bytes as? _Buffer ?: throw _IllegalArgumentException("A buffer must come from withMemory")
"""

private val bufferSource = """
    private class _Buffer(val _scope: _Long, val _index: _Int, override val size: _Int) : Bytes {
        override fun get(index: _Int): _Byte = _get(_scope, _index, index)
        override fun set(index: _Int, value: _Byte) = _set(_scope, _index, index, value)
        override fun copyFrom(source: _ByteArray) = _copyFrom(_scope, _index, source, source.size)
        override fun copyInto(destination: _ByteArray) = _copyInto(_scope, _index, destination, destination.size)

        private external fun _get(_scope: _Long, _index: _Int, _position: _Int): _Byte
        private external fun _set(_scope: _Long, _index: _Int, _position: _Int, _value: _Byte)
        private external fun _copyFrom(_scope: _Long, _index: _Int, _source: _ByteArray, _length: _Int)
        private external fun _copyInto(_scope: _Long, _index: _Int, _destination: _ByteArray, _length: _Int)
    }
"""

private fun StringBuilder.appendJvmMemoryCall(function: BoundFunction) {
    val arguments = listOf("_scope" to "Long") + function.parameters.flatMap { parameter ->
        when (parameter) {
            is Value -> listOf(parameter.escapedName to parameter.type.kotlin)
            is Slice -> listOfNotNull(
                "_buffer(${parameter.escapedName})._scope" to "Long",
                "_buffer(${parameter.escapedName})._index" to "Int",
                (parameter.offsetName to "Int").takeIf { parameter.hasOffset },
            )
        }
    }
    val native = "_call_${function.kotlinName}"
    appendLine()
    appendLine("        override ${function.memorySignature(emptySet())} =")
    appendLine("            $native(${arguments.joinToString { it.first }})")
    appendLine("        @_JvmName(\"$native\")")
    appendLine("        private external fun $native(${arguments.withIndex().joinToString { (i, argument) -> "_arg$i: _${argument.second}" }})${function.kotlinResult}")
}

/**
 * After the block, only C code runs until the release, and it makes no JNI call. So an exception cannot prevent the release. A full
 * stack cannot either, because the JVM starts the block only if more stack is free than the release needs.
 */
internal fun jniMemorySource(spec: BindingSpec, names: BridgeNames): String = names.run {
    fun symbol(type: String, method: String) = spec.jniSymbol(method, "${spec.objectName}$$type")
    """
typedef struct {
    jint size;
    _Alignas(16) jbyte bytes[];
} $buffer;

typedef struct $scope {
    struct $scope *outer;
    jlong number;
    $buffer **buffers;
    jint count, capacity;
} $scope;

static _Thread_local struct {
    $scope *innermost;
    jint used;
    int trapped;
} $memory;

static $scope *$findScope(JNIEnv *env, jlong number) {
    $scope *scope = $memory.innermost;
    while (scope && scope->number != number) scope = scope->outer;
    if (scope && !$memory.trapped) return scope;
    const char *message = scope ? "${spec.trappedMessage}" : "This withMemory block has ended or belongs to another thread";
    $throwNew(env, "java/lang/IllegalStateException", message);
    return NULL;
}

static $buffer *$findBuffer(JNIEnv *env, jlong number, jint index) {
    $scope *scope = $findScope(env, number);
    return scope ? scope->buffers[index] : NULL;
}

static __attribute__((cold, noinline)) void $throwRange(JNIEnv *env, const char *format, jint value, jint size) {
    char message[96];
    __builtin_snprintf(message, sizeof message, format, value, size);
    $throwNew(env, "java/lang/IndexOutOfBoundsException", message);
}

static jbyte *$findByte(JNIEnv *env, jlong number, jint index, jint position) {
    $buffer *buffer = $findBuffer(env, number, index);
    if (!buffer) return NULL;
    if (position >= 0 && position < buffer->size) return buffer->bytes + position;
    $throwRange(env, "Index %d is outside a buffer of %d bytes", position, buffer->size);
    return NULL;
}

JNIEXPORT jobject JNICALL ${symbol("_Body", "_run")}(JNIEnv *env, jobject self) {
    static _Atomic jmethodID apply;
    static _Atomic jlong scopes;
    if ($memory.trapped) {
        $throwNew(env, "java/lang/IllegalStateException", "${spec.trappedMessage}");
        return NULL;
    }
    jmethodID method = apply;
    if (!method) {
        jclass type = (*env)->GetObjectClass(env, self);
        if (!type) return NULL;
        method = (*env)->GetMethodID(env, type, "apply", "(J)Ljava/lang/Object;");
        if (!method) return NULL;
        apply = method;
    }
    $scope scope = {.outer = $memory.innermost, .number = ++scopes};
    $memory.innermost = &scope;
    jobject result = (*env)->CallObjectMethod(env, self, method, scope.number);
    $memory.innermost = scope.outer;
    if (!scope.outer) $memory.trapped = 0;
    for (jint i = 0; i < scope.count; i++) {
        $memory.used -= scope.buffers[i]->size + $BUFFER_COST_BYTES;
        __builtin_free(scope.buffers[i]);
    }
    __builtin_free(scope.buffers);
    return result;
}

JNIEXPORT jint JNICALL ${symbol("_Scope", "_allocate")}(JNIEnv *env, jobject self, jlong number, jint size) {
    $scope *scope = $findScope(env, number);
    if (!scope) return 0;
    if (size < 0) {
        $throwNew(env, "java/lang/IllegalArgumentException", "The size of a buffer cannot be negative");
        return 0;
    }
    if (size > ($MEMORY_LIMIT_MIB << 20) - $BUFFER_COST_BYTES - $memory.used) {
        $throwNew(env, "java/lang/IllegalArgumentException", "The buffers of ${spec.objectName} can hold $MEMORY_LIMIT_MIB MiB on each thread");
        return 0;
    }
    if (scope->count == scope->capacity) {
        jint capacity = 2 * scope->capacity + 8;
        $buffer **buffers = __builtin_realloc(scope->buffers, capacity * sizeof *buffers);
        if (buffers) {
            scope->buffers = buffers;
            scope->capacity = capacity;
        }
    }
    $buffer *buffer = scope->count < scope->capacity ? __builtin_calloc(1, sizeof *buffer + size) : NULL;
    if (!buffer) {
        $throwNew(env, "java/lang/OutOfMemoryError", "Cannot allocate a buffer");
        return 0;
    }
    buffer->size = size;
    $memory.used += size + $BUFFER_COST_BYTES;
    scope->buffers[scope->count] = buffer;
    return scope->count++;
}

JNIEXPORT jbyte JNICALL ${symbol("_Buffer", "_get")}(JNIEnv *env, jobject self, jlong number, jint index, jint position) {
    jbyte *byte = $findByte(env, number, index, position);
    return byte ? *byte : 0;
}

JNIEXPORT void JNICALL ${symbol("_Buffer", "_set")}(JNIEnv *env, jobject self, jlong number, jint index, jint position, jbyte value) {
    jbyte *byte = $findByte(env, number, index, position);
    if (byte) *byte = value;
}

JNIEXPORT void JNICALL ${symbol("_Buffer", "_copyFrom")}(JNIEnv *env, jobject self, jlong number, jint index, jbyteArray source, jint length) {
    $buffer *buffer = $findBuffer(env, number, index);
    if (!buffer) return;
    if (length <= buffer->size) (*env)->GetByteArrayRegion(env, source, 0, length, buffer->bytes);
    else $throwRange(env, "Cannot copy %d bytes to %d bytes", length, buffer->size);
}

JNIEXPORT void JNICALL ${symbol("_Buffer", "_copyInto")}(JNIEnv *env, jobject self, jlong number, jint index, jbyteArray destination, jint length) {
    $buffer *buffer = $findBuffer(env, number, index);
    if (!buffer) return;
    if (buffer->size <= length) (*env)->SetByteArrayRegion(env, destination, 0, buffer->size, buffer->bytes);
    else $throwRange(env, "Cannot copy %d bytes to %d bytes", buffer->size, length);
}
"""
}

internal fun StringBuilder.appendJniMemoryFunction(spec: BindingSpec, names: BridgeNames, function: BoundFunction) {
    val parameters = function.parameters.withIndex()
    fun reject(condition: String, type: String, message: String) = appendRejection(names, function, condition, type, message)

    val signature = listOf("JNIEnv *env", "jobject self", "jlong number") + parameters.flatMap { (i, parameter) ->
        when (parameter) {
            is Value -> listOf("${parameter.type.jni} arg$i")
            is Slice -> listOfNotNull("jlong arg${i}_number", "jint arg${i}_index", "jint arg${i}_offset".takeIf { parameter.hasOffset })
        }
    }
    appendLine("JNIEXPORT ${function.jniResult} JNICALL ${spec.jniSymbol("_call_${function.kotlinName}", "${spec.objectName}\$_Scope")}(")
    appendLine("    ${signature.joinToString()}")
    appendLine(") {")
    appendLine("    if (!${names.findScope}(env, number)) ${function.jniLeave}")
    for ((i) in function.slices) {
        appendLine("    ${names.buffer} *arg$i = ${names.findBuffer}(env, arg${i}_number, arg${i}_index);")
        appendLine("    if (!arg$i) ${function.jniLeave}")
    }
    for ((a, b) in function.exclusivePairs) reject("arg$a == arg$b", "IllegalArgumentException", function.aliasMessage(a, b, "buffers"))
    for ((i, slice) in function.slices.filter { it.value.hasOffset }) {
        reject("arg${i}_offset < 0 || arg${i}_offset > arg$i->size", "IllegalArgumentException", slice.offsetMessage)
    }
    val arguments = parameters.map { (i, parameter) ->
        when {
            parameter is Value -> "(${parameter.type.c})arg$i"
            parameter.hasOffset -> "arg$i->bytes + arg${i}_offset, (size_t)(arg$i->size - arg${i}_offset)"
            else -> "arg$i->bytes, (size_t)arg$i->size"
        }
    } + listOfNotNull(function.returns?.let { "&result" })
    function.returns?.let { appendLine("    ${it.c} result = 0;") }
    appendLine("    int32_t trap = ${names.plain(function)}(${arguments.joinToString()});")
    appendLine("    if (trap) ${names.throwTrap}(env, \"${function.symbol}\", trap);")
    function.returns?.let { appendLine("    return (${it.jni})result;") }
    appendLine("}")
}
