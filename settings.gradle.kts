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
        // Natigen macOS is not on a public registry yet; until it is, a local build is published here
        // (see apps/agent-macos/README.md). Only its group may come from mavenLocal.
        mavenLocal {
            content { includeGroup("dev.pyrlyn.macos") }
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
