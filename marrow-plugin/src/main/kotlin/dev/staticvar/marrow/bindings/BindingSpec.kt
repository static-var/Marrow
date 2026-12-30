package dev.staticvar.marrow.bindings

import java.io.Serializable

/**
 * The exported Blood functions to bind, and the names of everything generated for them.
 *
 * Every native name derives from [library], so two libraries can live in one application.
 */
data class BindingSpec(
    val library: String,
    val kotlinPackage: String,
    val objectName: String,
    val functions: List<BoundFunction>,
) : Serializable {
    /** Pass to `blood build --rt-prefix`. */
    val runtimePrefix get() = "${library}_rt"

    /** File name for `blood build --emit-header`. */
    val bloodHeader get() = "$library.h"

    /** File name of the archive that the cinterop definition embeds. */
    val staticLibrary get() = "lib$library.a"

    /** `System.loadLibrary` name of the Blood shared library. */
    val bloodLibrary get() = "${library}_blood"

    /** `System.loadLibrary` name of the compiled JNI adapter. */
    val jniLibrary get() = "${library}_jni"

    internal val bloodDylib get() = "lib$bloodLibrary.dylib"
    internal val jniDylib get() = "lib$jniLibrary.dylib"
    internal val bridgePrefix get() = "${library}_bridge"
    internal val cinteropPackage get() = "$kotlinPackage.c"

    init {
        require(library.matches(Regex("[a-z][a-z0-9_]*"))) {
            "Library name '$library' must start with a lowercase letter and use lowercase letters, digits and underscores"
        }
        kotlinPackage.split('.').forEach { requireKotlinName(it, "Package segment") }
        requireKotlinName(objectName, "Object name")
        require(functions.isNotEmpty()) { "Select at least one function to bind in '$library'" }
        requireUnique(functions.map { it.kotlinName }, "Kotlin function name", library)
    }
}

/** One selected export. Parameter names, types and order must match the declaration in the emitted header. */
data class BoundFunction(
    val symbol: String,
    val kotlinName: String,
    val parameters: List<Parameter>,
    val returns: Scalar? = null,
) : Serializable {
    init {
        requireIdentifier(symbol, "Symbol")
        requireKotlinName(kotlinName, "Function name")
        parameters.forEach { requireIdentifier(it.name, "Parameter name") }
        requireUnique(
            parameters.flatMap { if (it.hasOffset) listOf(it.name, it.offsetName) else listOf(it.name) },
            "Parameter name",
            symbol,
        )
    }
}

sealed interface Parameter : Serializable {
    /**
     * The name in the emitted header. A slice named `text` appears there as `text_ptr, text_len`.
     * Blood renames C keywords, so `register` in Blood source is `register_` here.
     */
    val name: String

    data class Value(override val name: String, val type: Scalar) : Parameter

    /**
     * A `[u8]` that Blood only reads. With [offset], Kotlin also takes an `Int` named `<name>Offset`
     * and Blood receives the bytes from there to the end of the array.
     */
    data class ReadBytes(override val name: String, val offset: Boolean = false) : Parameter

    /** A `mut [u8]`. It covers a whole array, which no other slice argument may share. */
    data class WriteBytes(override val name: String) : Parameter
}

/** The Blood scalars that Kotlin has too. Blood also exports `f16`, which Kotlin cannot represent. */
enum class Scalar(internal val c: String, internal val jni: String, internal val kotlin: String) {
    INT8("int8_t", "jbyte", "Byte"),
    INT16("int16_t", "jshort", "Short"),
    INT32("int32_t", "jint", "Int"),
    INT64("int64_t", "jlong", "Long"),
    UINT8("uint8_t", "jbyte", "UByte"),
    UINT16("uint16_t", "jshort", "UShort"),
    UINT32("uint32_t", "jint", "UInt"),
    UINT64("uint64_t", "jlong", "ULong"),
    FLOAT("float", "jfloat", "Float"),
    DOUBLE("double", "jdouble", "Double"),
    BOOL("bool", "jboolean", "Boolean"),
}

internal val Parameter.hasOffset get() = this is Parameter.ReadBytes && offset
internal val Parameter.offsetName get() = "${name}Offset"
internal val Parameter.offsetMessage get() = "$offsetName is outside $name"

/** Indexes of slice pairs that must not overlap because Blood writes to at least one of them. */
internal val BoundFunction.exclusivePairs: List<Pair<Int, Int>>
    get() {
        val slices = parameters.indices.filter { parameters[it] !is Parameter.Value }
        return slices.flatMap { a -> slices.filter { it > a }.map { a to it } }
            .filter { (a, b) -> parameters[a] is Parameter.WriteBytes || parameters[b] is Parameter.WriteBytes }
    }

internal fun BoundFunction.aliasMessage(a: Int, b: Int) =
    "${parameters[a].name} and ${parameters[b].name} must be different arrays"

internal const val TRAP_MESSAGE = "Blood runtime trap"

internal val kotlinKeywords = setOf(
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null",
    "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var",
    "when", "while",
)

private fun requireIdentifier(name: String, what: String) =
    require(name.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))) {
        "$what '$name' must start with a letter and use ASCII letters, digits and underscores"
    }

private fun requireKotlinName(name: String, what: String) {
    requireIdentifier(name, what)
    require(name !in kotlinKeywords) { "$what '$name' is a Kotlin keyword" }
}

private fun requireUnique(names: List<String>, what: String, owner: String) {
    val repeated = names.groupBy { it }.filterValues { it.size > 1 }.keys
    require(repeated.isEmpty()) { "$what repeated in '$owner': ${repeated.joinToString()}" }
}
