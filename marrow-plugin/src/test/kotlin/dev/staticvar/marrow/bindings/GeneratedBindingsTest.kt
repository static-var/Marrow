@file:OptIn(ExperimentalPathApi::class)

package dev.staticvar.marrow.bindings

import java.io.File
import java.lang.invoke.MethodType
import java.lang.reflect.Modifier
import java.net.URLClassLoader
import java.util.concurrent.TimeUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import org.gradle.testkit.runner.GradleRunner

private val root = File(System.getProperty("smoke.dir")).apply {
    toPath().deleteRecursively()
    mkdirs()
}

/** Builds real Blood packages and calls them through the generated bindings. Requires an Apple silicon Mac. */
class GeneratedBindingsTest {
    private val lib = root.resolve("lib")
    private val javaHome = File(System.getProperty("java.home"))
    private val clang = listOf(
        "clang", "-O2", "-Wall", "-Wextra", "-Werror", "-Wno-unused-parameter", "-mmacosx-version-min=15.0",
        "-I$javaHome/include", "-I$javaHome/include/darwin",
    )

    @Test fun callsBloodFromTheJvmAndKotlinNative() {
        prepare(marrow, File(System.getProperty("marrow.native")))
        prepare(words, File(resource("words").toURI()), "words_each")
        prepare(probe, File(resource("probe").toURI()))
        prepare(names, File(resource("names").toURI()), "names_bridge__packed_ByteArray")
        prepare(hidden, File(resource("hidden").toURI()))
        prepare(
            taken, File(resource("taken").toURI()),
            "taken_bridge___trap_message", "taken_bridge_divide", "throw_new", "throw_new_", "throw_trap",
        )
        prepare(stdio, File(resource("stdio").toURI()))
        prepare(string, File(resource("string").toURI()))
        prepare(critical, File(resource("critical").toURI()))
        File(resource("smoke").toURI()).copyRecursively(root, overwrite = true)

        // JNI does not check the types of a call, so a wrong signature must fail before the first one.
        gradle("jvmMainClasses")
        assertEquals(
            mapOf(
                "largest" to "()J",
                "sum" to "(BSIJBSIJFDZ)D",
                "halve" to "(F)F",
                "gather" to "([BI[S[I[J[F[D)V",
                "expectLength" to "([BJ)V",
                "echo" to "([B[B)J",
            ),
            nativeMethods("hidden.ULong"),
        )

        val output = gradle("jvmTest", "macosArm64Test")
        assertFalse("WARNING in native method" in output, "-Xcheck:jni reported a problem")
        assertFalse("FATAL ERROR in native method" in output, "-Xcheck:jni reported a problem")
    }

    @Test fun handlesFailuresThatTheJvmAndBloodRarelyReport() {
        prepare(probe, File(resource("probe").toURI()))
        for (name in listOf("allocation_failure", "memory_release", "mixed_access", "trap_message")) {
            assertEquals("ok\n", runHarness(name, probe, "$lib/libprobe_blood.dylib", "-Wl,-rpath,$lib"))
        }
    }

    @Test fun opensSmallArraysAsCriticalOnTheJvmOnly() {
        prepare(critical, File(resource("critical").toURI()))
        assertEquals("critical\n", runHarness("critical_access", critical))
        assertEquals("ordinary\n", runHarness("critical_access", critical, "-D__ANDROID__"))
    }

    @Test fun criticalAccessChangesOnlyTheJniAdapter() {
        val header = resource("headers/marrow.h").readText()
        val selected = marrow.copy(functions = listOf(divide, grayscale.copy(jvmCriticalMaxBytes = 1)))
        val changed = generateBindings(selected, header) - generateBindings(marrow, header).toSet()
        assertEquals(listOf("c/marrow_jni.c"), changed.map { it.path })
    }

    @Test fun cCompilerRejectsAHeaderWithOtherTypes() {
        val directory = root.resolve("other-header")
        val header = resource("headers/marrow.h").readText()
        generateBindings(marrow, header).writeTo(directory)
        val changes = listOf(
            Triple("marrow_divide", "int32_t a", "int64_t a"),
            Triple("marrow_grayscale", "const uint8_t *rgb_ptr", "const int8_t *rgb_ptr"),
            Triple("marrow_grayscale", "uint8_t *gray_ptr", "const uint8_t *gray_ptr"),
        )
        for ((symbol, old, new) in changes) {
            directory.resolve("c/marrow.h").writeText(header.replace(old, new))
            val (exit, output) = execute(clang + listOf("-fsyntax-only", "$directory/c/marrow_jni.c"))
            assertNotEquals(0, exit)
            assertContains(output, "conflicting types for '$symbol'")
        }
    }

