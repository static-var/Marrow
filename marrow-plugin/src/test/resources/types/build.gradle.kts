import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("com.android.kotlin.multiplatform.library") version "9.5.3"
    id("dev.staticvar.marrow") version "MARROW_VERSION"
}

marrow {
    library = "probe"
    kotlinPackage = "probe"
    objectName = "Probe"
    function("probe_other") { kotlinName = "probe_bridge__packed_shadow" }
    function("probe_mixed") {
        offset("left")
        offset("right")
    }
    function("probe_accumulate") { offset("samples") }
    function("probe_last") { offset("values") }
    function("probe_expect_byte") { textInput() }
    function("probe_from_hex") { textTransform() }
    function("probe_claim") { textTransform() }
    val types = mapOf(
        "i8" to "Byte", "i16" to "Short", "i32" to "Int", "i64" to "Long",
        "u8" to "UByte", "u16" to "UShort", "u32" to "UInt", "u64" to "ULong",
        "f32" to "Float", "f64" to "Double",
    )
    for ((blood, kotlin) in types) {
        // The package exports no probe_divide_i32 and no probe_divide_u64.
        if (blood != "i32" && blood != "u64") function("probe_divide_$blood") { kotlinName = "divide$kotlin" }
        function("probe_halve_$blood") {
            kotlinName = "halve$kotlin"
            offset("values")
        }
    }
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
