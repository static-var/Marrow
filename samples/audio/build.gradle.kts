plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow")
}

marrow {
    kotlinPackage = "com.example.audio"
}

kotlin {
    jvm()
    macosArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
