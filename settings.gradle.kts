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
        google()
        if (System.getenv("INFOSET_CENTRAL_MIRROR") == "google") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        val jitpack = maven("https://jitpack.io")
        // Central can rate-limit negative lookups before Gradle reaches these JitPack modules.
        exclusiveContent {
            forRepositories(jitpack)
            filter {
                includeGroup("com.github.rikkahub")
                includeGroup("com.github.rikkahub.mcp-kotlin-sdk")
                includeGroup("com.github.re-ovo.bettertext")
            }
        }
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
