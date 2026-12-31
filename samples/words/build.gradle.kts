plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("dev.staticvar.marrow")
}

marrow {
    library = "words"
    kotlinPackage = "dev.staticvar.marrow.samples.words"
    // The public API of this module is the object Words.
    objectName = "Bindings"
    // The unmodified Blood 0.0.26 C host example, with its license.
    source = rootProject.layout.projectDirectory.dir("marrow-plugin/src/test/resources/words")
    // Its header does not describe the callback.
    exclude("words_each")
    function("words_count") { textInput() }
    function("words_average") { textInput() }
    // Tidying only removes bytes, so the output always fits in the size of the input.
    function("words_tidy") { textTransform() }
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
