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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Kinetry"
include(":app")
include(":core")
// Theme, UI kit, pose glyph, fonts and their strings, shared by :app and later feature modules.
include(":core:designsystem")
// The only network code (download-only, docs/diet-plan.md §7).
include(":core:net")
// In-app updates: Play In-App Updates for Play installs, the update policy's state and the session guard's user.
include(":core:update")
// The diet module: food packs, their downloader and food search (UI from D2).
include(":feature:diet")
// The 3D human viewer (M2): GLES 3 surfaces, the GL thread, the body pack download and its screens.
include(":feature:human3d")
