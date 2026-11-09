// Доменная логика без зависимостей от Android.
plugins {
    id("jvm-core")
}
dependencies {
    // StateFlow в интерфейсах `:core` (LocalizationManager и др.) виден потребителям модуля.
    api(libs.kotlinx.coroutines.core)
}
// Тесты читают реальный контент из корня проекта (lang/, scenarios/, config/).
tasks.withType<Test>().configureEach {
    val langDir = rootProject.layout.projectDirectory.dir("lang")
    inputs.dir(langDir).withPropertyName("langDir")
    systemProperty("companion.langDir", langDir.asFile.absolutePath)
    val scenariosDir = rootProject.layout.projectDirectory.dir("scenarios")
    inputs.dir(scenariosDir).withPropertyName("scenariosDir")
    systemProperty("companion.scenariosDir", scenariosDir.asFile.absolutePath)
    val configDir = rootProject.layout.projectDirectory.dir("config")
    inputs.dir(configDir).withPropertyName("configDir")
    systemProperty("companion.configDir", configDir.asFile.absolutePath)
}
