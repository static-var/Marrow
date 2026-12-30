import java.util.Properties

plugins {
    `kotlin-dsl`
    `maven-publish`
}

val release = Properties().apply {
    file("src/main/resources/dev/staticvar/marrow/release.properties").inputStream().use(::load)
}
group = "dev.staticvar"
version = "${release["bloodVersion"]}-${release["marrowVersion"]}"

dependencies {
    // The consumer chooses the Kotlin and Android plugin versions.
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    compileOnly("com.android.tools.build:gradle-api:9.5.3")
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

gradlePlugin {
    plugins.create("marrow") {
        id = "dev.staticvar.marrow"
        implementationClass = "dev.staticvar.marrow.MarrowPlugin"
    }
}

val pluginRepository = layout.buildDirectory.dir("repository")
publishing.repositories.maven {
    name = "build"
    url = uri(pluginRepository)
}

val bloodToolchain = tasks.register<Exec>("bloodToolchain") {
    commandLine("../scripts/toolchain")
}

tasks.test {
    dependsOn(bloodToolchain, "publishAllPublicationsToBuildRepository")
    useJUnitPlatform()
    systemProperty("junit.jupiter.execution.parallel.enabled", true)
    systemProperty("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
    inputs.dir("../native")
    inputs.file("../scripts/toolchain")
    // The files of this version only. The metadata above them has a new timestamp after each publication.
    inputs.files(fileTree(pluginRepository) { include("**/$version/*") })
        .withPropertyName("publishedPlugin")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("blood", file("../build/toolchain/blood").absolutePath)
    systemProperty("blood.archive", file("../build/toolchain/blood.tgz").absolutePath)
    systemProperty("marrow.native", file("../native").absolutePath)
    systemProperty("plugin.repository", pluginRepository.get().asFile.absolutePath)
    systemProperty("smoke.dir", layout.buildDirectory.dir("smoke").get().asFile.absolutePath)
    systemProperty("consumer.dir", layout.buildDirectory.dir("consumer").get().asFile.absolutePath)
    systemProperty("gradle.home", gradle.gradleUserHomeDir.absolutePath)
    // The consumer tests install and damage Blood, so they get their own Gradle user home.
    systemProperty("consumer.gradle.home", layout.buildDirectory.dir("gradle-home").get().asFile.absolutePath)
}
