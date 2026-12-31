pluginManagement {
    repositories {
        // To test a local build of Marrow, pass -Pmarrow.repository=<absolute path of its repository>.
        providers.gradleProperty("marrow.repository").orNull?.let { repository ->
            exclusiveContent {
                forRepository { maven(url = repository) }
                filter {
                    includeGroupAndSubgroups("dev.staticvar.marrow")
                    includeModule("dev.staticvar", "marrow-plugin")
                }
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
