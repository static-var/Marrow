package dev.staticvar.marrow

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isExecutable
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.gradle.api.GradleException
import org.gradle.kotlin.dsl.support.serviceOf
import org.gradle.process.ExecOperations
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir

/** Installs a small archive in place of Blood. */
class BloodInstallerTest {
    @TempDir lateinit var temporary: Path

    private val downloads = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val processes by lazy {
        ProjectBuilder.builder().withProjectDir(temporary.resolve("project").toFile()).build().serviceOf<ExecOperations>()
    }
    private val cache get() = temporary.resolve("home/cache")
    private lateinit var archive: Path
    private lateinit var distribution: Distribution

    /** The bytes that the server sends. */
    private lateinit var response: ByteArray

    @BeforeTest fun publish() {
        archive = pack("release", "#!/bin/sh\necho release\n")
        response = archive.readBytes()
        server.createContext("/") { exchange ->
            downloads.incrementAndGet()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        distribution = distribution(contentDigest(temporary.resolve("release")))
    }

    @AfterTest fun stop() = server.stop(0)

    @Test fun downloadsOnceAndThenWorksOffline() {
        val installed = install()
        assertInstalled(installed)
        assertEquals(installed, install(offline = true))
        assertEquals(1, downloads.get())
        for (key in listOf(distribution.version, distribution.host, distribution.archiveSha256)) assertContains(installed.name, key)
    }

    @Test fun reportsAMissingInstallationOffline() {
        val message = assertFailsWith<GradleException> { install(offline = true) }.message!!
        assertContains(message, "Marrow needs Blood 1.2.3 for test-host")
        assertContains(message, "the build is offline. Build once without --offline and BLOOD_OFFLINE, or use the alternative.")
        assertNothingInstalled()
        assertEquals(0, downloads.get())
    }

    @Test fun installsAGivenArchiveOffline() {
        assertInstalled(install(archive = archive.toFile(), offline = true))
        assertEquals(0, downloads.get())
        assertTrue(archive.exists())
    }

    @Test fun rejectsAGivenArchiveWithoutADownload() {
        val other = pack("other", "#!/bin/sh\necho other\n").toFile()
        assertContains(assertFailsWith<GradleException> { install(archive = other) }.message!!, "$other is not the archive of Blood 1.2.3")
        assertFailsWith<GradleException> { install(archive = temporary.resolve("missing").toFile()) }
        assertNothingInstalled()
        assertEquals(0, downloads.get())
    }

    @Test fun recoversFromAnIncompleteDownload() {
        val complete = response
        response = complete.copyOf(complete.size / 2)
        assertFailsWith<GradleException> { install() }
        assertNothingInstalled()

        // What a killed build leaves.
        cache.resolve("${cache.listDirectoryEntries().single().name.removeSuffix(".lock")}.staging/content").createDirectories()
            .resolve("blood").writeText("partial")
        response = complete
        assertInstalled(install())
    }

    @Test fun replacesAModifiedInstallation() {
        val installed = install()
        val blood = installed.resolve("blood")
        val changes = listOf<() -> Unit>(
            { blood.writeText("changed") },
            { blood.toFile().setExecutable(false) },
            { blood.deleteExisting() },
            { installed.resolve("std-store/added").writeText("") },
            { installed.resolve("std-store/empty").createDirectories() },
        )
        for (change in changes) {
            change()
            assertFailsWith<GradleException> { install(offline = true) }
            assertInstalled(install())
        }
        assertEquals(1 + changes.size, downloads.get())
    }

    @Test fun replacesSymbolicLinksAndKeepsTheirTargets() {
        val installed = install()
        for (name in listOf("", "std-store", "blood")) {
            val path = if (name.isEmpty()) installed else installed.resolve(name)
            val target = temporary.resolve("target-$name")
            path.moveTo(target)
            path.createSymbolicLinkPointingTo(target)
            assertInstalled(install())
            assertTrue(target.exists(), "$target")
            if (target.isDirectory()) assertTrue(target.listDirectoryEntries().isNotEmpty(), "$target")
        }
    }

    @Test fun parallelBuildsShareOneDownload() {
        val executor = Executors.newFixedThreadPool(8)
        try {
            val installed = executor.invokeAll(List(8) { Callable { install() } }).map { it.get() }
            assertInstalled(installed.distinct().single())
        } finally {
            executor.shutdownNow()
        }
        assertEquals(1, downloads.get())
    }

    @Test fun unpacksOnlyTheFilesThatTheToolNeeds() {
        val needed = temporary.resolve("needed")
        needed.resolve("std-store").createDirectories().resolve("std").writeText("library")
        archive = pack("release", "#!/bin/sh\necho release\n", compression = "--xz")
        response = archive.readBytes()
        distribution = distribution(contentDigest(needed), files = listOf("./std-store/std"))

        val installed = install()
        assertEquals(listOf("std-store"), installed.listDirectoryEntries().map { it.name })
        assertEquals("library", installed.resolve("std-store/std").readText())
        assertEquals(installed, install(offline = true))
    }

    @Test fun supportsOnlyMacosArm64() {
        assertEquals("macos-arm64", Release.distributionFor("Mac OS X", "aarch64").host)
        for ((os, architecture) in listOf("Mac OS X" to "x86_64", "Linux" to "aarch64", "Windows 11" to "amd64")) {
            val error = assertFailsWith<GradleException> { Release.distributionFor(os, architecture) }
            assertContains(error.message!!, "$os $architecture")
        }
    }

    private fun distribution(contentSha256: String, files: List<String> = emptyList()) = Distribution(
        tool = "Blood",
        version = "1.2.3",
        host = "test-host",
        url = "http://${server.address.hostString}:${server.address.port}/archive",
        archiveSha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(response)),
        files = files,
        contentSha256 = contentSha256,
        alternative = "use the alternative",
    )

    private fun install(archive: File? = null, offline: Boolean = false) =
        BloodInstaller(processes, distribution, cache, archive, offline).install().toPath()

    private fun assertInstalled(directory: Path) {
        assertEquals("#!/bin/sh\necho release\n", directory.resolve("blood").readText())
        assertTrue(directory.resolve("blood").isExecutable())
        assertEquals(listOf("std"), directory.resolve("std-store").listDirectoryEntries().map { it.name })
        assertEquals(listOf(directory), installations())
    }

    private fun assertNothingInstalled() = assertEquals(emptyList(), installations())

    private fun installations() = Files.list(cache).use { paths -> paths.filter { it.isDirectory() }.toList() }

    private fun pack(name: String, blood: String, compression: String = "--gzip"): Path {
        val content = temporary.resolve(name)
        content.resolve("std-store").createDirectories().resolve("std").writeText("library")
        content.resolve("blood").apply { writeText(blood) }.toFile().setExecutable(true)
        val archive = temporary.resolve("$name.tar")
        assertEquals(0, ProcessBuilder("/usr/bin/tar", "-c", compression, "-f", "$archive", "-C", "$content", ".").inheritIO().start().waitFor())
        return archive
    }
}
