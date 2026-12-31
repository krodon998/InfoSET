pluginManagement {
    includeBuild("build-logic")

    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (System.getenv("INFOSET_CENTRAL_MIRROR") == "google") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
        maven("https://repo.itextsupport.com/android")
    }
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "io.objectbox") {
                useModule("io.objectbox:objectbox-gradle-plugin:${requested.version}")
            }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Avoid rate-limited misses on Central for artifacts published on JitPack.
        // Keep JitPack as a fallback for transitive dependencies, as in 1211.
        val jitpackGroups = listOf(
            "com.github.rikkahub",
            "com.github.rikkahub.mcp-kotlin-sdk",
            "com.github.re-ovo.bettertext",
            "com.termux.termux-app",
        )
        google()
        if (System.getenv("INFOSET_CENTRAL_MIRROR") == "google") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/") {
                content { jitpackGroups.forEach { group -> excludeGroup(group) } }
            }
        }
        mavenCentral {
            content { jitpackGroups.forEach { group -> excludeGroup(group) } }
        }
        maven("https://jitpack.io")
        mavenLocal()
    }
}

rootProject.name = "InfoSET"
include(":app")
include(":ai")
include(":search")
include(":speech")
include(":common")
include(":document")
include(":web")
include(":material3")
include(":ui")
include(":workspace")
include(":terminal")
include(":app:baselineprofile")
include(":mediagen")
include(":oauth")
