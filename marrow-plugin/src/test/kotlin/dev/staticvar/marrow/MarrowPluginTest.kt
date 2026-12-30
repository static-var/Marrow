@file:OptIn(ExperimentalPathApi::class)

package dev.staticvar.marrow

import dev.staticvar.marrow.bindings.resource
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome

private const val OTHER_VERSION = "9.9.9"

/** A Gradle user home that only these tests use. It reads downloaded dependencies from the real one. */
private val gradleHome = File(System.getProperty("consumer.gradle.home")).apply {
    resolve("caches/marrow").toPath().deleteRecursively()
}
private val dependencyCache = "GRADLE_RO_DEP_CACHE" to "${System.getProperty("gradle.home")}/caches"

private val root = File(System.getProperty("consumer.dir")).apply {
    toPath().deleteRecursively()
}

/** Applies the published plugin by its exact version in a project that has nothing else from this repository. Requires an Apple silicon Mac. */
class MarrowPluginTest {
    private val buildScript = root.resolve("build.gradle.kts")
    private val workspace = root.resolve("workspace.blood")
    private val manifest = root.resolve("blood/package.blood")
    private val linked = root.resolve("linked")
    private val toolchains = gradleHome.resolve("caches/marrow/blood")
    private var environment = emptyMap<String, String>()

    @BeforeTest fun restoreConsumer() {
        for (path in listOf("build", "src", "blood", "std", "linked")) root.resolve(path).toPath().deleteRecursively()
        workspace.delete()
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
        for (task in listOf("buildBloodJvm", "buildBloodMacos", "generateMarrowBindings", "linkJniJvm", "jvmTest", "macosArm64Test")) {
            assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(task), task)
        }
    }

    @Test fun changedBloodCodeRunsTheTestsAgain() {
        gradle("jvmTest", "macosArm64Test").build()
        root.resolve("blood/probe.blood").edit("probe_shadow / probe_rt_last_trap_code", "probe_shadow - probe_rt_last_trap_code")
        val result = gradle("jvmTest", "macosArm64Test", "--continue").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.outcome("jvmTest"))
        assertEquals(TaskOutcome.FAILED, result.outcome("macosArm64Test"))
    }

    @Test fun removesFilesOfAnEarlierBinding() {
        gradle("jvmJar").build()
        buildScript.edit("consumer.raw", "consumer.renamed")
        root.resolve("src/commonMain/kotlin/Division.kt").edit("consumer.raw", "consumer.renamed")
        gradle("jvmJar").build()

        val jar = ZipFile(root.resolve("build/libs/consumer-jvm.jar")).use { zip -> zip.entries().toList().map { it.name } }
        assertEquals(
            listOf("consumer/renamed/Raw.class", "consumer/renamed/libprobe_blood.dylib", "consumer/renamed/libprobe_jni.dylib"),
            jar.filter { "/r" in it && !it.endsWith("/") }.sorted(),
        )
    }

    @Test fun reportsADeclarationThatDiffers() {
        buildScript.edit("                INT32,\n", "                dev.staticvar.marrow.bindings.Scalar.UINT64,\n")
        assertContains(gradle("generateMarrowBindings").buildAndFail().output, "does not match the binding spec")
    }

    @Test fun installsBloodOnlyWhenATaskRunsIt() {
        toolchains.toPath().deleteRecursively()
        gradle("tasks", "--offline", archive = null).build()
        assertFalse(toolchains.exists())

        val offline = arrayOf("buildBloodJvm", "--offline", "--configuration-cache")
        assertContains(gradle(*offline, archive = null).buildAndFail().output, "Gradle is offline")
        assertEquals(emptyList(), installations())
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
        assertEquals(-1, Files.mismatch(File(System.getProperty("blood")).toPath(), blood.toPath()))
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
            val output = gradle("buildBloodJvm", "--configuration-cache").buildAndFail().output
            assertContains(output, "${path.name}: is a symbolic link")
            assertContains(output, "Reusing configuration cache.")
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

    @Test fun linksLinuxTestsAndThenHasNothingToDo() {
        val tasks = arrayOf("linkDebugTestLinuxX64", "linkDebugTestLinuxArm64", "--configuration-cache")
        gradle(*tasks).build()

        val again = gradle(*tasks).build()
        for (task in listOf("buildBloodLinuxX64", "buildBloodLinuxArm64", "linkDebugTestLinuxX64", "linkDebugTestLinuxArm64")) {
            assertEquals(TaskOutcome.UP_TO_DATE, again.outcome(task), task)
        }
    }

    @Test fun needsTheLinuxLinkerOnlyForLinuxTargets() {
        buildScript.edit("marrow {\n", "marrow {\n    llvmBin = file(\"no-linker\")\n")
        gradle("jvmJar", "compileKotlinMacosArm64").build()
        assertContains(gradle("buildBloodLinuxX64").buildAndFail().output, "Marrow needs ld.lld for Linux targets")
    }

    @Test fun rejectsAnUnsupportedTarget() {
        buildScript.edit("    macosArm64()\n", "    macosArm64()\n    mingwX64()\n")
        assertContains(gradle("help").buildAndFail().output, "Marrow does not support the Kotlin target 'mingwX64'")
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

    private fun buildBlood() = gradle("buildBloodJvm", "--configuration-cache").build().outcome("buildBloodJvm")

    private fun assertLocked(conflict: String): String {
        val output = gradle("buildBloodJvm", "--configuration-cache").buildAndFail().output
        assertContains(output, "Marrow ${Release.pluginVersion} is locked to Blood ${Release.bloodVersion}, but $conflict. ")
        return output
    }

    private fun installations() = toolchains.listFiles(File::isDirectory)!!.toList()

    private fun gradle(vararg arguments: String, archive: String? = System.getProperty("blood.archive")) = GradleRunner.create()
        .withProjectDir(root)
        .withTestKitDir(gradleHome)
        .withEnvironment(
            System.getenv().filterKeys { !it.startsWith("BLOOD_TOOLCHAIN") && it != "BLOOD_STD_STORE" } + dependencyCache + environment,
        )
        .withArguments(listOf(*arguments, "--stacktrace") + listOfNotNull(archive?.let { "-Pmarrow.toolchainArchive=$it" }))
        .forwardOutput()

    private fun BuildResult.outcome(name: String) = task(":$name")?.outcome

    private fun File.edit(old: String, new: String) {
        val text = readText()
        assertContains(text, old)
        writeText(text.replace(old, new))
    }
}
