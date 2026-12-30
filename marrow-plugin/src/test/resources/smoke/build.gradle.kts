plugins {
    kotlin("multiplatform") version "2.5.0"
}

val libraries = file("generated").list()!!.sorted()

kotlin {
    compilerOptions { allWarningsAsErrors = true }
    jvm()
    macosArm64 {
        for (library in libraries) {
            compilations.getByName("main").cinterops.create(library) {
                definitionFile = file("generated/$library/c/$library.def")
                includeDirs(file("generated/$library/c"), file("headers/$library"))
                extraOpts("-libraryPath", file("lib").absolutePath)
            }
        }
        compilerOptions.freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.macos=15.0")
    }
    sourceSets {
        for (library in libraries) {
            commonMain { kotlin.srcDir("generated/$library/common") }
            jvmMain { kotlin.srcDir("generated/$library/jni") }
            macosArm64Main { kotlin.srcDir("generated/$library/native") }
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("java.library.path", file("lib").absolutePath)
    jvmArgs("-Xcheck:jni")
    testLogging.showStandardStreams = true
}
