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
    // FileProvider для экспорта Записей_сессий (задача 20.5).
    implementation(libs.androidx.core)
    // ConsentState сериализуется сгенерированным в `:core` сериализатором.
    implementation(libs.kotlinx.serialization.json)
    // RetentionWorker (задача 20.6). Версия 2.8.1 уже есть в кэше Gradle; CoroutineWorker в ней только в -ktx,
    // поэтому воркер синхронный.
    implementation(libs.work.runtime)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // InMemorySessionStore, InMemoryReminderLogStore и FakeClock для тестов срока хранения и удаления данных.
    testImplementation(testFixtures(project(":core")))

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
