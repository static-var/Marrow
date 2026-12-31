plugins {
    kotlin("multiplatform") version "2.5.0"
    id("dev.staticvar.marrow")
}

marrow {
    library = "workflows"
    kotlinPackage = "com.example.workflows"

    // jvmCritical can delay garbage collection for every thread. Only short loops that gained from it in the benchmark opt in.
    // Each limit fits the input named beside it. Larger calls and all other functions use the ordinary array access.
    val fullHd = 1920 * 1080
    mapOf(
        "workflows_rgb_to_rgba" to fullHd * 7, // one frame, RGB and RGBA
        "workflows_plane_difference" to fullHd * 2, // two planes
        "workflows_blend_planes" to fullHd * 3, // three planes
        "workflows_downmix_stereo" to 17_280_000, // 60 s at 48 kHz, stereo and mono
        "workflows_mux_stereo_wav" to 11_520_044, // 30 seconds at 48 kHz
        "workflows_sum_of_squares" to 5_760_000, // 60 s at 48 kHz, mono
        "workflows_sum" to 4_194_304, // 1,048,576 Ints
    ).forEach { (symbol, limit) -> function(symbol) { jvmCritical(maxBytes = limit) } }
}

kotlin {
    jvm()
    macosArm64()
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
