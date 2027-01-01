import java.util.Properties
import org.gradle.plugin.compatibility.compatibility

plugins {
    `kotlin-dsl`
    `maven-publish`
    id("com.gradle.plugin-publish") version "2.1.1"
}

val marrowVersion = "0.4.0"
val bloodVersion = providers.gradleProperty("marrow.bloodVersion").get()
val bloodReleases = fileTree("releases") { include("*.properties") }.associateBy { it.nameWithoutExtension }
val bloodRelease = requireNotNull(bloodReleases[bloodVersion]) {
    "marrow.bloodVersion is '$bloodVersion'. The supported releases are ${bloodReleases.keys.sorted()}."
}
group = "dev.staticvar"
version = "$bloodVersion-$marrowVersion"
description = "Builds Blood packages for Kotlin Multiplatform modules and generates Kotlin bindings for them."

java {
    withSourcesJar()
}

val releaseProperties = tasks.register<WriteProperties>("releaseProperties") {
    destinationFile = layout.buildDirectory.file("release/release.properties")
    property("bloodVersion", bloodVersion)
    property("marrowVersion", marrowVersion)
    properties(Properties().apply { bloodRelease.inputStream().use(::load) }.mapKeys { "${it.key}" })
}
tasks.processResources {
    from(releaseProperties) { into("dev/staticvar/marrow") }
}
tasks.withType<Jar>().configureEach {
    metaInf.from("../LICENSE")
}

dependencies {
    // The consumer chooses the Kotlin and Android plugin versions.
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    compileOnly("com.android.tools.build:gradle-api:9.5.3")
    testImplementation(kotlin("test-junit5"))
    testImplementation("org.junit.platform:junit-platform-launcher")
}

gradlePlugin {
    website = "https://github.com/static-var/Marrow"
    vcsUrl = "https://github.com/static-var/Marrow.git"
    plugins.create("marrow") {
        id = "dev.staticvar.marrow"
        displayName = "Marrow"
        description = project.description
        implementationClass = "dev.staticvar.marrow.MarrowPlugin"
        tags = listOf("blood", "kotlin", "kotlin-multiplatform", "native", "bindings", "jni", "android", "ios", "kotlin-js", "wasm")
        compatibility { features { configurationCache = true } }
    }
    plugins.create("marrowHostTest") {
        id = "dev.staticvar.marrow.host-test"
        displayName = "Marrow host tests"
        description = "Lets the Android host tests of a module call the Blood packages of the modules that it depends on."
        implementationClass = "dev.staticvar.marrow.MarrowHostTestPlugin"
        tags = listOf("blood", "kotlin", "native", "jni", "android", "testing")
        compatibility { features { configurationCache = true } }
    }
}

val pluginRepository = layout.buildDirectory.dir("repository")
publishing {
    repositories.maven {
        name = "build"
        url = uri(pluginRepository)
    }
    // The Gradle plugin for plugin development adds the JARs to the publication with this name.
    publications.create<MavenPublication>("pluginMaven") {
        pom {
            name = "Marrow Gradle plugin"
            description = project.description
        }
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            url = gradlePlugin.website
            licenses {
                license {
                    name = "MIT"
                    url = "https://opensource.org/license/mit"
                }
            }
            scm {
                url = gradlePlugin.website
                connection = gradlePlugin.vcsUrl.map { "scm:git:$it" }
            }
        }
    }
}

/** The release that `upgradeTest` starts from and returns to. */
val baseline = providers.gradleProperty("marrow.baseline").orNull

val bloodToolchain = tasks.register<Exec>("bloodToolchain") {
    commandLine(listOfNotNull("../scripts/toolchain", bloodVersion, baseline?.takeIf { it in bloodReleases }))
}

tasks.withType<Test>().configureEach {
    dependsOn(bloodToolchain, "publishAllPublicationsToBuildRepository")
    systemProperty("junit.jupiter.execution.parallel.enabled", true)
    systemProperty("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
    inputs.dir("../native")
    inputs.file("../scripts/toolchain")
    // The files of this version only. The metadata above them has a new timestamp after each publication.
    inputs.files(fileTree(pluginRepository) { include("**/$version/*") })
        .withPropertyName("publishedPlugin")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("blood", file("../build/toolchain/$bloodVersion/release/blood").absolutePath)
    systemProperty("toolchains", file("../build/toolchain").absolutePath)
    systemProperty("marrow.native", file("../native").absolutePath)
    systemProperty("plugin.repository", pluginRepository.get().asFile.absolutePath)
    systemProperty("smoke.dir", layout.buildDirectory.dir("smoke").get().asFile.absolutePath)
    systemProperty("consumer.dir", layout.buildDirectory.dir("consumer").get().asFile.absolutePath)
    systemProperty("gradle.home", gradle.gradleUserHomeDir.absolutePath)
    // The consumer tests install and damage Blood, so they get their own Gradle user home.
    systemProperty("consumer.gradle.home", layout.buildDirectory.dir("gradle-home").get().asFile.absolutePath)
}

tasks.test {
    useJUnitPlatform { excludeTags("upgrade") }
}

// The baseline must be in the repository already. scripts/check-compatibility publishes it.
tasks.register<Test>("upgradeTest") {
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("upgrade") }
    inputs.files(fileTree(pluginRepository) { include("**/$baseline-$marrowVersion/*") })
        .withPropertyName("publishedBaseline")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("baseline", baseline)
    val selected = baseline
    val supported = bloodReleases.keys.sorted()
    doFirst {
        require(selected in supported) { "Set marrow.baseline to the Blood version before the upgrade, one of $supported." }
    }
}
