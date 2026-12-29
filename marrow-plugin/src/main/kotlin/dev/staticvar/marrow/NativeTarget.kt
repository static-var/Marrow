package dev.staticvar.marrow

import dev.staticvar.marrow.bindings.BindingSpec

/**
 * What to build for one Kotlin target.
 *
 * The first configured entry supplies the header for the shared Kotlin sources, so targets that need fewer tools come first.
 */
enum class NativeTarget(internal val triple: String, internal val emit: String) {
    JVM("macos-arm64", "cdylib"),
    MACOS("macos-arm64", "staticlib"),
    IOS_SIMULATOR("ios-sim-arm64", "staticlib"),
    IOS("ios-arm64", "staticlib"),
    ANDROID("android-arm64", "cdylib"),
    ;

    internal val taskSuffix = name.split('_').joinToString("") { it.lowercase().replaceFirstChar(Char::uppercase) }

    internal fun bloodFile(spec: BindingSpec) = when (this) {
        JVM -> spec.bloodDylib
        ANDROID -> "lib${spec.bloodLibrary}.so"
        MACOS, IOS_SIMULATOR, IOS -> spec.staticLibrary
    }
}
