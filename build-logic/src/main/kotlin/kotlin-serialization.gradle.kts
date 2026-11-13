// kotlinx.serialization для Android-модуля. Применяется после android-library.
// Плагин уже в classpath build-logic, поэтому здесь id без версии работает,
// а в plugins {} самого модуля — нет.
plugins {
    id("org.jetbrains.kotlin.plugin.serialization")
}

dependencies {
    "implementation"(libs.lib("kotlinx-serialization-json"))
}
