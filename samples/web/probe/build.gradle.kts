plugins {
    kotlin("multiplatform")
    id("dev.staticvar.marrow")
}

val fixtures = "../../../marrow-plugin/src/test/resources"

marrow {
    library = "probe"
    kotlinPackage = "probe"
    source = layout.projectDirectory.dir("$fixtures/probe")

    val types = mapOf(
        "i8" to "Byte", "i16" to "Short", "i32" to "Int", "i64" to "Long",
        "u8" to "UByte", "u16" to "UShort", "u32" to "UInt", "u64" to "ULong",
        "f32" to "Float", "f64" to "Double",
    )
    for ((blood, kotlin) in types) function("probe_halve_$blood") {
        kotlinName = "halve$kotlin"
        offset("values")
    }
    for ((blood, kotlin) in types - listOf("i32", "u64")) function("probe_divide_$blood") { kotlinName = "divide$kotlin" }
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
}

kotlin {
    js {
        browser()
        nodejs()
    }
    wasmJs {
        browser()
        nodejs()
    }
    sourceSets.commonTest {
        // The plugin tests run the same files on the JVM and macOS. NaNBitsTest is not here, because a JavaScript engine may
        // change the bits of a NaN. The other files there need other Blood packages.
        kotlin.source(
            objects.sourceDirectorySet("sharedTests", "Shared probe tests").apply {
                srcDir("$fixtures/smoke/src/commonTest/kotlin")
                include("ProbeTest.kt", "ScopedMemoryTest.kt", "SliceTest.kt", "TextTest.kt")
            },
        )
        dependencies { implementation(kotlin("test")) }
    }
    sourceSets.jsTest { kotlin.srcDir("src/jsAndWasmTest/kotlin") }
    sourceSets.wasmJsTest { kotlin.srcDir("src/jsAndWasmTest/kotlin") }
}
