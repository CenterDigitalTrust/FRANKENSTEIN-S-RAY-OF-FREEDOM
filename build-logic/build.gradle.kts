import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Плагины, которые применяют convention-плагины. Подключены как implementation,
    // чтобы precompiled-скрипты могли применять их по id без версии.
    implementation(libs.android.gradlePlugin)
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.kotlin.serializationPlugin)
    implementation(libs.kotlin.composeCompilerPlugin)
    implementation(libs.ksp.gradlePlugin)
    // Hilt для :app (задача 27.1).
    implementation(libs.hilt.gradlePlugin)
}
