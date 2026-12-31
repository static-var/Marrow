package dev.staticvar.marrow

import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.HasHostTests
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.type.ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test

internal const val ANDROID_PLUGIN = "com.android.kotlin.multiplatform.library"

/** The type of the artifact with the macOS libraries. The Android plugin does not package artifacts of this type. */
private const val HOST_LIBRARIES = "marrow-host-libraries"
private const val LIBRARY_PATH = "java.library.path"

/**
 * Lets the Android host tests of a module call its Blood packages and those of the modules that it depends on.
 * [MarrowPlugin] applies this plugin, so only modules without a Blood package need it.
 */
class MarrowHostTestPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        for (plugin in listOf(ANDROID_PLUGIN, "com.android.application", "com.android.library")) {
            project.pluginManager.withPlugin(plugin) { useHostLibraries(project) }
        }
    }
}

private fun useHostLibraries(project: Project) {
    val android = project.extensions.getByType(AndroidComponentsExtension::class.java)
    android.onVariants(android.selector().all()) { variant ->
        for (test in (variant as HasHostTests).hostTests.values) {
            val libraries = test.runtimeConfiguration.incoming
                .artifactView { attributes.attribute(ARTIFACT_TYPE_ATTRIBUTE, HOST_LIBRARIES) }.files
            test.configureTestTask { it.addToLibraryPath(libraries) }
        }
    }
}

/** Offers [libraries] to the host tests of the modules that depend on this one. */
internal fun Configuration.shareHostLibraries(libraries: List<Provider<Directory>>) {
    outgoing.variants.create(HOST_LIBRARIES) { for (directory in libraries) artifact(directory) { type = HOST_LIBRARIES } }
}

/** Android host tests run Android bytecode on the JVM, so they need the macOS libraries. */
private fun Test.addToLibraryPath(directories: FileCollection) {
    inputs.files(directories).withPathSensitivity(PathSensitivity.RELATIVE)
    // The Android plugin adds the jniLibs directories of the tests to this property later.
    doFirst {
        this as Test
        systemProperty(LIBRARY_PATH, listOfNotNull(systemProperties[LIBRARY_PATH], directories.asPath.ifEmpty { null }).joinToString(":"))
    }
}
