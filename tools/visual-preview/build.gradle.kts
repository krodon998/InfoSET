plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    application
}
val cmp = "1.12.2"
dependencies {
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-arm64:$cmp")
    implementation("org.jetbrains.compose.foundation:foundation:$cmp")
    implementation("org.jetbrains.compose.ui:ui:$cmp")
    implementation("org.jetbrains.compose.animation:animation:$cmp")
}
kotlin {
    jvmToolchain(21)
    sourceSets["main"].kotlin.srcDirs("src/main/kotlin", rootDir.resolve("../../软件/src/main/kotlin/me/rerere/rikkahub/ui/pages/software/visual"))
}
application { mainClass.set("preview.MainKt") }
