pluginManagement {
    repositories {
        google()
        // Clean hosted runners hit Central rate limits while resolving plugins.
        if (System.getenv("USUALS_CI") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Keep local resolution unchanged and prefer the mirror for all CI downloads.
        maven("https://maven-central.storage-download.googleapis.com/maven2") {
            if (System.getenv("USUALS_CI") != "true") {
                content { includeGroup("org.robolectric") }
            }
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
