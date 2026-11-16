plugins {
    id("android-library")
}
android {
    namespace = "app.companion.data"
}
dependencies {
    implementation(project(":core"))
    // Настройки, согласия и зашифрованные секреты (задача 20.4).
    implementation(libs.datastore.preferences)
    // ConsentState сериализуется сгенерированным в `:core` сериализатором.
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
