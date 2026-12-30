import dev.staticvar.marrow.bindings.BindingSpec
import dev.staticvar.marrow.bindings.BoundFunction
import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.Value
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import dev.staticvar.marrow.bindings.Scalar.INT32
import dev.staticvar.marrow.bindings.Scalar.UINT8

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("com.android.kotlin.multiplatform.library") version "9.5.3"
    id("dev.staticvar.marrow")
}

group = "dev.staticvar"

val bloodToolchain = tasks.register<Exec>("bloodToolchain") {
    inputs.files("scripts/toolchain", "marrow-plugin/src/main/resources/dev/staticvar/marrow/release.properties")
    outputs.dir("build/toolchain")
    commandLine("scripts/toolchain")
}

marrow {
    source = layout.projectDirectory.dir("native")
    toolchain = layout.dir(bloodToolchain.map { it.outputs.files.singleFile })
    binding = BindingSpec(
        library = "marrow",
        kotlinPackage = "dev.staticvar.marrow",
        objectName = "Bindings",
        functions = listOf(
            BoundFunction("marrow_divide", "divide", listOf(Value("a", INT32), Value("b", INT32)), INT32),
            BoundFunction("marrow_grayscale", "grayscale", listOf(ReadSlice("rgb", UINT8, offset = true), WriteSlice("gray", UINT8))),
        ),
    )
}

kotlin {
    jvm()
    android {
        namespace = "dev.staticvar.marrow"
        compileSdk = 36
        minSdk = 28
        withHostTest {}
        withDeviceTestBuilder { sourceSetTreeName = "test" }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }
    macosArm64()
    iosArm64()
    iosSimulatorArm64()
    linuxX64()
    linuxArm64()
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
        getByName("androidDeviceTest").kotlin.srcDir("src/jvmTest/kotlin")
        getByName("androidDeviceTest").dependencies {
            implementation("androidx.test:runner:1.7.0")
            implementation("androidx.test.ext:junit:1.3.0")
        }
    }
}
