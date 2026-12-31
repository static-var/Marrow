plugins {
    kotlin("multiplatform") version "2.5.0"
    id("com.android.kotlin.multiplatform.library") version "9.5.3"
    id("dev.staticvar.marrow")
}

group = "dev.staticvar"

marrow {
    library = "marrow"
    kotlinPackage = "dev.staticvar.marrow"
    // The public API of this module is the object Marrow.
    objectName = "Bindings"
    source = layout.projectDirectory.dir("native")
    function("marrow_grayscale") { offset("rgb") }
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
