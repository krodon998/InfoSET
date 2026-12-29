// One shared plugin classloader and compiler for the isolated native-home build.
// AGP's built-in Kotlin is retained: its default 2.2.x cannot consume 2.4 metadata.
// Official upgrade route: developer.android.com/build/releases/agp-9-0-0-release-notes
// #runtime-dependency-on-kotlin-gradle-plugin-upgrade
buildscript {
    repositories {
        google()
        if (System.getenv("INFOSET_CENTRAL_MIRROR") == "google") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("com.android.tools.build:gradle:9.4.0")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}
