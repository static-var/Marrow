import dev.staticvar.marrow.bindings.BindingSpec
import dev.staticvar.marrow.bindings.BoundFunction
import dev.staticvar.marrow.bindings.Parameter.ReadSlice
import dev.staticvar.marrow.bindings.Parameter.WriteSlice
import dev.staticvar.marrow.bindings.Scalar.UINT64
import dev.staticvar.marrow.bindings.Scalar.UINT8
import dev.staticvar.marrow.bindings.TextOverload.INPUT
import dev.staticvar.marrow.bindings.TextOverload.TRANSFORM

plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("dev.staticvar.marrow")
}

marrow {
    // The unmodified Blood 0.0.26 C host example, with its license.
    source = rootProject.layout.projectDirectory.dir("marrow-plugin/src/test/resources/words")
    toolchain = layout.dir(rootProject.tasks.named("bloodToolchain").map { it.outputs.files.singleFile })
    // The package also exports words_each. Its header does not describe the callback, so it stays unbound.
    binding = BindingSpec(
        library = "words",
        kotlinPackage = "dev.staticvar.marrow.samples.words",
        objectName = "Bindings",
        functions = listOf(
            BoundFunction("words_count", "count", listOf(ReadSlice("text", UINT8)), UINT64, INPUT),
            BoundFunction("words_average", "average", listOf(ReadSlice("text", UINT8)), UINT64, INPUT),
            // Tidying only removes bytes, so the output always fits in the size of the input.
            BoundFunction("words_tidy", "tidy", listOf(ReadSlice("text", UINT8), WriteSlice("out", UINT8)), UINT64, TRANSFORM),
        ),
    )
}

kotlin {
    jvm {
        binaries { executable { mainClass = "dev.staticvar.marrow.samples.words.MainKt" } }
    }
    android {
        namespace = "dev.staticvar.marrow.samples.words"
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
        getByName("androidDeviceTest").dependencies {
            implementation("androidx.test:runner:1.7.0")
            implementation("androidx.test.ext:junit:1.3.0")
        }
    }
}
