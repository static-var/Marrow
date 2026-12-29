import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("com.android.kotlin.multiplatform.library") version "9.5.3"
}

group = "dev.staticvar"
val toolchain = tasks.register<Exec>("bloodToolchain") {
    inputs.file("scripts/toolchain")
    outputs.dir("build/toolchain")
    commandLine("scripts/toolchain")
}

fun blood(target: String) = tasks.register<Exec>("blood" + target.split("-").joinToString("") {
    it.replaceFirstChar(Char::uppercase)
}) {
    dependsOn(toolchain)
    inputs.dir("native")
    inputs.file("scripts/build-native")
    inputs.file("scripts/toolchain")
    outputs.dir("build/blood/$target")
    commandLine("scripts/build-native", target)
}

val jvmBlood = blood("jvm")
val androidBlood = blood("android-arm64")
val jvmLibs = layout.buildDirectory.dir("blood/jvm")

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
    fun KotlinNativeTarget.bridge(target: String) {
        val buildBlood = blood(target)
        val out = layout.buildDirectory.dir("blood/$target").get().asFile
        val interop = compilations.getByName("main").cinterops.create("marrow") {
            definitionFile.set(file("native/marrow.def"))
            includeDirs(file("native"), out)
            extraOpts("-libraryPath", out.absolutePath)
        }
        tasks.named(interop.interopProcessingTaskName) {
            dependsOn(buildBlood)
            inputs.dir(out)
            inputs.file("native/checked.h")
        }
        compilerOptions {
            freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.macos=15.0;minVersion.ios=17.4")
        }
    }
    macosArm64 {
        bridge("macos-arm64")
    }
    iosArm64 { bridge("ios-arm64") }
    iosSimulatorArm64 { bridge("ios-sim-arm64") }
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmMain { kotlin.srcDir("src/jniMain/kotlin") }
        getByName("androidMain").kotlin.srcDir("src/jniMain/kotlin")
        getByName("androidDeviceTest").kotlin.srcDir("src/jvmTest/kotlin")
        getByName("androidDeviceTest").dependencies {
            implementation("androidx.test:runner:1.7.0")
            implementation("androidx.test.ext:junit:1.3.0")
        }
    }
}
androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addStaticSourceDirectory("build/blood/android-arm64/jniLibs")
}
tasks.matching { it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(androidBlood) }
tasks.withType<Test>().configureEach {
    dependsOn(jvmBlood)
    systemProperty("java.library.path", jvmLibs.get().asFile.absolutePath)
}
