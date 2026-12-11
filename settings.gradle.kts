pluginManagement {
    repositories {
        google()
        // KSP plugin marker downloads repeatedly failed on clean CI runners.
        // Use the same Central mirror as Robolectric, scoped to KSP only.
        maven("https://maven-central.storage-download.googleapis.com/maven2") {
            content { includeGroup("com.google.devtools.ksp") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Maven Central rate-limits large Robolectric test artifacts on CI runners.
        maven("https://maven-central.storage-download.googleapis.com/maven2") {
            content { includeGroup("org.robolectric") }
        }
        mavenCentral()
    }
}

rootProject.name = "usuals"

include(
    ":app",
    ":core:model",
    ":core:parse",
    ":data:local",
    ":llm",
    ":smart",
    ":sync",
    ":recipe",
    ":auth",
    ":capture",
    ":enrich",
    ":testing",
)
