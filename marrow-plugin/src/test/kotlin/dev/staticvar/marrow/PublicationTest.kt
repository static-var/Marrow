package dev.staticvar.marrow

import java.io.File
import java.util.Properties
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reads the files that the plugin build published for this Blood release. */
class PublicationTest {
    private val version = Release.pluginVersion

    @Test fun markersSelectThisImplementation() {
        for (id in listOf("dev.staticvar.marrow", "dev.staticvar.marrow.host-test")) {
            val marker = published(id, "$id.gradle.plugin", ".pom")
            assertEquals("1", marker.xpath("count(//dependency)"), id)
            assertEquals(
                "dev.staticvar:marrow-plugin:$version",
                marker.xpath("concat(//dependency/groupId, ':', //dependency/artifactId, ':', //dependency/version)"),
                id,
            )
            assertDescribed(marker)
        }
        assertDescribed(implementation(".pom"))
    }

    @Test fun implementationPinsTheCheckedInRelease() {
        val packaged = ZipFile(implementation(".jar")).use { jar ->
            jar.getInputStream(jar.getEntry("dev/staticvar/marrow/release.properties")).use { Properties().apply { load(it) } }
        }
        assertEquals(version, "${packaged.remove("bloodVersion")}-${packaged.remove("marrowVersion")}")
        val pins = File("releases/${Release.bloodVersion}.properties").inputStream().use { Properties().apply { load(it) } }
        assertEquals(pins, packaged)
    }

    @Test fun sourcesJarHasTheKotlinSources() {
        val sources = implementation("-sources.jar")
        // Gradle finds the sources through this file. Each publication replaces it, but an old JAR can stay in the repository.
        assertTrue("\"${sources.name}\"" in implementation(".module").readText(), "The publication has no ${sources.name}")
        val packaged = ZipFile(sources).use { jar ->
            jar.entries().toList().filter { it.name.endsWith(".kt") }
                .associate { it.name to jar.getInputStream(it).reader().readText() }
        }
        val directory = File("src/main/kotlin")
        val expected = directory.walk().filter { it.isFile }.associate { it.relativeTo(directory).path to it.readText() }
        assertEquals(expected.keys, packaged.keys)
        assertEquals(expected, packaged)
    }

    @Test fun archivesHaveTheProjectLicense() {
        for (suffix in listOf(".jar", "-sources.jar", "-javadoc.jar")) {
            val license = ZipFile(implementation(suffix)).use { jar ->
                jar.getInputStream(jar.getEntry("META-INF/LICENSE")).reader().readText()
            }
            assertEquals(File("../LICENSE").readText(), license, suffix)
        }
    }

    private fun assertDescribed(pom: File) {
        for (field in listOf("name", "description", "url", "scm/url", "scm/connection")) {
            assertTrue(pom.xpath("/project/$field").isNotBlank(), "${pom.name} has no $field")
        }
        assertEquals("MIT", pom.xpath("/project/licenses/license/name"), pom.name)
    }

    private fun implementation(suffix: String) = published("dev.staticvar", "marrow-plugin", suffix)

    private fun published(group: String, artifact: String, suffix: String) =
        File(System.getProperty("plugin.repository"), "${group.replace('.', '/')}/$artifact/$version/$artifact-$version$suffix")

    private fun File.xpath(expression: String): String =
        XPathFactory.newInstance().newXPath().evaluate(expression, DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(this))
}
