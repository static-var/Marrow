@file:OptIn(ExperimentalPathApi::class)

package dev.staticvar.marrow

import dev.staticvar.marrow.bindings.resource
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Tag

private const val OTHER_VERSION = "9.9.9"

/** A Gradle user home that only these tests use. It reads downloaded dependencies from the real one. */
private val gradleHome = File(System.getProperty("consumer.gradle.home")).apply {
    resolve("caches/marrow").toPath().deleteRecursively()
}
private val dependencyCache = "GRADLE_RO_DEP_CACHE" to "${System.getProperty("gradle.home")}/caches"

/** Hides the tools that only some computers have, such as a `wasm-ld`. */
private val withoutTools = mapOf("PATH" to "/usr/bin:/bin")

private val root = File(System.getProperty("consumer.dir")).apply {
    toPath().deleteRecursively()
}

/** Applies the published plugin by its exact version in a project that has nothing else from this repository. Requires an Apple silicon Mac. */
class MarrowPluginTest {
    private val buildScript = root.resolve("build.gradle.kts")
    private val workspace = root.resolve("workspace.blood")
    private val manifest = root.resolve("blood/package.blood")
    private val lockFile = root.resolve("package.lock")
    private val linked = root.resolve("linked")
    private val toolchains = gradleHome.resolve("caches/marrow/blood")
    private val linkers = gradleHome.resolve("caches/marrow/lld")
    private val fullJdk = File(System.getProperty("java.home"))
    private var environment = emptyMap<String, String>()

    /** The Blood release of the plugin that the consumer applies. */
    private var bloodVersion = Release.bloodVersion

    @BeforeTest fun restoreConsumer() {
        for (path in listOf("build", "src", "blood", "std", "linked", "libs", "remote", "konan", "jdk", "client", "app", "umbrella", "tools", "kotlin-js-store")) root.resolve(path).toPath().deleteRecursively()
        workspace.delete()
        lockFile.delete()
        File(resource("consumer").toURI()).copyRecursively(root, overwrite = true)
        File(resource("probe").toURI()).copyRecursively(root.resolve("blood"), overwrite = true)
        buildScript.edit("MARROW_VERSION", Release.pluginVersion)
        root.resolve("settings.gradle.kts").edit("MARROW_REPOSITORY", System.getProperty("plugin.repository"))
    }

    @Test fun needsTheExactPluginVersion() {
        gradle("help", "--offline").build()
        val missing = "${Release.bloodVersion}-$OTHER_VERSION"
        buildScript.edit("version \"${Release.pluginVersion}\"", "version \"$missing\"")
        val output = gradle("help", "--offline").buildAndFail().output
        assertContains(output, "Plugin [id: 'dev.staticvar.marrow', version: '$missing'] was not found")
    }

