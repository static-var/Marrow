package dev.staticvar.marrow

import java.io.File
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

/** In a snapshot, stands for the digest of a package that always counts as changed. */
private const val UNTRACKED = "untracked"

/** The state of the packages in [directories], one per line. [output] is a directory that the build writes. */
internal fun snapshot(directories: List<File>, output: File) =
    directories.joinToString("") { "${packageDigest(it, output) ?: UNTRACKED} $it\n" }

/** Whether the packages in [snapshot] are still in the same state. */
internal fun isCurrent(snapshot: String, output: File) = snapshot.lineSequence().filter(String::isNotEmpty).all { line ->
    packageDigest(File(line.substringAfter(' ')), output) == line.substringBefore(' ')
}

/**
 * A digest of the package in [directory], without the packages inside it, which Blood does not read as a part of it.
 *
 * Returns null if the package contains [output] or a Gradle project. Blood also reads sources in build directories, so
 * Marrow can neither ignore such a directory nor compare it.
 * Also returns null if a symbolic link leads to [directory], because Blood rejects such a package.
 */
private fun packageDigest(directory: File, output: File): String? {
    if (directory.canonicalFile != directory) return null
    val files = mutableListOf<Path>()
    for (file in packageFiles(directory)) {
        if (file == output || file.name.endsWith(".gradle") || file.name.endsWith(".gradle.kts")) return null
        files.add(file.toPath())
    }
    return contentDigest(directory.toPath(), files)
}

/** Everything in [directory] that belongs to its package. Includes symbolic links, but not what they point to. */
private fun packageFiles(directory: File): Sequence<File> = directory.listFiles().orEmpty().asSequence().flatMap {
    when {
        !it.toPath().isDirectory(NOFOLLOW_LINKS) -> sequenceOf(it)
        it.name == ".git" || it.resolve("package.blood").toPath().isRegularFile(NOFOLLOW_LINKS) -> emptySequence()
        else -> sequenceOf(it) + packageFiles(it)
    }
}
