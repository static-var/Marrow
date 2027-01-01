package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice

/** The JVM rejects a class if one of its methods needs more. `this` takes one slot, and a `Long` or a `Double` takes two. */
private const val MAX_SLOTS = 255

private val BoundFunction.argumentSlots
    get() = parameters.size + parameters.count { it.hasOffset || it is Value && it.type.storage in setOf(Scalar.INT64, Scalar.DOUBLE) }

/** Whether [appendJniMemoryFunction] has enough slots for the scope and the index of every buffer. */
internal val BoundFunction.hasScopedJniCall get() = 3 + argumentSlots + 2 * slices.size <= MAX_SLOTS

/** The slices that are arrays, for each call through the native method of [appendJvmMixedCalls]. */
internal val BoundFunction.mixedJniCalls get() = listOfNotNull(emptySet<Int>().takeUnless { hasScopedJniCall }) + mixedArraySets

/** One for the scope of the receiver and two for each slice: the scope and the index of a buffer, or 0 and the size of an array. */
private val BoundFunction.numberCount get() = 1 + 2 * slices.size

private val BoundFunction.needsNumberArray get() = 1 + 2 * numberCount + argumentSlots > MAX_SLOTS

/** One native method serves every mixture of arrays and buffers. It gets null in place of an array for each buffer. */
internal fun StringBuilder.appendJvmMixedCalls(function: BoundFunction) {
    val native = "_mix_${function.kotlinName}"
    for (arrays in function.mixedJniCalls) {
        val numbers = listOf("_scope") + function.slices.flatMap { (i, slice) ->
            val name = slice.escapedName
            if (i in arrays) listOf("0", "$name.size.toLong()") else listOf("_buffer($name)._scope", "_buffer($name)._index.toLong()")
        }
        val arguments = function.parameters.withIndex().flatMap { (i, parameter) ->
            val argument = if (parameter is Value || i in arrays) parameter.escapedName else "null"
            listOfNotNull(argument, parameter.offsetName.takeIf { parameter.hasOffset })
        }
        val numberArguments = numbers.joinToString().let { if (function.needsNumberArray) "_longArrayOf($it)" else it }
        appendLine()
        appendLine("        override ${function.memorySignature(arrays)} =")
        appendLine("            $native($numberArguments, ${arguments.joinToString()})")
    }
    val types = (if (function.needsNumberArray) listOf("LongArray") else List(function.numberCount) { "Long" }) +
        function.parameters.flatMap { parameter ->
            listOfNotNull(if (parameter is Value) parameter.type.kotlin else "ByteArray?", "Int".takeIf { parameter.hasOffset })
        }
    appendLine("        @_JvmName(\"$native\")")
    appendLine("        private external fun $native(${types.withIndex().joinToString { (i, type) -> "_arg$i: _$type" }})${function.kotlinResult}")
}

