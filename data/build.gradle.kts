plugins {
    id("android-library")
    // Room (Записи_сессий, журнал открытых записей, отметки плана; задача 20.2).
    id("android-room")
}
android {
    namespace = "app.companion.data"
    // JVM-тесты создают SQLiteFullException из android.jar; без этого конструктор заглушки бросает исключение.
    testOptions.unitTests.isReturnDefaultValues = true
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
