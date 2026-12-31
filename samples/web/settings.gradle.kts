pluginManagement {
    includeBuild("../../marrow-plugin")
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
rootProject.name = "web"
include("probe", "words")
