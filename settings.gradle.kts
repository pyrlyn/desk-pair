rootProject.name = "desk-pair"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        // Compose Multiplatform depends on AndroidX libraries published only there.
        google {
            content { includeGroupByRegex("androidx\\..*") }
        }
    }
}

include(":packages:protocol")
include(":packages:session")
include(":packages:transport-macos")
include(":packages:files")
include(":apps:shared-macos")
include(":apps:client-macos")
include(":apps:agent-macos")
include(":apps:agent-desktop")
