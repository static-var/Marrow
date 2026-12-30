pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { maven(url = "MARROW_REPOSITORY") }
            filter { includeGroupAndSubgroups("dev.staticvar") }
        }
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}
rootProject.name = "consumer"
