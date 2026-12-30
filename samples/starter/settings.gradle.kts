pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { maven(url = providers.gradleProperty("marrow.repository").get()) }
            filter {
                includeGroupAndSubgroups("dev.staticvar.marrow")
                includeModule("dev.staticvar", "marrow-plugin")
            }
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
rootProject.name = "starter"