    @Test fun testsAndRunsFromTheJarAndThenHasNothingToDo() {
        val tasks = arrayOf("jvmTest", "macosArm64Test", "runFromJar", "--configuration-cache")
        assertContains(gradle(*tasks).build().output, "quotient 7")

        val again = gradle(*tasks).build()
        val finished = listOf(
            "buildBloodJvm", "buildBloodMacos", "generateMarrowBindings", "checkMarrowBindingsJvm", "checkMarrowBindingsMacos",
            "linkJniJvm", "jvmTest", "macosArm64Test",
        )
        for (task in finished) assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(task), task)
    }

    @Test fun helpersInThePackageOfTheBindingsDoNotReplaceKotlinFunctions() {
        File(resource("helpers").toURI()).copyRecursively(root, overwrite = true)
        assertContains(gradle("runFromJar").build().output, "quotient 7")
    }

    @Test fun findsJniHeadersIfTheJdkOfGradleHasNone() {
        val run = arrayOf("runFromJar", *withoutJniHeaders(), "--configuration-cache")
        assertContains(gradle(*run).buildAndFail().output, "Install a full JDK or set marrow.jdkHome")

        val detected = arrayOf(*run, "-Porg.gradle.java.installations.paths=$fullJdk")
        assertContains(gradle(*detected).build().output, "quotient 7")
        val again = gradle(*detected).build()
        assertContains(again.output, "Reusing configuration cache.")
        assertEquals(TaskOutcome.UP_TO_DATE, again.outcome("linkJniJvm"))
    }

    @Test fun usesOnlyTheJdkThatTheBuildSelects() {
        val selected = root.resolve("jdk/selected")
        val headers = selected.resolve("include")
        val link = arrayOf("linkJniJvm", "-Pmarrow.jdkHome=jdk/selected", "--configuration-cache")
        val incomplete = "marrow.jdkHome is $selected, but"
        headers.mkdirs()
        fullJdk.resolve("include/jni.h").copyTo(headers.resolve("jni.h"))
        assertContains(gradle(*link).buildAndFail().output, incomplete)
        gradle("buildBloodJvm", "compileKotlinMacosArm64", *link.drop(1).toTypedArray()).build()

        fullJdk.resolve("include/darwin/jni_md.h").copyTo(headers.resolve("darwin/jni_md.h"))
        assertEquals(TaskOutcome.SUCCESS, gradle(*link, *withoutJniHeaders()).build().outcome("linkJniJvm"))
        headers.resolve("jni.h").delete()
        val output = gradle(*link, *withoutJniHeaders()).buildAndFail().output
        assertContains(output, "Reusing configuration cache.")
        assertContains(output, incomplete)

        // The build script takes priority over the Gradle property.
        buildScript.edit("marrow {\n", "marrow {\n    jdkHome = file(\"$fullJdk\")\n")
        assertEquals(TaskOutcome.SUCCESS, gradle(*link, *withoutJniHeaders()).build().outcome("linkJniJvm"))
    }

    @Test fun hostTestsOfAnotherAndroidModuleCallBlood() {
        addAndroidModule("client", tests = "src/commonTest")
        val test = arrayOf(":client:testAndroidHostTest", "--configuration-cache")
        assertEquals(TaskOutcome.SUCCESS, gradle(*test).build().outcome("client:testAndroidHostTest"))
        val again = gradle(*test).build()
        assertContains(again.output, "Reusing configuration cache.")
        assertEquals(TaskOutcome.UP_TO_DATE, again.outcome("client:testAndroidHostTest"))

        root.resolve("blood/probe.blood").edit("probe_shadow / probe_rt_last_trap_code", "probe_shadow - probe_rt_last_trap_code")
        assertEquals(TaskOutcome.FAILED, gradle(*test).buildAndFail().outcome("client:testAndroidHostTest"))
    }

    @Test fun needsTheAndroidNdkThatTheBuildSelects() {
        addAndroidModule("client", tests = "src/commonTest")
        val build = arrayOf("linkJniAndroid", "-Pmarrow.ndkVersion=$OTHER_VERSION", "--configuration-cache")
        gradle("help", *build.drop(1).toTypedArray()).build()
        val output = gradle(*build).buildAndFail().output
        assertContains(output, "Marrow needs the Android NDK $OTHER_VERSION")
        assertContains(output, "sdkmanager \"ndk;$OTHER_VERSION\"")
        assertContains(output, "marrow.ndkVersion")

        // The build script takes priority over the Gradle property.
        buildScript.edit("marrow {\n", "marrow {\n    ndkVersion = \"30.0.16248370\"\n")
        assertEquals(TaskOutcome.SUCCESS, gradle(*build).build().outcome("linkJniAndroid"))
    }

    @Test fun androidAppUsesTheMacosLibrariesOnlyInHostTests() {
        addAndroidModule("app", tests = "src/test")
        val assembled = gradle(":app:assembleDebug", *withoutJniHeaders()).build()
        for (task in listOf("buildBloodJvm", "linkJniJvm")) assertEquals(null, assembled.outcome(task), task)
        val apk = ZipFile(root.resolve("app/build/outputs/apk/debug/app-debug.apk")).use { zip -> zip.entries().toList().map { it.name } }
        assertEquals(
            listOf("lib/arm64-v8a/libprobe_blood.so", "lib/arm64-v8a/libprobe_jni.so"),
            apk.filter { it.endsWith(".so") || it.endsWith(".dylib") }.sorted(),
        )

        environment = emptyMap()
        assertEquals(TaskOutcome.SUCCESS, gradle(":app:testDebugUnitTest").build().outcome("app:testDebugUnitTest"))
    }

    @Test fun changedBloodCodeRunsTheTestsAgain() {
        gradle("jvmTest", "macosArm64Test").build()
        root.resolve("blood/probe.blood").edit("probe_shadow / probe_rt_last_trap_code", "probe_shadow - probe_rt_last_trap_code")
        val result = gradle("jvmTest", "macosArm64Test", "--continue").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.outcome("jvmTest"))
        assertEquals(TaskOutcome.FAILED, result.outcome("macosArm64Test"))
    }

    @Test fun changedWorkspaceDependencyChangesTheResult() {
        writeWorkspace()
        val run = arrayOf("runFromJar", "--configuration-cache")
        assertContains(gradle(*run).build().output, "quotient 7")
        toolchains.toPath().deleteRecursively()
        assertEquals(TaskOutcome.UP_TO_DATE, gradle(*run, archive = null).build().outcome("buildBloodJvm"))
        assertFalse(toolchains.exists())

        root.resolve("libs/deep/deep.blood").edit("{ 0 }", "{ 1 }")
        assertContains(gradle(*run).build().output, "quotient 8")
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        root.resolve("libs/shared/shared.blood").edit("deep.base()", "deep.base() + 1")
        assertContains(gradle(*run).build().output, "quotient 9")
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())

        // The package does not depend on this member.
        root.resolve("libs/other/other.blood").appendText("// changed\n")
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
    }

    @Test fun changedLockFileOfAWorkspaceRunsBloodAgain() {
        writeWorkspace()
        buildBlood()
        lockFile.writeText("Lock {\n  deps: []\n}\n")
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        lockFile.writeText("unreadable\n")
        assertContains(gradle("buildBloodJvm").buildAndFail().output, "package.lock: 1:1: expected Lock")
    }

    @Test fun runsBloodEachTimeIfADependencyContainsAGradleProject() {
        writeWorkspace()
        root.resolve("libs/shared/build.gradle.kts").writeText("")
        val run = arrayOf("runFromJar", "--configuration-cache")
        assertContains(gradle(*run).build().output, "quotient 7")
        val again = gradle(*run).build()
        assertEquals(TaskOutcome.SUCCESS, again.outcome("buildBloodJvm"))
        assertEquals(TaskOutcome.UP_TO_DATE, again.outcome("linkJniJvm"))
        root.resolve("libs/shared/shared.blood").edit("deep.base()", "deep.base() + 1")
        assertContains(gradle(*run).build().output, "quotient 8")
    }

    @Test fun standardLibraryCanBeAnExplicitDependency() {
        writeWorkspace()
        val shared = root.resolve("libs/shared/package.blood")
        for (file in listOf(manifest, shared)) file.edit("deps: [", "deps: [Dep { name: \"std\" }, ")
        assertContains(gradle("runFromJar").build().output, "quotient 7")
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        root.resolve("libs/deep/deep.blood").edit("{ 0 }", "{ 1 }")
        assertContains(gradle("runFromJar").build().output, "quotient 8")

        val std = root.resolve("std")
        writeStandardLibrary(std)
        assertLocked("Blood would use the standard library in $std")
        std.toPath().deleteRecursively()

        // Every other package from outside the workspace needs an entry in the lock file.
        shared.edit("name: \"std\"", "name: \"toml\", source: .Blood")
        assertContains(gradle("buildBloodJvm").buildAndFail().output, "package 'toml' not found in package.lock or workspace")
    }

    @Test fun symbolicLinkInAWorkspaceDependencyRunsBloodAgain() {
        writeWorkspace()
        val shared = root.resolve("libs/shared")
        val nested = shared.resolve("nested/package.blood")
        nested.parentFile.mkdirs()
        nested.writeText("Package {\n    name: \"nested\"\n}\n")
        buildBlood()
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())

        val link = shared.resolve("data")
        for (target in listOf(root.resolve("src"), root.resolve("libs/deep"))) {
            Files.createSymbolicLink(link.toPath(), target.toPath())
            assertRejectsLink(link)
            Files.delete(link.toPath())
            assertEquals(TaskOutcome.SUCCESS, buildBlood())
            assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        }
        for (path in listOf(nested, shared, shared.parentFile)) {
            replaceByLink(path)
            assertRejectsLink(path)
            restoreFromLink(path)
            buildBlood()
            assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        }
    }

    @Test fun removesFilesOfAnEarlierBinding() {
        gradle("jvmJar").build()
        buildScript.edit("consumer.raw", "consumer.renamed")
        // Without an explicit name, the object has the name of the library.
        buildScript.edit("    objectName = \"Raw\"\n", "")
        root.resolve("src/commonMain/kotlin/Division.kt").apply {
            edit("consumer.raw", "consumer.renamed")
            edit("Raw", "Probe")
        }
        gradle("jvmJar").build()

        assertEquals(
            listOf("Bytes", "Memory", "_Body", "_Buffer", "_Scope").map { "consumer/renamed/Probe$$it.class" } +
                listOf("consumer/renamed/Probe.class", "consumer/renamed/libprobe_blood.dylib", "consumer/renamed/libprobe_jni.dylib"),
            jarEntries().filter { "/r" in it && !it.endsWith("/") }.sorted(),
        )
    }

    @Test fun bindsEveryPackageInTheSourceDirectory() {
        writeSiblingPackages()
        // The C helpers of audio_input and audio_input_bridge now have the same name.
        writeSiblingPackage("audio_input_bridge", "value: i32", "value")
        // The text overload of AudioText compiles to a class of its own, next to the object AudioTextKt.
        writeSiblingPackage("audio_text", "bytes: [u8]", "bytes.len().to_i32()")
        writeSiblingPackage("audio_text_kt", "value: i32", "value - 4")
        buildScript.edit(
            "marrow {\n",
            "marrow {\n    bloodPackage(\"audio_input\") { function(\"audio_input_process\") { kotlinName = \"bridge_process\" } }\n" +
                "    bloodPackage(\"audio_text\") { function(\"audio_text_process\") { textInput() } }\n",
        )
        root.resolve("src/commonMain/kotlin/Division.kt").apply {
            edit("AudioInput.process(a)", "AudioInputBridge.process(AudioInput.bridge_process(a))")
            edit(", b)", ", b) * AudioTextKt.process(AudioText.process(\"audio\"))")
        }
        val tasks = arrayOf("jvmTest", "macosArm64Test", "runFromJar", "--configuration-cache")
        assertContains(gradle(*tasks).build().output, "quotient 7")

        val again = gradle(*tasks).build()
        assertContains(again.output, "Reusing configuration cache.")
        for (task in listOf("jvmTest", "macosArm64Test")) assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(task), task)
    }

    @Test fun followsChangedAddedAndRemovedPackages() {
        writeSiblingPackages()
        val main = root.resolve("src/jvmMain/kotlin/Main.kt")
        val division = root.resolve("src/commonMain/kotlin/Division.kt")
        val run = arrayOf("runFromJar", "compileKotlinMacosArm64", "--configuration-cache")
        fun mixerFiles() = jarEntries().filter { "mixer" in it.lowercase() }
        assertContains(gradle(*run).build().output, "quotient 7")

        root.resolve("blood/audio_decoder/audio_decoder.blood").edit("0 - value", "1 - value")
        val changed = gradle(*run).build().output
        assertContains(changed, "Reusing configuration cache.")
        assertContains(changed, "quotient 8")
        assertEquals(emptyList(), mixerFiles())

        val mixer = "\nfun mix(value: Int) = AudioMixer.process(value)\n"
        writeSiblingPackage("audio_mixer", "value: i32", "value * 2")
        division.appendText(mixer)
        main.edit("divide(42, 6)", "mix(divide(42, 6))")
        assertContains(gradle(*run).build().output, "quotient 16")
        assertTrue(mixerFiles().isNotEmpty())

        assertTrue(root.resolve("blood/audio_mixer").deleteRecursively())
        val removed = gradle(*run, "--continue").buildAndFail()
        assertContains(removed.output, "Unresolved reference 'AudioMixer'")
        for (task in listOf("compileKotlinJvm", "compileKotlinMacosArm64")) assertEquals(TaskOutcome.FAILED, removed.outcome(task), task)
        division.edit(mixer, "")
        main.edit("mix(divide(42, 6))", "divide(42, 6)")
        assertContains(gradle(*run).build().output, "quotient 8")
        assertEquals(emptyList(), mixerFiles())
    }

    @Test fun changesTheNamesOfOnePackageOnly() {
        writeSiblingPackages()
        buildScript.edit(
            "marrow {\n",
            """
            marrow {
                bloodPackage("audio_input") {
                    objectName = "Input"
                    function("audio_input_process") { kotlinName = "read" }
                }

            """.trimIndent(),
        )
        root.resolve("src/commonMain/kotlin/Division.kt").edit("AudioInput.process", "Input.read")
        assertContains(gradle("runFromJar").build().output, "quotient 7")
    }

    @Test fun rejectsPackagesThatShareAnObjectName() {
        writeSiblingPackages()
        buildScript.edit("marrow {\n", "marrow {\n    bloodPackage(\"audio_decoder\") { objectName = \"Decoder\" }\n")
        gradle("generateMarrowBindings").build()
        buildScript.edit("\"Decoder\"", "\"AudioInput\"")
        assertContains(gradle("generateMarrowBindings").buildAndFail().output, "AudioInput")
    }

    @Test fun rejectsPackagesThatShareAnExport() {
        writeSiblingPackages()
        val decoder = root.resolve("blood/audio_decoder")
        decoder.resolve("package.blood").edit("audio_decoder_*", "audio_input_process")
        decoder.resolve("audio_decoder.blood").edit("audio_decoder_process", "audio_input_process")
        assertContains(gradle("generateMarrowBindings").buildAndFail().output, "audio_input_process")
        // Each package is valid without the other one.
        assertTrue(root.resolve("blood/audio_input").deleteRecursively())
        gradle("generateMarrowBindings").build()
    }

    @Test fun followsTheExportsWithoutAChangeToTheBuildScript() {
        val blood = root.resolve("blood/probe.blood")
        val main = root.resolve("src/jvmMain/kotlin/Main.kt")
        val run = arrayOf("runFromJar", "--configuration-cache")
        gradle(*run).build()
        fun runAgain() = gradle(*run).build().output.also { assertContains(it, "Reusing configuration cache.") }

        blood.appendText("\n@export(\"probe_add_one\")\npub fn add_one(value: i32) -> i32 { value + 1 }\n")
        main.edit("divide(42, 6)", "consumer.raw.Raw.addOne(41)")
        assertContains(runAgain(), "quotient 42")

        blood.edit("add_one(value: i32) -> i32", "add_one(value: i64) -> i64")
        main.edit("addOne(41)", "addOne(1L shl 40)")
        assertContains(runAgain(), "quotient 1099511627777")

        blood.edit("@export(\"probe_add_one\")\n", "")
        val removed = gradle(*run).buildAndFail()
        assertContains(removed.output, "Reusing configuration cache.")
        assertContains(removed.output, "Unresolved reference 'addOne'")
        main.edit("consumer.raw.Raw.addOne(1L shl 40)", "divide(42, 6)")
        assertContains(runAgain(), "quotient 7")
    }

    @Test fun changedKotlinNamesDoNotRunBloodAgain() {
        gradle("jvmJar").build()
        buildScript.edit("kotlinName = \"divide\"", "kotlinName = \"quotient\"")
        buildScript.edit("marrow {\n", "marrow {\n    exclude(\"probe_other\")\n")
        root.resolve("src/commonMain/kotlin/Division.kt").edit("Raw.divide", "Raw.quotient")
        val result = gradle("runFromJar").build()
        assertContains(result.output, "quotient 7")
        assertEquals(TaskOutcome.UP_TO_DATE, result.outcome("buildBloodJvm"))
        assertEquals(TaskOutcome.SUCCESS, result.outcome("generateMarrowBindings"))
    }

    @Test fun jvmCriticalLimitReachesTheAdapterWithoutRunningBloodAgain() {
        val function = "    function(\"probe_halve_i16\") { jvmCritical(maxBytes = 3) }\n"
        buildScript.edit("marrow {\n", "marrow {\n$function")
        root.resolve("src/jvmMain/kotlin/Main.kt")
            .edit("divide(42, 6)", "ShortArray(1).also { consumer.raw.Raw.halveI16(shortArrayOf(14), it) }.single()")
        val run = arrayOf("runFromJar", "--configuration-cache")
        assertContains(gradle(*run).build().output, "quotient 7")

        buildScript.edit("maxBytes = 3", "maxBytes = 4")
        val result = gradle(*run).build()
        assertContains(result.output, "quotient 7")
        for ((task, outcome) in listOf(
            "buildBloodJvm" to TaskOutcome.UP_TO_DATE, "generateMarrowBindings" to TaskOutcome.SUCCESS, "linkJniJvm" to TaskOutcome.SUCCESS,
        )) assertEquals(outcome, result.outcome(task), task)
        assertEquals(TaskOutcome.UP_TO_DATE, gradle(*run).build().outcome("linkJniJvm"))
    }

    @Test fun rejectsInvalidJvmCriticalSettings() {
        val valid = "function(\"probe_halve_i16\") { jvmCritical(maxBytes = 4) }"
        buildScript.edit("marrow {\n", "marrow {\n    $valid\n")
        for ((settings, message) in listOf(
            "function(\"probe_halve_i16\") { jvmCritical(maxBytes = 0) }" to "jvmCritical needs a positive maxBytes, not 0",
            "function(\"probe_halve_i16\") { jvmCritical(maxBytes = -1) }" to "jvmCritical needs a positive maxBytes, not -1",
            "$valid; $valid" to "jvmCritical is already set to 4 bytes for this export",
        )) {
            buildScript.edit(valid, settings)
            assertContains(gradle("help").buildAndFail().output, message)
            buildScript.edit(settings, valid)
        }
        buildScript.edit("probe_halve_i16", "probe_divide_i16")
        assertContains(gradle("generateMarrowBindings").buildAndFail().output, "jvmCritical in 'probe_divide_i16' needs at least one slice")
    }

    @Test fun needsADecisionForAnExportThatItCannotBind() {
        gradle("generateMarrowBindings").build()
        root.resolve("blood/probe.blood").appendText("\n@export(\"probe_half\")\npub fn half(value: f16) -> f16 { value }\n")
        repeat(2) {
            val output = gradle("jvmJar").buildAndFail().output
            assertContains(output, "probe_half: Marrow does not support the result 'blood_f16'. Add exclude(\"probe_half\")")
        }
        buildScript.edit("marrow {\n", "marrow {\n    exclude(\"probe_half\")\n")
        assertContains(gradle("runFromJar").build().output, "quotient 7")
    }

    @Test fun reportsSettingsForAnExportThatIsGone() {
        root.resolve("blood/probe.blood").edit("@export(\"probe_shadow\")", "@export(\"probe_renamed\")")
        assertContains(gradle("generateMarrowBindings").buildAndFail().output, "probe_shadow: this symbol has settings")
    }

    @Test fun stopsBeforeATargetWithOtherExports() {
        val blood = root.resolve("blood/probe.blood")
        val linux = arrayOf("compileKotlinLinuxX64", "--configuration-cache")
        fun export(os: String, name: String, type: String) =
            blood.appendText("\n@target(os: \"$os\")\n@export(\"probe_$name\")\npub fn ${name}_$os(value: $type) -> $type { value }\n")
        export("linux", "only_linux", "i32")
        export("macos", "only_macos", "i32")
        export("macos", "width", "i32")
        export("linux", "width", "i64")
        // Marrow would give this name to its own function for divide, and the JVM header does not show that it is taken.
        export("linux", "bridge_divide", "i32")

        val alone = gradle("jvmJar", "compileKotlinMacosArm64").build()
        assertEquals(null, alone.outcome("buildBloodLinuxX64"))
        val drift = gradle(*linux).buildAndFail()
        assertEquals(TaskOutcome.FAILED, drift.outcome("checkMarrowBindingsLinuxX64"))
        assertEquals(null, drift.outcome("cinteropMarrowLinuxX64"))
        val none = "no such export"
        for ((symbol, shared, other) in listOf(
            Triple("probe_only_linux", none, "extern int32_t probe_only_linux(int32_t value);"),
            Triple("probe_only_macos", "extern int32_t probe_only_macos(int32_t value);", none),
            Triple("probe_width", "extern int32_t probe_width(int32_t value);", "extern int64_t probe_width(int64_t value);"),
        )) assertContains(drift.output, "$symbol\n    shared bindings: $shared\n    this target:     $other\n")

        buildScript.edit("marrow {\n", "marrow {\n    exclude(\"probe_only_linux\", \"probe_only_macos\", \"probe_width\", \"probe_bridge_divide\")\n")
        assertEquals(TaskOutcome.SUCCESS, gradle(*linux).build().outcome("cinteropMarrowLinuxX64"))
        // The shared bindings and the Blood library stay the same, so only the check can stop this build.
        buildScript.edit("\"probe_only_linux\", ", "")
        assertEquals(TaskOutcome.FAILED, gradle(*linux).buildAndFail().outcome("checkMarrowBindingsLinuxX64"))
    }

    @Test fun stopsBeforeAWebTargetWithOtherExports() {
        addWebTargets()
        root.resolve("blood/probe.blood").appendText("\n@target(os: \"wasm\")\n@export(\"probe_only_web\")\npub fn only_web() {}\n")
        val drift = gradle("compileKotlinJs").buildAndFail()
        assertEquals(TaskOutcome.FAILED, drift.outcome("checkMarrowBindingsWeb"))
        assertContains(
            drift.output,
            "probe_only_web\n    shared bindings: no such export\n    this target:     extern void probe_only_web(void);\n",
        )

        buildScript.edit("marrow {\n", "marrow {\n    exclude(\"probe_only_web\")\n")
        assertEquals(TaskOutcome.SUCCESS, gradle("compileKotlinJs").build().outcome("compileKotlinJs"))
    }

    @Test fun needsTheLibraryAndTheKotlinPackage() {
        for ((line, name) in listOf("    library = \"probe\"\n" to "library", "    kotlinPackage = \"consumer.raw\"\n" to "kotlinPackage")) {
            buildScript.edit(line, "")
            gradle("help").build()
            assertContains(gradle("jvmJar").buildAndFail().output, "property '$name' doesn't have a configured value")
            buildScript.edit("marrow {\n", "marrow {\n$line")
        }
    }

    @Test fun installsBloodOnlyWhenATaskRunsIt() {
        toolchains.toPath().deleteRecursively()
        gradle("tasks", "--offline", archive = null).build()
        assertFalse(toolchains.exists())

        val offline = arrayOf("buildBloodJvm", "--offline", "--configuration-cache")
        assertContains(gradle(*offline, archive = null).buildAndFail().output, "the build is offline")
        assertEquals(emptyList(), installations())
        environment = mapOf("BLOOD_OFFLINE" to "1")
        // The proxy stops a download if Marrow ignores the variable.
        val noNetwork = arrayOf("-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1")
        assertContains(gradle("buildBloodJvm", *noNetwork, archive = null).buildAndFail().output, "the build is offline")
        environment = emptyMap()
        gradle(*offline).build()
        assertEquals(1, installations().size)
        root.resolve("blood/probe.blood").appendText("// changed\n")
        assertEquals(TaskOutcome.SUCCESS, gradle(*offline, archive = null).build().outcome("buildBloodJvm"))

        toolchains.toPath().deleteRecursively()
        assertEquals(TaskOutcome.UP_TO_DATE, gradle(*offline, archive = null).build().outcome("buildBloodJvm"))
        assertFalse(toolchains.exists())
    }

    @Test fun replacesAnotherBloodInTheCache() {
        buildBlood()
        val blood = installations().single().resolve("blood")
        blood.writeText("#!/bin/sh\necho 'blood $OTHER_VERSION (test)'\n")
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        root.resolve("blood/probe.blood").appendText("// changed\n")
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
        assertEquals(-1, Files.mismatch(official(bloodVersion).resolve("release/blood").toPath(), blood.toPath()))
    }

    @Test fun locksTheVersionThatTheEnvironmentRequests() {
        buildBlood()
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        for (version in listOf(OTHER_VERSION, "latest")) {
            environment = mapOf("BLOOD_TOOLCHAIN" to version)
            val output = assertLocked("the environment variable BLOOD_TOOLCHAIN is '$version'")
            assertContains(output, "Reusing configuration cache.")
        }
        // The changed input runs Blood again, so the other two variables would break the build if they reached it.
        for (version in listOf("local", Release.bloodVersion)) {
            environment = mapOf("BLOOD_TOOLCHAIN" to version, "BLOOD_TOOLCHAIN_AUTO" to "1", "BLOOD_STD_STORE" to "/missing")
            assertEquals(TaskOutcome.SUCCESS, buildBlood())
        }
    }

    @Test fun locksTheVersionThatAWorkspacePins() {
        // BLOOD_TOOLCHAIN_ACTIVE and BLOOD_TOOLCHAIN=local make Blood ignore a pin. Marrow still reports it.
        environment = mapOf("BLOOD_TOOLCHAIN" to "local", "BLOOD_TOOLCHAIN_ACTIVE" to "1")
        buildBlood()
        // The pin of a member never applies, not even if it is equal to the pin of the workspace.
        manifest.edit("Package {\n", "Package {\n    toolchain: \"$OTHER_VERSION\"\n")
        for (version in listOf(OTHER_VERSION, "0.0.1")) {
            workspace.writeText("Workspace { members: [\"blood\"], toolchain: \"$version\" }\n")
            assertLocked("$workspace pins Blood $version")
        }
        manifest.edit("    toolchain: \"$OTHER_VERSION\"\n", "")
        workspace.writeText("Workspace { members: [\"blood\"], toolchain: \"${Release.bloodVersion}\" }\n")
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
    }

    @Test fun locksTheVersionThatAStandalonePackagePins() {
        // This workspace does not contain the package, so its pin does not apply.
        workspace.writeText("Workspace { members: [\"other\"], toolchain: \"$OTHER_VERSION\" }\n")
        manifest.edit("Package {\n", "// toolchain: \"$OTHER_VERSION\"\nPackage {\n")
        buildBlood()
        manifest.edit("Package {\n", "Package {\n    toolchain: \"$OTHER_VERSION\"\n")
        assertLocked("$manifest pins Blood $OTHER_VERSION")
        // Blood cannot tell whether an invalid workspace contains the package, so it does not build the package.
        workspace.writeText("Workspace { members: [\"other\"], toolchain: \"unreadable\" }\n")
        assertContains(gradle("buildBloodJvm").buildAndFail().output, "Blood cannot read the toolchain pin for ${manifest.parent}")
        workspace.delete()
        manifest.edit("    toolchain: \"$OTHER_VERSION\"", "    toolchain: \"${Release.bloodVersion}\"")
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
    }

    @Test fun rejectsTheStandardLibraryOfAWorkspace() {
        val std = root.resolve("std")
        workspace.writeText("Workspace { members: [\"other\"] }\n")
        buildBlood()
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())

        // This workspace does not contain the package, so Blood does not use its standard library.
        writeStandardLibrary(std)
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())

        // Blood uses it for every member, also if the workspace does not list it.
        for (members in listOf("\"blood\"", "\"blood\", \"std\"", "\"*\"")) {
            workspace.writeText("Workspace { members: [$members] }\n")
            assertContains(assertLocked("Blood would use the standard library in $std"), "Reusing configuration cache.")
        }
        std.toPath().deleteRecursively()
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
        writeStandardLibrary(std)
        assertLocked("Blood would use the standard library in $std")
        val nested = root.resolve("blood/std")
        writeStandardLibrary(nested)
        assertLocked("Blood would use the standard library in $nested or $std")
    }

    @Test fun rejectsTheStandardLibraryOfAPackage() {
        buildBlood()
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        val std = root.resolve("blood/std")
        writeStandardLibrary(std)
        assertContains(assertLocked("Blood would use the standard library in $std"), "Reusing configuration cache.")
        std.toPath().deleteRecursively()
        // The inputs are the same as in the first build again, and the failed build kept its output.
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
    }

    @Test fun distinguishesASymbolicLinkFromAFileWithTheSameContent() {
        workspace.writeText("Workspace { members: [\"blood\"] }\n")
        val nested = root.resolve("blood/std").apply { mkdirs() }
        for (path in listOf(workspace, nested)) {
            buildBlood()
            assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
            replaceByLink(path)
            assertRejectsLink(path)
            restoreFromLink(path)
        }

        // Blood ignores the standard library while its manifest is a link.
        val std = root.resolve("std")
        writeStandardLibrary(std)
        replaceByLink(std.resolve("package.blood"))
        buildBlood()
        assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
        restoreFromLink(std.resolve("package.blood"))
        assertContains(assertLocked("Blood would use the standard library in $std"), "Reusing configuration cache.")
    }

    @Test fun ignoresCompilerSettingsFromTheEnvironment() {
        val library = root.resolve("build/marrow/blood/macos-arm64-cdylib/libprobe_blood.dylib")
        buildBlood()
        val expected = library.readBytes()
        val settings = listOf(
            "BLOOD_CPU" to "native", "BLOOD_CPU" to "no-such-cpu", "BLOOD_LTO" to "full", "BLOOD_CC" to "/missing", "BLOOD_DB" to "/dev/null/none",
        )
        for (setting in settings) {
            environment = mapOf(setting)
            assertEquals(TaskOutcome.UP_TO_DATE, buildBlood())
            root.resolve("blood/probe.blood").appendText("// changed\n")
            assertEquals(TaskOutcome.SUCCESS, buildBlood())
            assertContentEquals(expected, library.readBytes(), "$setting")
        }
    }

    @Test fun macosLibrariesIgnoreTheDeploymentTargetOfTheEnvironment() {
        val tasks = listOf("buildBloodMacos", "buildBloodJvm", "linkJniJvm")
        val libraries = listOf("blood/macos-arm64-staticlib/libprobe.a", "jni/jvm/consumer/raw/libprobe_blood.dylib", "jni/jvm/consumer/raw/libprobe_jni.dylib")
        fun assertBuilds(expected: TaskOutcome, vararg options: String) {
            val result = gradle(*tasks.flatMap { listOf(it, *options) }.toTypedArray(), "--configuration-cache").build()
            for (task in tasks) assertEquals(expected, result.outcome(task), task)
            for (library in libraries) assertEquals(setOf("15.0"), minimumVersions(root.resolve("build/marrow/$library")), library)
        }
        assertBuilds(TaskOutcome.SUCCESS)
        environment = mapOf("MACOSX_DEPLOYMENT_TARGET" to "26.0")
        assertBuilds(TaskOutcome.UP_TO_DATE)
        assertBuilds(TaskOutcome.SUCCESS, "--rerun")
    }

    @Test fun downloadsPackagesOnlyOnline() = withGitDependency { packages ->
        val run = arrayOf("runFromJar", "--configuration-cache")
        environment = environment + ("BLOOD_OFFLINE" to "0")
        assertContains(gradle(*run).build().output, "quotient 12")
        root.resolve("blood/probe.blood").appendText("// changed\n")
        assertEquals(TaskOutcome.SUCCESS, gradle(*run, "--offline").build().outcome("buildBloodJvm"))

        // The configuration cache has an entry from an online build now.
        clear(packages)
        root.resolve("blood/probe.blood").appendText("// changed\n")
        for ((variable, options) in listOf("0" to arrayOf("--offline"), "1" to emptyArray(), "true" to emptyArray())) {
            environment = environment + ("BLOOD_OFFLINE" to variable)
            assertContains(gradle(*run, *options).buildAndFail().output, "missing or invalid package provenance receipt for remote")
            assertEquals(emptyList(), packages.list()!!.toList())
        }
        environment = environment - "BLOOD_OFFLINE"
        assertEquals(TaskOutcome.SUCCESS, gradle(*run).build().outcome("buildBloodJvm"))
        assertEquals(TaskOutcome.UP_TO_DATE, gradle(*run, "--offline").build().outcome("buildBloodJvm"))
    }

    @Test fun invalidPackageCacheRunsBloodAgain() {
        buildBlood()
        environment = mapOf("BLOOD_PKG_CACHE" to "/dev/null/none")
        val output = gradle("buildBloodJvm", "--configuration-cache").buildAndFail().output
        assertContains(output, "/dev/null/none")
        assertContains(output, "Reusing configuration cache.")
    }

    @Test fun downloadsTheKotlinNativeLinkerOnlyOnline() {
        gradle("downloadKotlinNativeDistribution").build()
        val properties = File(root.resolve("build/konan.txt").readText()).resolve("konan/konan.properties").readText()
        // The other files of the distribution are not necessary to find its LLVM. Nothing listens on this port.
        val home = root.resolve("konan/home")
        home.resolve("konan").mkdirs()
        home.resolve("konan/konan.properties")
            .writeText("$properties\ndependenciesUrl = http://127.0.0.1:1\ndownloadingAttempts = 1\n")
        environment = mapOf("KONAN_DATA_DIR" to root.resolve("konan/data").path)
        val build = arrayOf("buildBloodLinuxX64", "-Pkotlin.native.home=$home", "--configuration-cache")

        assertContains(gradle(*build).buildAndFail().output, "java.net.ConnectException")
        val offline = gradle(*build, "--offline").buildAndFail().output
        assertContains(offline, "Marrow needs the LLVM of Kotlin/Native for Linux targets")
        assertFalse("127.0.0.1" in offline)
    }

    @Test fun linksLinuxTestsAndThenHasNothingToDo() {
        val tasks = arrayOf("linkDebugTestLinuxX64", "linkDebugTestLinuxArm64", "--configuration-cache")
        gradle(*tasks).build()

        val again = gradle(*tasks).build()
        for (task in listOf("buildBloodLinuxX64", "buildBloodLinuxArm64", "linkDebugTestLinuxX64", "linkDebugTestLinuxArm64")) {
            assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(task), task)
        }
    }

    @Test fun testsOnTheWebAndThenHasNothingToDo() {
        addWebTargets()
        val tests = listOf("jsNodeTest", "wasmJsNodeTest")
        val run = arrayOf(*tests.toTypedArray(), "--continue", "--configuration-cache")
        gradle(*run).build()

        val again = gradle(*run).build()
        assertContains(again.output, "Reusing configuration cache.")
        for (task in tests + listOf("buildBloodWeb", "checkMarrowBindingsWeb", "generateMarrowWebBindings")) {
            assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(task), task)
        }

        root.resolve("blood/probe.blood").edit("probe_shadow / probe_rt_last_trap_code", "probe_shadow - probe_rt_last_trap_code")
        val changed = gradle(*run).buildAndFail()
        for (test in tests) assertEquals(TaskOutcome.FAILED, changed.outcome(test), test)
    }

    @Test fun bindsEveryPackageForWebTargetsWithOtherNames() {
        writeSiblingPackages()
        replaceTargets("    js(\"browser\") { nodejs() }\n    wasmJs(\"wasmWasi\") { nodejs() }\n")
        environment = withoutTools
        val run = arrayOf("generateMarrowBindings", "browserNodeTest", "wasmWasiNodeTest", "--configuration-cache")
        val tasks = gradle(*run).build().tasks.map { it.path }
        assertEquals(listOf(":buildBloodAudioDecoderWeb", ":buildBloodAudioInputWeb"), tasks.filter { "buildBlood" in it }.sorted())

        val again = gradle(*run).build()
        assertContains(again.output, "Reusing configuration cache.")
        for (test in listOf("browserNodeTest", "wasmWasiNodeTest")) assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(test), test)
    }

    @Test fun needsTheWasmLinkerOnlyForWebTargets() {
        addWebTargets()
        linkers.toPath().deleteRecursively()
        assertEquals(null, gradle("jvmJar", "compileKotlinMacosArm64").build().outcome("buildBloodWeb"))
        assertFalse(linkers.exists())

        val build = arrayOf("buildBloodWeb", "--configuration-cache")
        val missing = gradle(*build, "--offline").buildAndFail().output
        assertContains(missing, "Marrow needs LLD")
        assertContains(missing, "the build is offline")
        assertContains(missing, "BLOOD_WASM_LD")
        assertEquals(TaskOutcome.SUCCESS, gradle(*build).build().outcome("buildBloodWeb"))

        root.resolve("blood/probe.blood").appendText("// changed\n")
        assertEquals(TaskOutcome.SUCCESS, gradle(*build, "--offline").build().outcome("buildBloodWeb"))
        linkers.toPath().deleteRecursively()
        assertEquals(TaskOutcome.UP_TO_DATE, gradle(*build, "--offline").build().outcome("buildBloodWeb"))
        assertFalse(linkers.exists())
    }

    @Test fun selectsAWasmLinkerThatIsNewEnough() {
        addWebTargets()
        val build = arrayOf("buildBloodWeb", "--configuration-cache")
        gradle(*build).build()
        val installed = linkers.walk().single { it.name == "wasm-ld" }
        val tools = root.resolve("tools").apply { mkdirs() }
        val used = tools.resolve("used")
        fun writeLinker(name: String, version: String, status: Int = 0) = tools.resolve(name).apply {
            writeText("#!/bin/sh\n[ \"$1\" = --version ] && echo 'LLD $version' && exit $status\necho $name > '$used'\nexec '$installed' \"$@\"\n")
            setExecutable(true)
        }
        /** The name of the linker that this test wrote and Blood ran, or null for the one that Marrow installed. */
        fun linker(requested: String = ""): String? {
            used.delete()
            environment = mapOf("PATH" to "$tools:/usr/bin:/bin", "BLOOD_WASM_LD" to requested)
            assertEquals(TaskOutcome.SUCCESS, gradle(*build).build().outcome("buildBloodWeb"))
            assertEquals(TaskOutcome.UP_TO_DATE, gradle(*build).build().outcome("buildBloodWeb"))
            return used.takeIf(File::exists)?.readText()?.trim()
        }

        writeLinker("wasm-ld", "22.1.8")
        assertEquals(null, linker())
        writeLinker("wasm-ld", "24.1.0", status = 1)
        assertEquals(null, linker())
        writeLinker("wasm-ld", "24.1.0")
        assertEquals("wasm-ld", linker())
        assertEquals("other-ld", linker(requested = writeLinker("other-ld", "22.1.8").path))
        for (invalid in listOf("/missing/wasm-ld", "/usr/bin")) {
            environment = environment + ("BLOOD_WASM_LD" to invalid)
            val output = gradle(*build).buildAndFail().output
            assertContains(output, "Reusing configuration cache.")
            assertContains(output, "BLOOD_WASM_LD is '$invalid', which is not an executable file")
        }
    }

    @Test fun frameworkOfAnotherModuleHasTheMinimumThatBloodNeeds() {
        File(resource("umbrella").toURI()).copyRecursively(root.resolve("umbrella"))
        root.resolve("settings.gradle.kts").appendText("include(\":umbrella\")\n")
        buildScript.edit("    macosArm64()\n", "    macosArm64()\n    iosArm64()\n")
        gradle(":umbrella:linkDebugFrameworkIosArm64").build()

        val framework = root.resolve("umbrella/build/bin/iosArm64/debugFramework/umbrella.framework/umbrella")
        assertContains(execute(root, "nm", framework.path), " T _probe_shadow\n")
        assertEquals(setOf("17.4"), minimumVersions(framework))
    }

    @Test fun needsTheLinuxLinkerOnlyForLinuxTargets() {
        buildScript.edit("marrow {\n", "marrow {\n    llvmBin = file(\"no-linker\")\n")
        gradle("jvmJar", "compileKotlinMacosArm64").build()
        assertContains(gradle("buildBloodLinuxX64").buildAndFail().output, "Marrow needs ld.lld for Linux targets")
    }

    @Test fun rejectsAnUnsupportedTarget() {
        val supported = "    macosArm64()\n"
        for ((target, name) in listOf("mingwX64()" to "mingwX64", "wasmWasi(\"wasmJs\")" to "wasmJs")) {
            buildScript.edit(supported, "$supported    $target\n")
            assertContains(gradle("help").buildAndFail().output, "Marrow does not support the Kotlin target '$name'")
            buildScript.edit("    $target\n", "")
        }
    }

    @Tag("upgrade")
    @Test fun upgradesAndRollsBack() {
        val baseline = System.getProperty("baseline")
        val candidate = Release.bloodVersion
        runWith(baseline, pinnedElsewhere = candidate)
        assertInstalled(baseline)
        runWith(candidate, pinnedElsewhere = baseline)
        assertInstalled(baseline, candidate)
        // Without an archive or a network, this needs the installation from before the upgrade.
        runWith(baseline, pinnedElsewhere = candidate, "--offline", archive = null)
        assertInstalled(baseline, candidate)
    }

    /** Selects the plugin for [version], runs the Kotlin tests and checks which of the two real pins it accepts. */
    private fun runWith(
        version: String,
        pinnedElsewhere: String,
        vararg options: String,
        archive: File? = official(version).resolve("blood.tgz"),
    ) {
        buildScript.edit("version \"${pluginVersion(bloodVersion)}\"", "version \"${pluginVersion(version)}\"")
        bloodVersion = version
        val result = gradle("jvmTest", "--rerun", "macosArm64Test", "--rerun", "runFromJar", *options, archive = archive).build()
        assertContains(result.output, "quotient 7")
        for (task in listOf("buildBloodJvm", "buildBloodMacos", "jvmTest", "macosArm64Test")) {
            assertEquals(TaskOutcome.SUCCESS, result.outcome(task), "$task with Blood $version")
        }

        // The compiler itself compares the pin with its own version.
        workspace.writeText("Workspace { members: [\"blood\"], toolchain: \"$version\" }\n")
        assertEquals(TaskOutcome.SUCCESS, buildBlood())
        workspace.writeText("Workspace { members: [\"blood\"], toolchain: \"$pinnedElsewhere\" }\n")
        assertLocked("$workspace pins Blood $pinnedElsewhere")
        workspace.delete()
        environment = mapOf("BLOOD_TOOLCHAIN" to pinnedElsewhere)
        assertLocked("the environment variable BLOOD_TOOLCHAIN is '$pinnedElsewhere'")
        environment = emptyMap()
    }

    private fun assertInstalled(vararg versions: String) {
        val installed = installations().associateBy { it.name.substringBefore("-macos-arm64-") }
        assertEquals(versions.toSet(), installed.keys)
        for ((version, directory) in installed) {
            assertEquals(-1, Files.mismatch(official(version).resolve("release/blood").toPath(), directory.resolve("blood").toPath()))
        }
    }

    /** Turns the consumer into an Android library without tests and moves its tests to a module that depends on it. */
    private fun addAndroidModule(name: String, tests: String) {
        val module = root.resolve(name)
        File(resource("android/$name").toURI()).copyRecursively(module)
        root.resolve("settings.gradle.kts").appendText("include(\":$name\")\n")
        root.resolve("src/commonTest").copyRecursively(module.resolve(tests))
        root.resolve("src/commonTest").deleteRecursively()
        buildScript.edit("plugins {\n", "plugins {\n    id(\"com.android.kotlin.multiplatform.library\") version \"9.5.3\"\n")
        replaceTargets("    android {\n        namespace = \"consumer\"\n        compileSdk = 36\n        minSdk = 28\n    }\n")
    }

    private fun replaceTargets(targets: String) {
        buildScript.edit("    jvm()\n    macosArm64()\n    linuxX64()\n    linuxArm64()\n", targets)
        buildScript.writeText(buildScript.readText().substringBefore("val jvmMain"))
    }

    private fun addWebTargets() {
        buildScript.edit("    macosArm64()\n", "    macosArm64()\n    js { nodejs() }\n    wasmJs { nodejs() }\n")
        environment = withoutTools
    }

    /** The bound package depends on `shared` by its path, and `shared` depends on `deep` by its name. */
    private fun writeWorkspace() {
        workspace.writeText("Workspace { members: [\"blood\", \"libs/*\"] }\n")
        manifest.edit("Package {\n", "Package {\n    deps: [Dep { name: \"shared\", source: .Path { path: \"../libs/shared\" } }]\n")
        root.resolve("blood/probe.blood").edit("probe_shadow / probe_rt_last_trap_code", "probe_shadow / probe_rt_last_trap_code + shared.adjust()")
        writePackage("shared", "deps: [Dep { name: \"deep\" }]", "pub fn adjust() -> i32 { deep.base() }")
        writePackage("deep", "", "pub fn base() -> i32 { 0 }")
        writePackage("other", "", "pub fn unused() -> i32 { 0 }")
    }

    /** The bound package adds 5 from a package in a local Git repository. [test] gets the empty cache for such packages. */
    private fun withGitDependency(test: (packages: File) -> Unit) {
        val remote = root.resolve("remote").apply { mkdirs() }
        remote.resolve("package.blood").writeText("Package {\n    name: \"remote\"\n}\n")
        remote.resolve("remote.blood").writeText("namespace remote\n\npub fn base() -> i32 { 5 }\n")
        execute(remote, "git", "init", "--quiet")
        execute(remote, "git", "add", ".")
        execute(remote, "git", "-c", "user.name=test", "-c", "user.email=test@localhost", "commit", "--quiet", "--message", "test")
        val commit = execute(remote, "git", "rev-parse", "HEAD").trim()
        val source = ".Git { url: \"file://$remote\", rev: \"$commit\" }"
        manifest.edit("Package {\n", "Package {\n    deps: [Dep { name: \"remote\", source: $source }]\n")
        root.resolve("blood/probe.blood").edit("probe_shadow / probe_rt_last_trap_code", "probe_shadow / probe_rt_last_trap_code + remote.base()")

        // Blood rejects a cache inside a checkout.
        val packages = createTempDirectory("packages").toFile()
        try {
            environment = mapOf("BLOOD_PKG_CACHE" to packages.path)
            execute(manifest.parentFile, System.getProperty("blood"), "pkg", "lock")
            clear(packages)
            test(packages)
        } finally {
            packages.deleteRecursively()
        }
    }

    /** The minimum OS versions of the Mach-O files in [binary], which can be an archive. */
    private fun minimumVersions(binary: File) =
        Regex("minos (\\S+)").findAll(execute(root, "otool", "-l", binary.path)).map { it.groupValues[1] }.toSet()

    private fun clear(directory: File) = directory.listFiles()!!.forEach { assertTrue(it.deleteRecursively()) }

    private fun execute(directory: File, vararg command: String): String {
        val builder = ProcessBuilder(*command).directory(directory).redirectErrorStream(true)
        builder.environment().keys.removeAll { it.startsWith("BLOOD_") }
        builder.environment() += environment + mapOf("BLOOD_TOOLCHAIN" to "local", "GIT_CONFIG_GLOBAL" to "/dev/null")
        val process = builder.start()
        val output = process.inputReader().readText()
        assertEquals(0, process.waitFor(), "${command.joinToString(" ")}\n$output")
        return output
    }

    /** Runs Gradle with a copy of [fullJdk] that has no JNI headers, like the runtime of Android Studio, and hides every other JDK. */
    private fun withoutJniHeaders(): Array<String> {
        val jdk = root.resolve("jdk/headerless")
        if (!jdk.exists()) {
            jdk.parentFile.mkdirs()
            execute(root, "cp", "-cR", fullJdk.path, jdk.path)
            assertTrue(jdk.resolve("include").deleteRecursively())
        }
        environment = mapOf("JAVA_HOME" to jdk.path)
        return arrayOf("-Dorg.gradle.java.home=$jdk", "-Porg.gradle.java.installations.auto-detect=false")
    }

    /** Replaces the bound package by two packages that divide together. The build script names only the Kotlin package. */
    private fun writeSiblingPackages() {
        assertTrue(root.resolve("blood").deleteRecursively())
        writeSiblingPackage("audio_input", "value: i32", "0 - value")
        writeSiblingPackage("audio_decoder", "value: i32, divisor: i32", "0 - value / divisor")
        val settings = buildScript.readText().substringAfter("marrow {\n").substringBefore("}\n\nkotlin {")
        buildScript.edit(settings, "    kotlinPackage = \"demo.audio\"\n")
        root.resolve("src/commonMain/kotlin/Division.kt").writeText(
            "package consumer\n\nimport demo.audio.*\n\nfun divide(a: Int, b: Int) = AudioDecoder.process(AudioInput.process(a), b)\n",
        )
    }

    /** Every such package has a Blood function with the same name. Only the C symbols differ. */
    private fun writeSiblingPackage(name: String, parameters: String, result: String) = writePackage(
        name,
        "ffi: Ffi { symbols: [\"${name}_*\"] }",
        "@export(\"${name}_process\")\npub fn process($parameters) -> i32 { $result }",
        parent = "blood",
    )

    private fun jarEntries() =
        ZipFile(root.resolve("build/libs/consumer-jvm.jar")).use { zip -> zip.entries().toList().map { it.name } }

    private fun writePackage(name: String, fields: String, code: String, parent: String = "libs") {
        val directory = root.resolve("$parent/$name").apply { mkdirs() }
        directory.resolve("package.blood").writeText("Package {\n    name: \"$name\"\n    $fields\n}\n")
        directory.resolve("$name.blood").writeText("namespace $name\n\n$code\n")
    }

    private fun writeStandardLibrary(directory: File) {
        directory.mkdirs()
        directory.resolve("package.blood").writeText("Package {\n    name: \"std\"\n    trust: .Std\n}\n")
        directory.resolve("bits.blood").writeText("namespace std.bits\n\npub fn changed() -> u64 { 1 }\n")
    }

    private fun replaceByLink(path: File) {
        Files.move(path.toPath(), linked.toPath())
        Files.createSymbolicLink(path.toPath(), linked.toPath())
    }

    private fun restoreFromLink(path: File) {
        Files.delete(path.toPath())
        Files.move(linked.toPath(), path.toPath())
    }

    private fun assertRejectsLink(link: File) {
        val output = gradle("buildBloodJvm", "--configuration-cache").buildAndFail().output
        assertContains(output, "${link.name}: is a symbolic link")
        assertContains(output, "Reusing configuration cache.")
    }

    private fun buildBlood() = gradle("buildBloodJvm", "--configuration-cache").build().outcome("buildBloodJvm")

    private fun assertLocked(conflict: String): String {
        val output = gradle("buildBloodJvm", "--configuration-cache").buildAndFail().output
        assertContains(output, "Marrow ${pluginVersion(bloodVersion)} is locked to Blood $bloodVersion, but $conflict. ")
        return output
    }

    /** Both releases in an upgrade test have the same Marrow version. */
    private fun pluginVersion(blood: String) = blood + Release.pluginVersion.removePrefix(Release.bloodVersion)

    /** Has the archive of a Blood release in `blood.tgz` and its files in `release`. */
    private fun official(version: String) = File(System.getProperty("toolchains"), version)

    private fun installations() = toolchains.listFiles(File::isDirectory)!!.toList()

    private fun gradle(vararg arguments: String, archive: File? = official(bloodVersion).resolve("blood.tgz")) = GradleRunner.create()
        .withProjectDir(root)
        .withTestKitDir(gradleHome)
        .withEnvironment(
            System.getenv().filterKeys { !it.startsWith("BLOOD_") } + dependencyCache + environment,
        )
        // The tests change files just before a build, and macOS can report a change to the daemon after that build starts.
        .withArguments(listOf(*arguments, "--stacktrace", "--no-watch-fs") + listOfNotNull(archive?.let { "-Pmarrow.toolchainArchive=$it" }))
        .forwardOutput()

    private fun BuildResult.outcome(name: String) = task(":$name")?.outcome

    private fun File.edit(old: String, new: String) {
        val text = readText()
        assertContains(text, old)
        writeText(text.replace(old, new))
    }
}
