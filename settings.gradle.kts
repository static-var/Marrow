pluginManagement {
    includeBuild("marrow-plugin")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "marrow"
include(":benchmarks")
include(":samples:words")
include(":samples:shrunk")
