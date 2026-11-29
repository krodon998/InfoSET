plugins {
    id("com.android.application") version "9.4.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}
android {
    namespace = "sample.dock"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig { applicationId = "dev.infosetlab.dockprobe"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "0.1-debug" }
}
dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3:1.5.0-rc01")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("dev.chrisbanes.haze:haze-glass-material3:2.1.0")
    implementation("dev.chrisbanes.haze:haze-glass:2.1.0")
}
