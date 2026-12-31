plugins {
    kotlin("multiplatform")
    id("dev.staticvar.marrow")
}

// The words sample on the web. Unlike the probe, its Blood code allocates memory.
marrow {
    library = "words"
    kotlinPackage = "dev.staticvar.marrow.samples.words"
    objectName = "Bindings"
    source = layout.projectDirectory.dir("../../../marrow-plugin/src/test/resources/words")
    exclude("words_each")
    function("words_count") { textInput() }
    function("words_average") { textInput() }
    function("words_tidy") { textTransform() }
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
    sourceSets {
        commonMain { kotlin.srcDir("../../words/src/commonMain/kotlin") }
        commonTest {
            kotlin.srcDir("../../words/src/commonTest/kotlin")
            dependencies { implementation(kotlin("test")) }
        }
    }
}
