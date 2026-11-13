plugins {
    id("android-library")
}

android {
    namespace = "app.companion.sensors"
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.camerax.core)
    // Встроенная модель (bundled): работает без сети и без Google Play Services (6.7, 6.10).
    implementation(libs.mlkit.face)

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
