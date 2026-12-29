plugins {
    `kotlin-dsl`
}

group = "dev.staticvar"

dependencies {
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val bloodToolchain = tasks.register<Exec>("bloodToolchain") {
    commandLine("../scripts/toolchain")
}

tasks.test {
    dependsOn(bloodToolchain)
    useJUnitPlatform()
    inputs.dir("../native")
    inputs.file("../scripts/toolchain")
    systemProperty("blood", file("../build/toolchain/blood").absolutePath)
    systemProperty("marrow.native", file("../native").absolutePath)
    systemProperty("smoke.dir", layout.buildDirectory.dir("smoke").get().asFile.absolutePath)
    systemProperty("gradle.home", gradle.gradleUserHomeDir.absolutePath)
}
