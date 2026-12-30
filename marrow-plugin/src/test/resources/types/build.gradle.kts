import dev.staticvar.marrow.bindings.probe
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

buildscript {
    // The compiled Specs.kt of the plugin tests.
    dependencies { classpath(files("specs")) }
}

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow") version "MARROW_VERSION"
}

marrow {
    source = file("blood")
    binding = probe
}

kotlin {
    jvm()
    macosArm64()
    iosArm64()
    iosSimulatorArm64()
    linuxX64()
    linuxArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}

// Without this, Kotlin starts the tests on the first simulator that Xcode lists.
tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    device = "booted"
    standalone = false
}
