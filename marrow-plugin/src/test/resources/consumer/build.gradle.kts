import dev.staticvar.marrow.bindings.BindingSpec
import dev.staticvar.marrow.bindings.BoundFunction
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Scalar.INT32

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow")
}

marrow {
    source = file("blood")
    toolchain = file(providers.gradleProperty("toolchain").get())
    binding = BindingSpec(
        library = "probe",
        kotlinPackage = "consumer.raw",
        objectName = "Raw",
        functions = listOf(
            BoundFunction(
                "probe_shadow", "divide",
                listOf(Value("probe_shadow", INT32), Value("probe_rt_last_trap_code", INT32)),
                INT32,
            ),
        ),
    )
}

kotlin {
    jvm()
    macosArm64()
    linuxX64()
    linuxArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}

val jvmMain = kotlin.jvm().compilations.getByName("main")
tasks.register<JavaExec>("runFromJar") {
    classpath(tasks.named("jvmJar"), jvmMain.runtimeDependencyFiles)
    mainClass = "consumer.MainKt"
}
