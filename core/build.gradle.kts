// Доменная логика без зависимостей от Android.
plugins {
    id("jvm-core")
}

dependencies {
    // StateFlow в интерфейсах `:core` (LocalizationManager и др.) виден потребителям модуля.
    api(libs.kotlinx.coroutines.core)
}
