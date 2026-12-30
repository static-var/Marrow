pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { maven(url = "MARROW_REPOSITORY") }
            filter { includeGroupAndSubgroups("dev.staticvar") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
rootProject.name = "consumer"
