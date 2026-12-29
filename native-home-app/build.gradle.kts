plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.infoset.home"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    defaultConfig {
        applicationId = "com.infoset.home"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1-foundation"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    // The foundation deliberately has no release artifact or production migration receiver.
    beforeVariants(selector().all()) { variant ->
        if (variant.buildType != "debug") variant.enable = false
    }
}

dependencies {
    implementation(project(":native-home-core"))
    implementation(libs.kotlinx.serialization.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