    /** Builds the C program [name] with the adapter for [spec] and returns its output. */
    private fun runHarness(name: String, spec: BindingSpec, vararg options: String): String {
        val harness = File.createTempFile(name, null, root).path
        run(clang + listOf(File(resource("$name.c").toURI()).path, "-I${headers(spec)}", source(spec)) + options + listOf("-o", harness))
        return run(listOf(harness))
    }

    private fun gradle(vararg tasks: String) = GradleRunner.create()
        .withProjectDir(root)
        .withTestKitDir(File(System.getProperty("gradle.home")))
        .withArguments(*tasks, "--stacktrace")
        .forwardOutput()
        .build().output

    /** Reads the JVM descriptors without initializing the class, which would load the native libraries. */
    private fun nativeMethods(className: String): Map<String, String> {
        val classes = root.resolve("build/classes/kotlin/jvm/main").toURI().toURL()
        return URLClassLoader(arrayOf(classes), javaClass.classLoader).use { loader ->
            Class.forName(className, false, loader).declaredMethods.filter { Modifier.isNative(it.modifiers) }
                .associate { it.name to MethodType.methodType(it.returnType, it.parameterTypes).toMethodDescriptorString() }
        }
    }

    private fun source(spec: BindingSpec) = root.resolve("generated/${spec.library}/c/${spec.jniLibrary}.c").path

    /** Each library has its own directory, because a header may have the name of a system header that other C code includes. */
    private fun headers(spec: BindingSpec) = root.resolve("headers/${spec.library}")

    /** Builds both Blood libraries, generates the bindings from the emitted header and builds the JNI adapter. */
    private fun prepare(spec: BindingSpec, packageSource: File, vararg excluded: String) {
        val source = root.resolve("blood/${spec.library}")
        packageSource.copyRecursively(source, overwrite = true)
        lib.mkdirs()
        val header = headers(spec).apply { mkdirs() }.resolve(spec.bloodHeader)
        val shared = "$lib/lib${spec.bloodLibrary}.dylib"
        for ((emit, output) in listOf("staticlib" to "$lib/${spec.staticLibrary}", "cdylib" to shared)) {
            run(
                listOf(
                    System.getProperty("blood"), "build", spec.library, "--release", "--target", "macos-arm64",
                    "--emit", emit, "--rt-prefix", spec.runtimePrefix, "--emit-header", header.path, "-o", output,
                ),
                source,
            )
        }
        assertEquals(
            spec.copy(functions = spec.functions.sortedBy { it.symbol }),
            spec.request(excluded.toSet()).resolve(header.readText()),
        )
        generateBindings(spec, header.readText()).writeTo(root.resolve("generated/${spec.library}"))
        run(
            clang + listOf(
                "-dynamiclib", "-I${headers(spec)}", source(spec), shared,
                "-Wl,-rpath,@loader_path", "-o", "$lib/lib${spec.jniLibrary}.dylib",
            ),
        )
    }

    private fun run(command: List<String>, directory: File = root): String {
        val (exit, output) = execute(command, directory)
        assertEquals(0, exit, "${command.joinToString(" ")}\n$output")
        return output
    }

    private fun execute(command: List<String>, directory: File = root): Pair<Int, String> {
        val log = File.createTempFile("command", ".log")
        try {
            val builder = ProcessBuilder(command).directory(directory).redirectErrorStream(true).redirectOutput(log)
            builder.environment() += mapOf("BLOOD_TOOLCHAIN" to "local", "BLOOD_TOOLCHAIN_AUTO" to "0")
            builder.environment() -= "BLOOD_STD_STORE"
            val process = builder.start()
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly()
                error("Timed out: ${command.joinToString(" ")}")
            }
            return process.exitValue() to log.readText()
        } finally {
            log.delete()
        }
    }
}
