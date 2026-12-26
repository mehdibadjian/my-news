pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "SignalEngine"

include(":app")
include(":core:model")
include(":core:database")
include(":core:network")
include(":core:ai-edge")
include(":feature:ingestion")
include(":feature:digest")
include(":feature:rag-chat")
include(":feature:sharing")
include(":feature:widget")
