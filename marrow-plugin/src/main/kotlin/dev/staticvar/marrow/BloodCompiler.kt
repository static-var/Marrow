package dev.staticvar.marrow

import groovy.json.JsonSlurper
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

    private val macosArm64Url = "https://github.com/anomalyco/blood/releases/download/v$bloodVersion/blood-$bloodVersion-macos-arm64.tar.gz"

    /** The only supported build host. */
    val macosArm64 = Distribution(
        tool = "Blood",
        version = bloodVersion,
        host = "macos-arm64",
        url = macosArm64Url,
        archiveSha256 = properties.getProperty("macosArm64Sha256"),
        contentSha256 = properties.getProperty("macosArm64ContentSha256"),
        alternative = "download $macosArm64Url and set -P${BloodInstaller.ARCHIVE_PROPERTY} to its path",
    )

    /** The compiler for a host with the given values of the `os.name` and `os.arch` system properties. */
    fun distributionFor(os: String, architecture: String): Distribution {
        if (os == "Mac OS X" && architecture == "aarch64") return macosArm64
        throw GradleException(
            "Marrow $pluginVersion can build Blood packages only on macOS ARM64 with an ARM64 JDK. This JDK reports $os $architecture.",
        )
    }
}

private const val REQUESTED_VERSION = "BLOOD_TOOLCHAIN"
private const val STANDARD_LIBRARY = "BLOOD_STD_STORE"

/** The documented settings for caches, package sources and workers. The lock file pins the contents of each package. */
private val USER_SETTINGS = setOf("BLOOD_CACHE_DIR", "BLOOD_CACHE_MAX_GB", "BLOOD_JOBS", "BLOOD_PKG_CACHE", "BLOOD_PKG_OFFICIAL_REPO")

/** The variables in [environment] that Marrow passes to Blood. */
internal fun userSettings(environment: Map<String, String>) = environment.filterKeys(USER_SETTINGS::contains)

/** Whether Blood reads this value of `BLOOD_OFFLINE` as true. */
internal fun isOffline(value: String) = value.trim().lowercase() in setOf("1", "true", "yes", "on")

private val conflictingPin = Regex("toolchain (\\S+) requested|pins Blood (\\S+),")

/** Nothing can exist below this path. */
private const val NOWHERE = "/dev/null/none"

/**
 * Builds the package in [source] with the executable and the standard library in [toolchain].
 * The environment and the files around [source] cannot select others. Of the `BLOOD_*` variables, Blood gets only the
 * [settings] and those that Marrow sets.
 */
internal class BloodCompiler(
    private val processes: ExecOperations,
    private val toolchain: File,
    private val source: File,
    private val settings: Map<String, String>,
    private val offline: Boolean,
) {
    fun run(vararg arguments: Any, configure: ExecSpec.() -> Unit) {
        execute(source, *arguments) {
            environment(REQUESTED_VERSION, "local")
            environment(STANDARD_LIBRARY, toolchain.resolve("std-store"))
            configure()
        }
    }

    private fun execute(directory: File, vararg arguments: Any, configure: ExecSpec.() -> Unit) = processes.exec {
        workingDir(directory)
        commandLine(toolchain.resolve("blood"), *arguments)
        environment.keys.removeAll { it.startsWith("BLOOD_") }
        environment(settings)
        environment("BLOOD_TOOLCHAIN_AUTO", "0")
        if (offline) environment("BLOOD_OFFLINE", "1")
        configure()
    }

    /**
     * The directories of the workspace packages that the package [name] in [source] needs, also indirectly.
     * The lock file of the workspace pins the contents of all other packages.
     * Fails if the package in [source] has another name, also if [name] is somewhere else in the workspace.
     */
    fun localDependencies(name: String): List<File> {
        val remedy = "The name in $source/package.blood must be '$name'"
        val root = packageInfo(name, remedy)
        val workspace = generateSequence(source) { it.parentFile }.firstOrNull { root.path != null && it.resolve(root.path).canonicalFile == source }
            ?: throw GradleException("Blood finds the package '$name' outside $source. $remedy")
        val packages = mutableMapOf(name to root)
        val pending = ArrayDeque(root.dependencies)
        while (pending.isNotEmpty()) {
            val dependency = pending.removeFirst()
            if (dependency in packages) continue
            packages[dependency] = packageInfo(dependency).also { pending += it.dependencies }
        }
        return (packages - name).values.mapNotNull { it.path }.map { workspace.resolve(it).canonicalFile }.sorted()
    }

    /**
     * A package, with its [path] in the workspace if it is a member. A package without a workspace has the path `.`.
     * The [dependencies] do not include the standard library, which is a part of the toolchain.
     */
    private class PackageInfo(val path: String?, val dependencies: List<String>)

    private fun packageInfo(name: String, remedy: String? = null): PackageInfo {
        val output = ByteArrayOutputStream()
        run("--json", "pkg", "info", name) {
            standardOutput = output
            isIgnoreExitValue = true
        }
        val info = JsonSlurper().parseText(output.toString()) as Map<*, *>
        if (info["ok"] != true) {
            throw GradleException(listOfNotNull("Blood cannot find the dependencies of $source: ${info["error"]}", remedy).joinToString(". "))
        }
        val origin = info["source"] as Map<*, *>
        val path = if (origin["kind"] == "workspace") origin["path"] as String else null
        return PackageInfo(path, (info["deps"] as List<*>).map { it as String } - "std")
    }

    /**
     * Fails if something selects another compiler or standard library: [requested], one of the [manifests] or one of the
     * [localLibraries]. Both lists start with the files that are nearest to [source].
     */
    fun checkLock(requested: String?, manifests: List<File>, localLibraries: List<File>) {
        if (requested != null && requested != "local" && requested != Release.bloodVersion) {
            locked("the environment variable $REQUESTED_VERSION is '$requested'", "Unset it, or set it to local or ${Release.bloodVersion}")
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
        val result = execute(directory, "help") {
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
