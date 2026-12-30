package dev.staticvar.marrow

import dev.staticvar.marrow.bindings.resource
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome

private val root = File(System.getProperty("consumer.dir")).apply {
    deleteRecursively()
    val plugin = File(System.getProperty("plugin.dir"))
    for (path in listOf("build.gradle.kts", "settings.gradle.kts", "src/main")) {
        plugin.resolve(path).copyRecursively(resolve("marrow-plugin/$path"))
    }
}

/** Applies a copy of the plugin build in a project that has nothing else from this repository. Requires an Apple silicon Mac. */
class MarrowPluginTest {
    private val buildScript = root.resolve("build.gradle.kts")
    private var toolchain = File(System.getProperty("blood")).parentFile

    @BeforeTest fun restoreConsumer() {
        root.resolve("src").deleteRecursively()
        File(resource("consumer").toURI()).copyRecursively(root, overwrite = true)
        File(resource("probe").toURI()).copyRecursively(root.resolve("blood"), overwrite = true)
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

    @Test fun rejectsAnotherBloodVersion() {
        toolchain = root.resolve("other-toolchain").apply { mkdirs() }
        toolchain.resolve("blood").apply {
            writeText("#!/bin/sh\necho 'blood 0.0.27 (test)'\n")
            setExecutable(true)
        }
        assertContains(gradle("generateMarrowBindings").buildAndFail().output, "Marrow needs Blood 0.0.26")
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

    private fun gradle(vararg arguments: String) = GradleRunner.create()
        .withProjectDir(root)
        .withTestKitDir(File(System.getProperty("gradle.home")))
        .withArguments(*arguments, "-Ptoolchain=$toolchain", "--stacktrace")
        .forwardOutput()

    private fun BuildResult.outcome(name: String) = task(":$name")?.outcome

    private fun File.edit(old: String, new: String) {
        val text = readText()
        assertContains(text, old)
        writeText(text.replace(old, new))
    }
}
