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
        exclusiveContent {
            forRepository { flatDir { name = "FieldMiuix"; dirs("app/libs") } }
            filter {
                includeModule("top.yukonga.miuix.kmp", "miuix-android")
                includeModule("org.jetbrains.compose.components", "components-resources-android")
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "N-Link"
include(":app")
