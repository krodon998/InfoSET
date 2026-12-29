pluginManagement {
    repositories {
        google()
        if (System.getenv("INFOSET_CENTRAL_MIRROR") == "google") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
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
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}
rootProject.name = "InfoSETNativeHomeFoundation"
include(":native-home-core", ":native-home-app")
project(":native-home-core").projectDir = file("../native-home-core")
project(":native-home-app").projectDir = file("../native-home-app")
