plugins {
    id("com.android.application")
    id("dev.staticvar.marrow.host-test")
}

android {
    namespace = "consumer.app"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
}

dependencies {
    implementation(project(":"))
    testImplementation(kotlin("test-junit"))
}
