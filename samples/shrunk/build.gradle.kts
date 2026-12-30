plugins {
    id("com.android.application")
}

android {
    namespace = "dev.staticvar.marrow.samples.shrunk"
    compileSdk = 36
    defaultConfig {
        minSdk = 28
        targetSdk = 36
    }
    buildTypes {
        release {
            optimization { enable = true }
            signingConfig = signingConfigs["debug"]
        }
    }
    // The app runs the shared tests, so they shrink with it.
    sourceSets["main"].kotlin.directories.add(rootProject.file("src/commonTest/kotlin").path)
}

dependencies {
    // The AAR that Marrow distributes, not the classes of the project.
    implementation(files(rootProject.layout.buildDirectory.file("outputs/aar/marrow.aar")) { builtBy(":bundleAndroidMainAar") })
    implementation(kotlin("test-junit"))
}
