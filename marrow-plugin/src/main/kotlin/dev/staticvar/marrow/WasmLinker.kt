package dev.staticvar.marrow

import java.io.ByteArrayOutputStream
import java.io.File
import org.gradle.process.ExecOperations
import org.gradle.process.ProcessExecutionException

private const val LIBRARIES = "rustc-1.101.0-aarch64-apple-darwin/rustc/lib"
private const val TOOLS = "$LIBRARIES/rustlib/aarch64-apple-darwin/bin"

internal object WasmLinker {
    const val EXECUTABLE = "$TOOLS/gcc-ld/wasm-ld"

    /**
     * LLVM has no macOS archive of this release, and its other archives are much larger than the one of the Rust compiler.
     * Apart from these files, the linker needs only libraries that are a part of macOS.
     */
    val distribution = Distribution(
        tool = "LLD",
        version = "23.1.8",
        host = "macos-arm64",
        url = "https://static.rust-lang.org/dist/2026-12-24/rustc-1.101.0-aarch64-apple-darwin.tar.xz",
        archiveSha256 = "363255fc6383e76914f449499d3262fffa7cedbd1f3141f43a042656372ed1f4",
        files = listOf(EXECUTABLE, "$TOOLS/rust-lld", "$LIBRARIES/libLLVM.dylib"),
        contentSha256 = "eea882eff5eb1ff7ff6f405609bffd031139dd313584331ce7cc9ae9d9289a8f",
        alternative = "set the environment variable BLOOD_WASM_LD to the full path of a wasm-ld",
    )

    /**
     * Whether [linker] can replace the one in [distribution]. LLD cannot always read the output of a newer Clang, so an older
     * linker can fail where that one works.
     */
    fun isReplaceableBy(linker: File, processes: ExecOperations): Boolean {
        val output = ByteArrayOutputStream()
        try {
            processes.exec {
                commandLine(linker, "--version")
                standardOutput = output
                errorOutput = ByteArrayOutputStream()
            }
        } catch (_: ProcessExecutionException) {
            return false
        }
        val version = Regex("LLD (\\d+)").find(output.toString())?.groupValues?.get(1)?.toInt() ?: return false
        return version >= distribution.version.substringBefore('.').toInt()
    }
}
