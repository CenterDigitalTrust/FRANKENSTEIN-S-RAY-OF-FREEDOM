plugins {
    id("android-library")
    id("compose")
}
android {
    namespace = "app.companion.ui"
}
dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    // Генераторы Arb из testFixtures `:core` (AboutViewModelTest).
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlinx.coroutines.test)
    // FakeClock и SoftwareEcSigner для тестов EveningViewModel.
    testImplementation(testFixtures(project(":core")))
}
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Тесты вечернего диалога читают реальные языковые наборы и конфигурацию из корня проекта.
    val langDir = rootProject.layout.projectDirectory.dir("lang")
    inputs.dir(langDir).withPropertyName("langDir")
    systemProperty("companion.langDir", langDir.asFile.absolutePath)
    val configDir = rootProject.layout.projectDirectory.dir("config")
    inputs.dir(configDir).withPropertyName("configDir")
    systemProperty("companion.configDir", configDir.asFile.absolutePath)
}
