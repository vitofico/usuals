pluginManagement {
    repositories {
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
        if (System.getenv("USUALS_CI") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
            val relayKotlin = Regex("relay-kotlin = \"([^\"]+)\"").find(file("../gradle/libs.versions.toml").readText())!!.groupValues[1]
            version("kotlin", relayKotlin)
        }
    }
}
rootProject.name = "usuals-relay"
include(":core:model", ":core:parse", ":sync", ":llm")
project(":core:model").projectDir = file("../core/model")
project(":core:parse").projectDir = file("../core/parse")
project(":sync").projectDir = file("../sync")

project(":llm").projectDir = file("../llm")
