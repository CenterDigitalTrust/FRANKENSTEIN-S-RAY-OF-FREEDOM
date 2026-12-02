plugins {
    id("android-library")
}
android {
    namespace = "app.companion.speech"
}
dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    // ContextCompat.registerReceiver и @RequiresApi для minSdk 30 (задача 31.1).
    implementation(libs.androidx.core)
    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.kotlinx.coroutines.test)
    // InMemoryAudioDeviceAnswers для тестов PrivateAudioRoute.
    testImplementation(testFixtures(project(":core")))
}
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
