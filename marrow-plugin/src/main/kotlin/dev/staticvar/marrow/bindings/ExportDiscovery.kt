package dev.staticvar.marrow.bindings

import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import java.io.Serializable

/**
 * Binds every export of a Blood package except [excluded]. Both [settings] and [excluded] name exports by their C symbols.
 * A header may lack an excluded export, because Blood can export a function for some targets only.
 */
internal data class BindingRequest(
    override val library: String,
    override val kotlinPackage: String,
    override val objectName: String = defaultObjectName(library),
    val settings: Map<String, ExportSettings> = emptyMap(),
    val excluded: Set<String> = emptySet(),
) : BindingNames {
    init {
        requireValidNames()
        val both = settings.keys intersect excluded
        require(both.isEmpty()) { "Exports of '$library' have settings but are also excluded: ${both.joinToString()}" }
    }
}

/** What the header cannot tell about one export. */
internal data class ExportSettings(
    /** The default is the symbol in lower camel case, without the library prefix if it has one. */
    val kotlinName: String? = null,
    val text: TextOverload? = null,
    /** Names of the slices that get [ReadSlice.offset]. */
    val offsets: Set<String> = emptySet(),
    /** See [BoundFunction.jvmCriticalMaxBytes]. */
    val jvmCriticalMaxBytes: Int? = null,
) : Serializable

/**
 * Reads the exports from [header], the text that `blood build --emit-header` wrote for the library.
 * With [web], it is the header of the WebAssembly module, which does not declare the Blood runtime.
 *
 * Throws [IllegalArgumentException] with every export that needs a decision. It never leaves out an export silently.
 * The functions are in the order of their symbols, so equal specs mean that two targets have the same exports.
 */
internal fun BindingRequest.resolve(header: String, web: Boolean = false): BindingSpec {
    val exports = if (web) readDeclarations(header) else readExports(header)
    val symbols = exports.map { it.symbol }.toSet()
    val problems = (settings.keys - symbols).map { "$it: this symbol has settings, but the Blood header does not export it" }.toMutableList()
    val functions = exports.filter { it.symbol !in excluded }.sortedBy { it.symbol }.mapNotNull { export ->
        try {
            bind(export)
        } catch (problem: IllegalArgumentException) {
            problems += "${export.symbol}: ${problem.message}\n    ${export.declaration}"
            null
        }
    }
    require(problems.isEmpty()) { "Marrow cannot bind '$library':\n${problems.joinToString("\n") { "  $it" }}" }
    return BindingSpec(library, kotlinPackage, objectName, functions)
}

/**
 * Fails unless [other], the exports of another target, has the functions of this spec. All targets share the Kotlin code
 * and the C declarations that Marrow generates from this spec.
 */
internal fun BindingSpec.checkSameExports(other: BindingSpec) {
    val expected = declarations
    val found = other.declarations
    val problems = (expected.keys + found.keys).sorted().filter { expected[it] != found[it] }.map {
        "  $it\n    shared bindings: ${expected[it] ?: "no such export"}\n    this target:     ${found[it] ?: "no such export"}"
    }
    require(problems.isEmpty()) {
        "The Blood exports of '$library' differ between targets:\n${problems.joinToString("\n")}\n" +
            "Export the same functions for every target, or exclude the symbols"
    }
}

/**
 * Fails if another package declares a function of this one. [headers] has the headers of all packages for one target, by library.
 * Excluded exports count too, because the Blood libraries contain them and one binary can link the libraries of all packages.
 */
internal fun LibraryNames.checkDistinctExports(headers: Map<String, String>) {
    val own = readDeclarations(headers.getValue(library)).map { it.symbol }.toSet()
    val problems = (headers - library).flatMap { (other, header) ->
        BloodLibrary(other).readDeclarations(header).filter { it.symbol in own }.map { "  ${it.symbol}: also in '$other'" }
    }
    require(problems.isEmpty()) {
        "Other Blood packages of this module export the same C symbols as '$library':\n${problems.joinToString("\n")}\n" +
            "Export each symbol from one package only. exclude does not remove a symbol from a Blood library"
    }
}

private val BindingSpec.declarations get() = functions.associate { it.symbol to it.declaration }

private class Export(val declaration: String, val returns: String, val symbol: String, val arguments: String)

/** Struct or union fields. The only parentheses are those of `_Alignas`, so this cannot match a function. */
private const val FIELDS = """([\w *;\[\]\n]++|(?<=_Alignas)\(\d+\))*+"""

/**
 * Everything in the header that is not a function: comments, directives, and the types that exports use.
 * A pattern matches only whole declarations that Blood writes, so a function next to or inside one stays in the text.
 */
