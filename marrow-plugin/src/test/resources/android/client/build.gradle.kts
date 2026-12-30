plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("dev.staticvar.marrow.host-test")
}

kotlin {
    android {
        namespace = "consumer.client"
        compileSdk = 36
        minSdk = 28
        withHostTest {}
    }
    sourceSets.commonMain.dependencies { implementation(project(":")) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
