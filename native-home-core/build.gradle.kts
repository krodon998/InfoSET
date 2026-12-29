plugins {
    kotlin("jvm") version "2.4.21"
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
tasks.test {
    useJUnit()
    testLogging { events("passed", "failed", "skipped") }
}
