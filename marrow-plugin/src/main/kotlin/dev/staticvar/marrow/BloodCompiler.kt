package dev.staticvar.marrow

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import org.gradle.api.GradleException
import org.gradle.process.ExecOperations
import org.gradle.process.ExecSpec

/** The compiler and plugin versions in `release.properties`, which the plugin build also reads. */
internal object Release {
    private val properties = Properties().apply {
        checkNotNull(Release::class.java.getResourceAsStream("release.properties")).use(::load)
    }
    val bloodVersion: String = properties.getProperty("bloodVersion")
    val pluginVersion = "$bloodVersion-${properties.getProperty("marrowVersion")}"
}

private const val REQUESTED_VERSION = "BLOOD_TOOLCHAIN"
private const val DISPATCHED = "BLOOD_TOOLCHAIN_ACTIVE"
private const val STANDARD_LIBRARY = "BLOOD_STD_STORE"

private val conflictingPin = Regex("toolchain (\\S+) requested|pins Blood (\\S+),")

/** Nothing can exist below this path. */
private const val NOWHERE = "/dev/null/none"

/**
 * Builds the package in [source] with the given executable and its own standard library.
 * The environment and the files around [source] cannot select others.
 */
internal class BloodCompiler(
    private val processes: ExecOperations,
    private val blood: File,
    private val stdStore: File,
    private val source: File,
) {
    fun run(vararg arguments: Any, configure: ExecSpec.() -> Unit) {
        processes.exec {
            workingDir(source)
            commandLine(blood, *arguments)
            environment(REQUESTED_VERSION, "local")
            environment("BLOOD_TOOLCHAIN_AUTO", "0")
            environment(STANDARD_LIBRARY, stdStore)
            configure()
        }
    }

    /**
     * Fails if something selects another compiler or standard library: [requested], the executable, one of the [manifests]
     * or one of the [localLibraries]. Both lists start with the files that are nearest to [source].
     */
    fun checkLock(requested: String?, manifests: List<File>, localLibraries: List<File>) {
        if (requested != null && requested != "local" && requested != Release.bloodVersion) {
            locked("the environment variable $REQUESTED_VERSION is '$requested'", "Unset it, or set it to local or ${Release.bloodVersion}")
        }

        val version = ByteArrayOutputStream()
        run("version") { standardOutput = version }
        if (!version.toString().startsWith("blood ${Release.bloodVersion} ")) {
            locked("$blood is ${version.toString().trim()}", "Set marrow.toolchain to an unpacked Blood ${Release.bloodVersion} release")
        }

        checkPin(manifests.filter(File::isFile))
        checkStandardLibrary(localLibraries.filter(File::isFile))
    }

    private fun checkPin(manifests: List<File>) {
        val error = pinError(source) ?: return
        val pin = pinIn(error) ?: throw GradleException("Blood cannot read the toolchain pin for $source: $error")
        // The manifest of a workspace overrides the manifests of its members.
        val (workspaces, packages) = manifests.partition { it.name == "workspace.blood" }
        val manifest = (workspaces + packages).firstOrNull { pinFrom(it) == pin } ?: "the manifest that governs $source"
        locked("$manifest pins Blood $pin", "Set its toolchain field to \"${Release.bloodVersion}\" or remove the field")
    }

    /**
     * Blood ignores [STANDARD_LIBRARY] if the package or its workspace has a `std` package.
     *
     * Only Blood knows whether [source] belongs to a workspace. If it needs the given library, it reports that the library
     * is missing. If it uses a local one, it continues and reports that it cannot open its store.
     */
    private fun checkStandardLibrary(localLibraries: List<File>) {
        if (localLibraries.isEmpty()) return
        val error = ByteArrayOutputStream()
        run("--db", NOWHERE, "show", "std") {
            environment(STANDARD_LIBRARY, NOWHERE)
            standardOutput = ByteArrayOutputStream()
            errorOutput = error
            isIgnoreExitValue = true
        }
        if (STANDARD_LIBRARY in error.toString()) return
        if ("the store cannot be opened" !in error.toString()) {
            throw GradleException("Blood cannot select the standard library for $source: ${error.toString().trim()}")
        }
        val candidates = localLibraries.map(File::getParentFile)
            .filter { it.parentFile == source || it.resolveSibling("workspace.blood").isFile }
        locked("Blood would use the standard library in ${candidates.joinToString(" or ")}", "Move or remove that directory")
    }

    /**
     * What Blood reports about a pin for another version in [directory].
     *
     * Blood looks for a pin before it runs any command. Without a home directory it reports the pin and cannot switch.
     */
    private fun pinError(directory: File): String? {
        val error = ByteArrayOutputStream()
        val result = processes.exec {
            workingDir(directory)
            commandLine(blood, "help")
            environment.keys.removeAll(setOf(REQUESTED_VERSION, DISPATCHED))
            environment("BLOOD_TOOLCHAIN_AUTO", "0")
            environment("HOME", "")
            standardOutput = ByteArrayOutputStream()
            errorOutput = error
            isIgnoreExitValue = true
        }
        return if (result.exitValue == 0) null else error.toString().trim()
    }

    private fun pinIn(error: String): String? =
        conflictingPin.find(error)?.groupValues?.drop(1)?.first(String::isNotEmpty)

    /** The pin that [manifest] alone gives to [source], from a copy without the other manifests. */
    @OptIn(ExperimentalPathApi::class)
    private fun pinFrom(manifest: File): String? {
        val root = createTempDirectory("marrow")
        try {
            val directory = root.resolve(source.relativeTo(manifest.parentFile).path).createDirectories().toFile()
            // Only a directory with this file can be a member of a workspace.
            if (source.resolve("package.blood").isFile) directory.resolve("package.blood").createNewFile()
            manifest.copyTo(root.resolve(manifest.name).toFile(), overwrite = true)
            return pinError(directory)?.let(::pinIn)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun locked(conflict: String, remedy: String): Nothing = throw GradleException(
        "Marrow ${Release.pluginVersion} is locked to Blood ${Release.bloodVersion}, but $conflict. " +
            "$remedy, or use the Marrow release for the other Blood version.",
    )
}
