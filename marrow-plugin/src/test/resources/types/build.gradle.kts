import dev.staticvar.marrow.bindings.probe
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

buildscript {
    // The compiled Specs.kt of the plugin tests.
    dependencies { classpath(files("specs")) }
}

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("com.android.kotlin.multiplatform.library") version "9.5.3"
    id("dev.staticvar.marrow") version "MARROW_VERSION"
}

marrow {
    source = file("blood")
    binding = probe
}

kotlin {
    jvm()
    android {
        namespace = "dev.staticvar.marrow.types"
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

// Without this, Kotlin starts the tests on the first simulator that Xcode lists.
tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    device = "booted"
    standalone = false
}
