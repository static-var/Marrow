plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow") version "0.0.28-0.4.0"
}

marrow {
    library = "starter"
    kotlinPackage = "com.example.starter"
}

kotlin {
    jvm()
    macosArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
