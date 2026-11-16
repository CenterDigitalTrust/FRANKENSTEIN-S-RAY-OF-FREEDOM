// Room через KSP для Android-модуля. Применяется после android-library.
// KSP в classpath build-logic, поэтому id без версии работает здесь, а в plugins {} модуля — нет.
// Схема базы выгружается в <module>/schemas для будущих миграций.
import com.google.devtools.ksp.gradle.KspExtension

plugins {
    id("com.google.devtools.ksp")
}

extensions.configure<KspExtension> {
    arg("room.schemaLocation", layout.projectDirectory.dir("schemas").asFile.absolutePath)
}

dependencies {
    "implementation"(libs.lib("room-runtime"))
    "implementation"(libs.lib("room-ktx"))
    "ksp"(libs.lib("room-compiler"))
}
