package dev.staticvar.marrow

import dev.staticvar.marrow.bindings.LibraryNames

/**
 * What to build for one Kotlin target.
 *
 * The first configured entry supplies the header for the shared Kotlin sources, so targets that need fewer tools come first.
 * Linux comes last to keep its linker out of builds for the other platforms.
 */
enum class NativeTarget(internal val triple: String, internal val emit: String) {
    JVM("macos-arm64", "cdylib"),
    MACOS("macos-arm64", "staticlib"),
    IOS_SIMULATOR("ios-sim-arm64", "staticlib"),
    IOS("ios-arm64", "staticlib"),
    ANDROID("android-arm64", "cdylib"),
    LINUX_X64("linux-x64", "staticlib"),
    LINUX_ARM64("linux-arm64", "staticlib"),
    ;

    internal val isMacos get() = this == JVM || this == MACOS

    internal val isLinux get() = this == LINUX_X64 || this == LINUX_ARM64

    internal val taskSuffix = name.split('_').joinToString("") { it.lowercase().replaceFirstChar(Char::uppercase) }

    internal fun bloodFile(names: LibraryNames) = when (this) {
        JVM -> names.bloodDylib
        ANDROID -> "lib${names.bloodLibrary}.so"
        MACOS, IOS_SIMULATOR, IOS, LINUX_X64, LINUX_ARM64 -> names.staticLibrary
    }
}
