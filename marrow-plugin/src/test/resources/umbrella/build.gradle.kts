plugins {
    kotlin("multiplatform")
}

kotlin {
    iosArm64 {
        binaries.framework()
        compilerOptions.freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.ios=17.4")
    }
    sourceSets.commonMain.dependencies { implementation(project(":")) }
}
