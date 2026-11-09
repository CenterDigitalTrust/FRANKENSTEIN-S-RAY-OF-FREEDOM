// Android-приложение (:app): те же minSdk, targetSdk и версия JVM, что у библиотек.
// Отдельный convention-плагин нужен, чтобы :app применял AGP через build-logic, а не по id без версии.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    compileSdk = CompanionBuild.COMPILE_SDK

    defaultConfig {
        minSdk = CompanionBuild.MIN_SDK
        targetSdk = CompanionBuild.TARGET_SDK
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = CompanionBuild.javaVersion
        targetCompatibility = CompanionBuild.javaVersion
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(CompanionBuild.jvmTarget)
    }
}
