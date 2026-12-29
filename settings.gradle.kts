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

rootProject.name = "Orbit"
include(":app")

// The llama.cpp JNI binding. A module of its own rather than folder in :app so
// that native build configuration — NDK version, CMake version, ABI filters —
// stays out of the app's build file, and so the app has exactly one line of
// dependency on it.
include(":llama")