internal fun jniMixedSource(names: BridgeNames): String = names.run {
    """
typedef struct {
    const char *name;
    jbyteArray array;
    jint offset, writable;
    $buffer *buffer;
    jint size, length;
    jbyte *elements, *bytes;
} $slice;

static __attribute__((cold, noinline)) void $throwArgument(JNIEnv *env, const char *format, const char *a, const char *b) {
    char message[256];
    __builtin_snprintf(message, sizeof message, format, a, b);
    $throwNew(env, "java/lang/IllegalArgumentException", message);
}

static int $checkSlices(JNIEnv *env, const jlong *numbers, $slice *slices, jint count) {
    if (!$findScope(env, numbers[0])) return 0;
    for (jint i = 0; i < count; i++) {
        $slice *slice = slices + i;
        jint index_or_size = (jint)numbers[2 * i + 2];
        if (slice->array) {
            slice->size = index_or_size;
        } else {
            slice->buffer = $findBuffer(env, numbers[2 * i + 1], index_or_size);
            if (!slice->buffer) return 0;
            slice->size = slice->buffer->size;
        }
    }
    for (jint i = 0; i < count; i++) {
        for (jint j = i + 1; j < count; j++) {
            $slice *a = slices + i, *b = slices + j;
            if ((!a->writable && !b->writable) || a->buffer != b->buffer || a->size != b->size) continue;
            if (a->array && !(*env)->IsSameObject(env, a->array, b->array)) continue;
            $throwArgument(env, a->array ? "%s and %s must be different arrays" : "%s and %s must be different buffers", a->name, b->name);
            return 0;
        }
    }
    for (jint i = 0; i < count; i++) {
        $slice *slice = slices + i;
        if (slice->offset < 0 || slice->offset > slice->size) {
            $throwArgument(env, "%sOffset is outside %s", slice->name, slice->name);
            return 0;
        }
        slice->length = slice->size - slice->offset;
    }
    return 1;
}

static void $closeSlices(JNIEnv *env, $slice *slices, jint count, jint mode) {
    while (count--) {
        $slice *slice = slices + count;
        if (slice->elements) (*env)->ReleaseByteArrayElements(env, slice->array, slice->elements, slice->writable ? mode : JNI_ABORT);
    }
}

static int $openSlices(JNIEnv *env, const jlong *numbers, $slice *slices, jint count, jbyte *copies) {
    if (!$checkSlices(env, numbers, slices, count)) return 0;
    jint space = $STACK_BYTES;
    for (jint i = 0; i < count; i++) {
        $slice *slice = slices + i;
        slice->bytes = slice->buffer ? slice->buffer->bytes + slice->offset : copies;
        if (slice->buffer || !slice->length) continue;
        if (!slice->writable && slice->length <= space) {
            (*env)->GetByteArrayRegion(env, slice->array, slice->offset, slice->length, copies);
            if (!(*env)->ExceptionCheck(env)) {
                copies += slice->length;
                space -= slice->length;
                continue;
            }
        } else {
            slice->elements = (*env)->GetByteArrayElements(env, slice->array, NULL);
            if (slice->elements) {
                slice->bytes = slice->elements + slice->offset;
                continue;
            }
        }
        $closeSlices(env, slices, count, JNI_ABORT);
        $throwNew(env, "java/lang/OutOfMemoryError", "Cannot access array elements");
        return 0;
    }
    return 1;
}
"""
}

internal fun StringBuilder.appendJniMixedFunction(spec: BindingSpec, names: BridgeNames, function: BoundFunction) {
    val slices = function.slices
    val count = function.numberCount
    val numbers = if (function.needsNumberArray) listOf("jlongArray number_array") else List(count) { "jlong number$it" }
    val signature = listOf("JNIEnv *env", "jobject self") + numbers + function.parameters.withIndex().flatMap { (i, parameter) ->
        listOfNotNull("${if (parameter is Value) parameter.type.jni else "jbyteArray"} arg$i", "jint arg${i}_offset".takeIf { parameter.hasOffset })
    }
    appendLine("JNIEXPORT ${function.jniResult} JNICALL ${spec.jniSymbol("_mix_${function.kotlinName}", "${spec.objectName}\$_Scope")}(")
    appendLine("    ${signature.joinToString()}")
    appendLine(") {")
    if (function.needsNumberArray) {
        appendLine("    jlong numbers[$count];")
        appendLine("    (*env)->GetLongArrayRegion(env, number_array, 0, $count, numbers);")
        appendLine("    if ((*env)->ExceptionCheck(env)) ${function.jniLeave}")
    } else {
        appendLine("    const jlong numbers[] = {${List(count) { "number$it" }.joinToString()}};")
    }
    appendLine("    ${names.slice} slices[] = {")
    for ((i, slice) in slices) {
        val offset = if (slice.hasOffset) ", .offset = arg${i}_offset" else ""
        val writable = if (slice is WriteSlice) ", .writable = 1" else ""
        appendLine("        {.name = \"${slice.name}\", .array = arg$i$offset$writable},")
    }
    appendLine("    };")
    appendLine("    jbyte copies[$STACK_BYTES];")
    appendLine("    if (!${names.openSlices}(env, numbers, slices, ${slices.size}, copies)) ${function.jniLeave}")
    val arguments = function.parameters.mapIndexed { i, parameter ->
        val slice = slices.indexOfFirst { it.index == i }
        if (parameter is Value) "(${parameter.type.c})arg$i" else "slices[$slice].bytes, (size_t)slices[$slice].length"
    } + listOfNotNull(function.returns?.let { "&result" })
    function.returns?.let { appendLine("    ${it.c} result = 0;") }
    appendLine("    int32_t trap = ${names.plain(function)}(${arguments.joinToString()});")
    appendLine("    if (trap) ${names.throwTrap}(env, \"${function.symbol}\", trap);")
    appendLine("    ${names.closeSlices}(env, slices, ${slices.size}, 0);")
    function.returns?.let { appendLine("    return (${it.jni})result;") }
    appendLine("}")
}
