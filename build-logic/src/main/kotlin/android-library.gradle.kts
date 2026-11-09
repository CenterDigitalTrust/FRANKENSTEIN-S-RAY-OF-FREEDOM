// Android-библиотека: minSdk 33, targetSdk 35, Java/Kotlin 17.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    compileSdk = CompanionBuild.COMPILE_SDK

    defaultConfig {
        minSdk = CompanionBuild.MIN_SDK
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // У библиотек targetSdk задаётся для тестов и lint.
    testOptions {
        targetSdk = CompanionBuild.TARGET_SDK
    }
    lint {
        targetSdk = CompanionBuild.TARGET_SDK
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
