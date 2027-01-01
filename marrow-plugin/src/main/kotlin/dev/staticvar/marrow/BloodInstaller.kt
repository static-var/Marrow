@file:OptIn(ExperimentalPathApi::class)

package dev.staticvar.marrow

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.fileSize
import kotlin.io.path.inputStream
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isExecutable
import kotlin.io.path.isRegularFile
import kotlin.io.path.moveTo
import kotlin.io.path.outputStream
import kotlin.io.path.relativeTo
import org.gradle.api.GradleException
import org.gradle.api.logging.Logging
import org.gradle.process.ExecOperations

private const val CONNECT_TIMEOUT_MILLIS = 30_000
private const val READ_TIMEOUT_MILLIS = 60_000

/** The official archive of one release of a tool for one build host. */
internal class Distribution(
    val tool: String,
    val version: String,
    val host: String,
    val url: String,
    val archiveSha256: String,
    /** The files in the archive that the tool needs. Empty for all of them. */
    val files: List<String> = emptyList(),
    /** The [contentDigest] of the unpacked files. */
    val contentSha256: String,
    /** What an offline build can do instead of a download. */
    val alternative: String,
)

/**
 * Keeps one verified copy of [distribution] in [cache], which all builds of a user share.
 * It comes from [archive] if that is given, otherwise from the network.
 */
internal class BloodInstaller(
    private val processes: ExecOperations,
    private val distribution: Distribution,
    private val cache: Path,
    private val archive: File?,
    private val offline: Boolean,
) {
    private val name = "${distribution.version}-${distribution.host}-${distribution.archiveSha256}"
    private val installation = cache.resolve(name)
    private val staging = cache.resolve("$name.staging")

    /** Returns the installation. Installs it first if it is missing or if any file in it differs from the release. */
    fun install(): File {
        exclusively { if (!isValid()) replace() }
        return installation.toFile()
    }

    private fun isValid() =
        installation.isDirectory(NOFOLLOW_LINKS) && contentDigest(installation) == distribution.contentSha256

    private fun exclusively(action: () -> Unit) {
        cache.createDirectories()
        val lock = cache.resolve("$name.lock")
        // A file lock belongs to the whole JVM. Gradle can load this class more than once there, but interned strings are shared.
        synchronized(lock.toString().intern()) {
            FileChannel.open(lock, CREATE, WRITE).use { channel -> channel.lock().use { action() } }
        }
    }

    private fun replace() {
        staging.deleteRecursively()
        staging.createDirectory()
        try {
            val verified = staging.resolve("archive")
            fetch(verified)
            val content = staging.resolve("content").createDirectory()
            // The tar of macOS can read xz without another program.
            processes.exec { commandLine(listOf("/usr/bin/tar", "-xf", verified, "-C", content) + distribution.files) }
            val digest = contentDigest(content)
            if (digest != distribution.contentSha256) {
                throw GradleException("The unpacked files of $title have the digest $digest instead of ${distribution.contentSha256}.")
            }
            installation.deleteRecursively()
            content.moveTo(installation, ATOMIC_MOVE)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Copies the archive to [target] and verifies the bytes of that copy. */
    private fun fetch(target: Path) {
        val origin = archive?.path ?: distribution.url
        val digest = sha256()
        try {
            open().use { input -> DigestOutputStream(target.outputStream(), digest).use { input.copyTo(it) } }
        } catch (e: IOException) {
            throw GradleException("Marrow cannot copy $title from $origin to $target: $e", e)
        }
        val actual = digest.hex()
        if (actual != distribution.archiveSha256) {
            throw GradleException(
                "$origin is not the archive of $title. Its SHA-256 digest is $actual instead of ${distribution.archiveSha256}.",
            )
        }
    }

    private fun open(): InputStream {
        if (archive != null) return archive.inputStream()
        if (offline) {
            throw GradleException(
                "Marrow needs $title, but $installation is missing or modified and the build is offline. " +
                    "Build once without --offline and BLOOD_OFFLINE, or ${distribution.alternative}.",
            )
        }
        Logging.getLogger(BloodInstaller::class.java).lifecycle("Downloading $title from ${distribution.url}")
        val connection = URI(distribution.url).toURL().openConnection()
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        return connection.getInputStream()
    }

    private val title get() = "${distribution.tool} ${distribution.version} for ${distribution.host}"

    companion object {
        const val ARCHIVE_PROPERTY = "marrow.toolchainArchive"
    }
}

/** A digest of the path, type, executable flag and bytes of the [files] in [directory]. It does not follow symbolic links. */
internal fun contentDigest(directory: Path, files: List<Path> = Files.walk(directory).use { it.toList() }): String {
    val digest = sha256()
    val paths = files.associateBy { it.relativeTo(directory).invariantSeparatorsPathString }
    for ((name, path) in paths.toSortedMap()) {
        val isFile = path.isRegularFile(NOFOLLOW_LINKS)
        val type = when {
            path.isDirectory(NOFOLLOW_LINKS) -> "directory"
            !isFile -> "other"
            path.isExecutable() -> "executable ${path.fileSize()}"
            else -> "file ${path.fileSize()}"
        }
        digest.update("$type $name\n".toByteArray())
        if (isFile) path.inputStream().use { it.copyTo(DigestOutputStream(OutputStream.nullOutputStream(), digest)) }
    }
    return digest.hex()
}

private fun sha256() = MessageDigest.getInstance("SHA-256")

private fun MessageDigest.hex() = HexFormat.of().formatHex(digest())
