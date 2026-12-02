plugins {
    id("android-library")
}

android {
    namespace = "app.companion.sensors"

    // Заглушки android.jar в JVM-тестах возвращают значения по умолчанию (Bitmap.recycle и т. п.).
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    // ContextCompat.registerReceiver для minSdk 30 (задача 31.1).
    implementation(libs.androidx.core)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    // LifecycleRegistry: SensorService сам является LifecycleOwner для CameraX.
    implementation(libs.androidx.lifecycle.runtime)
    // Встроенные модели (bundled): работают без сети и без Google Play Services (6.7, 6.10).
    implementation(libs.mlkit.face)
    implementation(libs.mlkit.labeling)

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Тесты читают настоящий config/sign-detectors.json.
    systemProperty("companion.configDir", rootProject.file("config").absolutePath)
}