private val notFunctions = Regex(
    listOf(
        """/\*[\s\S]*?\*/""",
        """^#.*$""",
        """^extern "C" \{$""",
        """^\}$""",
        """^enum \{\n[\w =,\n]*\};$""",
        """^typedef (struct|union) [^;{}\n]*\{\n$FIELDS((?<=union )\{\n$FIELDS\} payload;\n)?\} \w+;$""",
        """^typedef [^;\n]*;$""",
        """^(_Static_assert|static_assert)\([^;\n]*\);$""",
    ).joinToString("|"),
    RegexOption.MULTILINE,
)
private val function = Regex("""extern ([\w *]*[ *])(\w+)\(([^()]*)\);""")

/** Blood writes one declaration per line. Any other text may hide an export, so it is an error. */
private fun LibraryNames.readDeclarations(header: String): List<Export> {
    val lines = header.replace(notFunctions, "").lines().filter(String::isNotBlank)
    val declarations = lines.map { line ->
        val match = requireNotNull(function.matchEntire(line)) { "Marrow cannot read this line in the Blood header for '$library': $line" }
        val (returns, symbol, arguments) = match.destructured
        Export(line, returns.trim(), symbol, arguments)
    }
    val repeated = declarations.groupBy { it.symbol }.filterValues { it.size > 1 }.keys
    require(repeated.isEmpty()) { "The Blood header for '$library' repeats declarations: ${repeated.joinToString()}" }
    return declarations
}

/** The functions in [header] that do not belong to the Blood runtime. */
private fun LibraryNames.readExports(header: String): List<Export> {
    val (runtime, exports) = readDeclarations(header).partition { it.symbol in runtimeDeclarations }
    val missing = runtimeDeclarations.values - runtime.map { it.declaration }.toSet()
    require(missing.isEmpty()) { "The Blood header for '$library' does not have these runtime declarations:\n${missing.joinToString("\n")}" }
    return exports
}

private fun BindingRequest.bind(export: Export): BoundFunction {
    require(!export.symbol.startsWith("${runtimePrefix}_")) {
        "Blood reserves this name for its runtime. Rename the export or add ${export.exclusion}"
    }
    val returns = if (export.returns == "void") null else scalar(export.returns) ?: export.unsupported("result '${export.returns}'")
    val parameters = export.readParameters()
    val settings = settings[export.symbol] ?: ExportSettings()
    val unknown = settings.offsets - parameters.filterIsInstance<ReadSlice>().map { it.name }.toSet()
    require(unknown.isEmpty()) { "only a slice that Blood reads can have an offset, not ${unknown.joinToString()}" }

    val function = try {
        BoundFunction(
            export.symbol,
            settings.kotlinName ?: defaultKotlinName(export.symbol),
            parameters.map { if (it is ReadSlice && it.name in settings.offsets) it.copy(offset = true) else it },
            returns,
            settings.text,
            settings.jvmCriticalMaxBytes,
        )
    } catch (problem: IllegalArgumentException) {
        throw IllegalArgumentException("${problem.message}. Change its settings or add ${export.exclusion}", problem)
    }
    if (function.declaration != export.declaration) export.unsupported("layout of this declaration")
    return function
}

private val Export.exclusion get() = "exclude(\"$symbol\")"

private fun Export.unsupported(part: String): Nothing =
    throw IllegalArgumentException("Marrow does not support the $part. Add $exclusion")

private val slicePointer = Regex("""(const )?(\w+) \*(\w+)_ptr""")

private fun Export.readParameters(): List<Parameter> {
    if (arguments == "void") return emptyList()
    val remaining = ArrayDeque(arguments.split(", "))
    return buildList {
        while (remaining.isNotEmpty()) {
            val argument = remaining.removeFirst()
            val slice = readSlice(argument, remaining.firstOrNull())
            if (slice != null) remaining.removeFirst()
            add(slice ?: readValue(argument) ?: unsupported("argument '$argument'"))
        }
    }
}

private val scalarArgument = Regex("""(\w+) (\w+)""")

private fun readValue(argument: String): Value? {
    val (type, name) = scalarArgument.matchEntire(argument)?.destructured ?: return null
    return scalar(type)?.let { Value(name, it) }
}

/** A slice is a pointer and the length that follows it. A pointer without its length is something else. */
private fun readSlice(pointer: String, length: String?): Parameter.Slice? {
    val (const, type, name) = slicePointer.matchEntire(pointer)?.destructured ?: return null
    if (length != "size_t ${name}_len") return null
    val element = scalar(type) ?: return null
    return if (const.isEmpty()) WriteSlice(name, element) else ReadSlice(name, element)
}

private fun scalar(c: String) = Scalar.entries.find { it.c == c }

/** The name of the generated object for a Blood package: `image_processor` becomes `ImageProcessor`. */
internal fun defaultObjectName(library: String): String = library.toPascalCase()

private fun BindingNames.defaultKotlinName(symbol: String): String =
    symbol.removePrefix("${library}_").toPascalCase().replaceFirstChar(Char::lowercaseChar)

private fun String.toPascalCase() =
    split('_').filter(String::isNotEmpty).joinToString("") { word -> word.replaceFirstChar(Char::uppercaseChar) }
