package dev.staticvar.marrow.bindings

/** The names of everything native that Marrow builds. They all derive from [library], so two libraries can live in one application. */
internal interface LibraryNames {
    val library: String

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

    val wasmModule get() = "$library.wasm"

    val bloodDylib get() = "lib$bloodLibrary.dylib"
    val jniDylib get() = "lib$jniLibrary.dylib"
}

/** All that is known about a Blood package before the compiler writes its header. */
internal data class BloodLibrary(override val library: String) : LibraryNames {
    init {
        requireValidLibrary()
    }
}

/** The names of the native code and of the Kotlin object that calls it. */
internal interface BindingNames : LibraryNames {
    val kotlinPackage: String
    val objectName: String
}

private fun LibraryNames.requireValidLibrary() =
    require(library.matches(Regex("[a-z][a-z0-9_]*"))) {
        "Library name '$library' must start with a lowercase letter and use lowercase letters, digits and underscores"
    }

internal fun BindingNames.requireValidNames() {
    requireValidLibrary()
    kotlinPackage.split('.').forEach { requireKotlinName(it, "Package segment") }
    requireKotlinName(objectName, "Object name")
}

/** The exported Blood functions to bind, and the names of everything generated for them. */
internal data class BindingSpec(
    override val library: String,
    override val kotlinPackage: String,
    override val objectName: String,
    val functions: List<BoundFunction>,
) : BindingNames {
    val bridgePrefix get() = "${library}_bridge"

    /**
     * Kotlin/Native joins this package and a function name with underscores to name a symbol. The length keeps the symbols of
     * two libraries apart, even if the name of one starts with the name of the other.
     */
    val cinteropPackage get() = "$kotlinPackage.c.p${library.length}_$library"

    val memoryFunctions = functions.filter { function ->
        function.slices.isNotEmpty() && function.slices.all { (_, slice) -> slice.element.storage == Scalar.INT8 }
    }
    val hasMemory get() = memoryFunctions.isNotEmpty()

    init {
        requireValidNames()
        require(functions.isNotEmpty()) { "There is no function to bind in '$library'" }
        for ((name, sharing) in functions.groupBy { it.kotlinName }) require(sharing.size == 1) {
            "Kotlin function name '$name' repeated in '$library' for ${sharing.joinToString { it.symbol }}. Set another kotlinName for all but one"
        }
    }
}

/**
 * One selected export. Parameter names, types and order must match the declaration in the emitted header.
 *
 * [text] adds a `String` overload in common Kotlin. The call that takes arrays stays the same.
 *
 * With [jvmCriticalMaxBytes], the JVM adapter opens the arrays as JNI critical arrays if all of them together have at most
 * that many bytes. Android and Kotlin/Native ignore it.
 */
internal data class BoundFunction(
    val symbol: String,
    val kotlinName: String,
    val parameters: List<Parameter>,
    val returns: Scalar? = null,
    val text: TextOverload? = null,
    val jvmCriticalMaxBytes: Int? = null,
) {
    init {
        requireIdentifier(symbol, "Symbol")
        requireKotlinName(kotlinName, "kotlinName")
        parameters.forEach { requireIdentifier(it.name, "Parameter name") }
        // Kotlin/Native cannot take the address of a BooleanArray element.
        for ((_, slice) in slices) require(slice.element != Scalar.BOOL) { "Slice '${slice.name}' in '$symbol' cannot have BOOL elements" }
        requireUnique(
            parameters.flatMap { if (it.hasOffset) listOf(it.name, it.offsetName) else listOf(it.name) },
            "Parameter name",
            symbol,
        )
        when (text) {
            null -> {}
            TextOverload.INPUT -> require(slices.singleOrNull()?.value.isWholeText) {
                "Text input in '$symbol' needs a UINT8 ReadSlice without an offset as the only slice"
            }
            TextOverload.TRANSFORM -> require(
                parameters.size == 2 && parameters[0].isWholeText &&
                    (parameters[1] as? Parameter.WriteSlice)?.element == Scalar.UINT8 && returns == Scalar.UINT64,
            ) { "Text transform in '$symbol' needs a UINT8 ReadSlice without an offset, then a UINT8 WriteSlice, and must return UINT64" }
        }
        require(jvmCriticalMaxBytes == null || slices.isNotEmpty()) { "jvmCritical in '$symbol' needs at least one slice" }
        val textArguments = parameters.count { it !is Parameter.WriteSlice }
        require(text == null || kotlinName != "equals" || textArguments > 1) {
            "Any.equals(Any?) hides the text overload of '$symbol'. Choose another Kotlin name than 'equals'"
        }
        require(!clashesWithInheritedMember) {
            "Every Kotlin or Java object has a function '$kotlinName' with the parameters of '$symbol'. Choose another Kotlin name"
        }
    }
}

