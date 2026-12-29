plugins {
    kotlin("jvm")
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
