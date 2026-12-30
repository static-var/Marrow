plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow") version "MARROW_VERSION"
}

marrow {
    library = "probe"
    kotlinPackage = "consumer.raw"
    objectName = "Raw"
    function("probe_shadow") { kotlinName = "divide" }
}

kotlin {
    jvm()
    macosArm64()
    linuxX64()
    linuxArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}

val jvmMain = kotlin.jvm().compilations.getByName("main")
tasks.register<JavaExec>("runFromJar") {
    classpath(tasks.named("jvmJar"), jvmMain.runtimeDependencyFiles)
    mainClass = "consumer.MainKt"
}
