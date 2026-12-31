package dev.staticvar.marrow.bindings

import java.io.File

/** [path] starts with one of the [GeneratedDirectories]. */
internal data class GeneratedFile(val path: String, val content: String)

internal object GeneratedDirectories {
    /** Kotlin for the common source set. */
    const val COMMON = "common"

    /** Kotlin for Android, or for a JVM that finds the libraries on `java.library.path`. */
    const val JNI = "jni"

    /** Kotlin for a JVM on macOS ARM64 that loads the libraries from resources next to the class. */
    const val JVM = "jvm"

    /** Kotlin for the Kotlin/Native source set. */
    const val NATIVE = "native"

    /** The JNI source, the header that both adapters share, and the cinterop definition. */
    const val C = "c"

    /** Kotlin for a Kotlin/JS source set. */
    const val JS = "js"

    /** Kotlin for a Kotlin/Wasm source set that runs in a JavaScript host. */
    const val WASM_JS = "wasmJs"
}

/** Generates the Kotlin code that all targets share. */
internal fun commonBindings(spec: BindingSpec) = GeneratedFile("${GeneratedDirectories.COMMON}/${spec.kotlinFile}", commonKotlin(spec))

/** Generates the Kotlin code for the js and wasmJs targets. Both contain [wasm], the module that Blood builds for the web. */
internal fun webBindings(spec: BindingSpec, wasm: ByteArray) = listOf(
    GeneratedFile("${GeneratedDirectories.JS}/${spec.kotlinFile}", webKotlin(spec, wasm, wasmJs = false)),
    GeneratedFile("${GeneratedDirectories.WASM_JS}/${spec.kotlinFile}", webKotlin(spec, wasm, wasmJs = true)),
)

/**
 * Generates the bindings for [spec], without those of [webBindings].
 *
 * [header] is the text that `blood build --emit-header` wrote for the library.
 * Throws [IllegalArgumentException] if it does not declare every selected function exactly as specified.
 * The C helpers use no name in [excluded], because the header of another target can declare it.
 */
internal fun generateBindings(spec: BindingSpec, header: String, excluded: Set<String> = emptySet()): List<GeneratedFile> {
    checkDeclarations(spec, header)
    val names = bridgeNames(spec, header, excluded)
    return listOf(
        commonBindings(spec),
        GeneratedFile("${GeneratedDirectories.JNI}/${spec.kotlinFile}", jniKotlin(spec)),
        GeneratedFile("${GeneratedDirectories.JVM}/${spec.kotlinFile}", jvmKotlin(spec)),
        GeneratedFile("${GeneratedDirectories.NATIVE}/${spec.kotlinFile}", nativeKotlin(spec, names)),
        GeneratedFile("${GeneratedDirectories.C}/${spec.bridgePrefix}.h", bridgeHeader(spec, names)),
        GeneratedFile("${GeneratedDirectories.C}/${spec.jniLibrary}.c", jniSource(spec, names)),
        GeneratedFile("${GeneratedDirectories.C}/${spec.library}.def", cinteropDefinition(spec, names)),
    )
}

private val BindingSpec.kotlinFile get() = "${kotlinPackage.replace('.', '/')}/$objectName.kt"

/** Writes the files. It does not remove files from an earlier spec. */
internal fun List<GeneratedFile>.writeTo(directory: File) = forEach {
    val file = directory.resolve(it.path)
    file.parentFile.mkdirs()
    file.writeText(it.content)
}

/** Blood writes one `extern` declaration per line. Any other layout fails here as a mismatch. */
internal fun checkDeclarations(spec: BindingSpec, header: String) {
    val declarations = header.lines().filter { it.startsWith("extern ") }
    val expected = spec.functions.map { it.symbol to it.declaration } +
        (spec.trapCode to spec.trapCodeDeclaration) + (spec.trapText to spec.trapTextDeclaration)
    val problems = expected.mapNotNull { (symbol, declaration) ->
        val found = declarations.filter { Regex("\\b$symbol\\(").containsMatchIn(it) }
        if (found == listOf(declaration)) return@mapNotNull null
        "  expected: $declaration\n  found:    ${found.joinToString().ifEmpty { "no declaration of $symbol" }}"
    }
    require(problems.isEmpty()) {
        "The Blood header for '${spec.library}' does not match the binding spec:\n${problems.joinToString("\n")}"
    }
}