/**
 * States that the `[u8]` slices of a function hold UTF-8 text. The header cannot tell text from binary data.
 *
 * The overload throws `CharacterCodingException` for a `String` or a result that is not valid Unicode.
 */
internal enum class TextOverload {
    /** The only slice is a `String`. The scalar parameters and the result do not change. */
    INPUT,

    /**
     * A `([u8], mut [u8]) -> u64` function takes and returns a `String`. Blood writes the result to the start of
     * the output and returns its length in bytes. The output has the size of the encoded input, and a longer
     * result throws `IllegalStateException`.
     */
    TRANSFORM,
}

internal sealed interface Parameter {
    /**
     * The name in the emitted header. A slice named `text` appears there as `text_ptr, text_len`.
     * Blood renames C keywords, so `register` in Blood source is `register_` here.
     */
    val name: String

    data class Value(override val name: String, val type: Scalar) : Parameter

    /**
     * Kotlin passes the array that has the width of [element]. An unsigned element uses the signed array
     * for its raw bits, so `[u8]` is a `ByteArray` and `[u32]` is an `IntArray`.
     */
    sealed interface Slice : Parameter {
        val element: Scalar
    }

    /**
     * A `[T]` that Blood only reads. With [offset], Kotlin also takes an `Int` named `<name>Offset`
     * and Blood receives the elements from there to the end of the array.
     */
    data class ReadSlice(override val name: String, override val element: Scalar, val offset: Boolean = false) : Slice

    /** A `mut [T]`. It covers a whole array, which no other slice argument may share. */
    data class WriteSlice(override val name: String, override val element: Scalar) : Slice
}

/** The Blood scalars that Kotlin has too. Blood also exports `f16`, which Kotlin cannot represent. */
internal enum class Scalar(val c: String, val jni: String, val kotlin: String) {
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

/** The scalar that Kotlin and JNI arrays store for this element. */
internal val Scalar.storage
    get() = when (this) {
        Scalar.UINT8 -> Scalar.INT8
        Scalar.UINT16 -> Scalar.INT16
        Scalar.UINT32 -> Scalar.INT32
        Scalar.UINT64 -> Scalar.INT64
        else -> this
    }

/** Whether Kotlin/Native receives the result and the trap code in one 64-bit value. */
internal val BoundFunction.returnsPacked
    get() = when (returns) {
        null, Scalar.INT64, Scalar.UINT64, Scalar.DOUBLE -> false
        else -> true
    }

/** Whether this function clashes with or overrides one from `Any` or `java.lang.Object`. The JVM ignores the sign of a type. */
private val BoundFunction.clashesWithInheritedMember: Boolean
    get() {
        val types = parameters.map { (it as? Parameter.Value)?.type?.storage }
        return when (kotlinName) {
            "toString", "hashCode" -> types.isEmpty()
            "notify", "notifyAll", "finalize" -> types.isEmpty() && returns == null
            "wait" -> returns == null &&
                types in listOf(emptyList(), listOf(Scalar.INT64), listOf(Scalar.INT64, Scalar.INT32))
            else -> false
        }
    }

private val Parameter?.isWholeText get() = this is Parameter.ReadSlice && element == Scalar.UINT8 && !offset
internal val Parameter.hasOffset get() = this is Parameter.ReadSlice && offset
internal val Parameter.offsetName get() = "${name}Offset"
internal val Parameter.offsetMessage get() = "$offsetName is outside $name"

internal val BoundFunction.slices: List<IndexedValue<Parameter.Slice>>
    get() = parameters.withIndex().mapNotNull { (i, parameter) -> (parameter as? Parameter.Slice)?.let { IndexedValue(i, it) } }

/**
 * Indexes of slice pairs that must not overlap because Blood writes to at least one of them.
 * Slices with different storage cannot be the same array, and Kotlin does not compile that comparison.
 */
internal val BoundFunction.exclusivePairs: List<Pair<Int, Int>>
    get() = slices.flatMap { a -> slices.filter { it.index > a.index }.map { a to it } }
        .filter { (a, b) -> a.value is Parameter.WriteSlice || b.value is Parameter.WriteSlice }
        .filter { (a, b) -> a.value.element.storage == b.value.element.storage }
        .map { (a, b) -> a.index to b.index }

internal fun BoundFunction.aliasMessage(a: Int, b: Int, kind: String = "arrays") =
    "${parameters[a].name} and ${parameters[b].name} must be different $kind"

/** The size of the C buffer for the description of a trap. A longer description loses its end. */
internal const val TRAP_MESSAGE_BYTES = 256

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
