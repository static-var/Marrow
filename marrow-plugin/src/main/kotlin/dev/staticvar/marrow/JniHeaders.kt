package dev.staticvar.marrow

import java.io.File
import javax.inject.Inject
import org.gradle.api.GradleException
import org.gradle.internal.jvm.inspection.JavaInstallationRegistry

private val HEADERS = listOf("include/jni.h", "include/darwin/jni_md.h")

/**
 * Finds a JDK with the JNI headers for macOS. Some runtimes, such as the one in Android Studio, have a compiler but no headers.
 *
 * Gradle has no public API that lists the JDKs it detects. The public toolchain service finds one JDK for each version,
 * does not check for headers, and can download a JDK. Only builds that need this search load the internal API.
 */
internal abstract class JniHeaders @Inject constructor(private val installations: JavaInstallationRegistry) {
    /** Any JDK is suitable, because the headers are compatible. The order only keeps the choice stable. */
    fun detect(): File? = installations.toolchains().map { it.location.location }.sorted().firstOrNull(::hasJniHeaders)
}

/** Returns the `include` directory of [selected], or else of [current], the JDK that runs Gradle, or else of one from [detect]. */
internal fun jniHeaders(selected: File?, current: File, detect: () -> File?): File {
    if (selected != null && !hasJniHeaders(selected)) {
        throw GradleException(
            "marrow.jdkHome is $selected, but this directory does not have ${HEADERS.joinToString(" and ")}. " +
                "Set it to the home directory of a full JDK, or remove it to let Marrow find one.",
        )
    }
    val home = selected ?: current.takeIf(::hasJniHeaders) ?: detect() ?: throw GradleException(
        "Marrow needs ${HEADERS.joinToString(" and ")} from a JDK for the JVM library. The JDK that runs Gradle, $current, " +
            "does not have them, and neither does a JDK that the Gradle task javaToolchains lists. " +
            "Install a full JDK or set marrow.jdkHome, in the build script or as a Gradle property, to the home directory of one.",
    )
    return home.resolve("include")
}

private fun hasJniHeaders(home: File) = HEADERS.all { home.resolve(it).isFile }
