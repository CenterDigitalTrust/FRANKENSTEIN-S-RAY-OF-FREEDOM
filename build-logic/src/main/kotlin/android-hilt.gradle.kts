// Hilt через KSP для Android-модуля (:app, задача 27.1). Применяется после android-application.
// Плагины KSP и Hilt в classpath build-logic, поэтому id без версии работает здесь, а в plugins {} модуля — нет.
plugins {
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

dependencies {
    "implementation"(libs.lib("hilt-android"))
    "ksp"(libs.lib("hilt-compiler"))
}
