plugins {
    id("android-application")
    id("compose")
    // Hilt через KSP (задача 27.1).
    id("android-hilt")
}

android {
    namespace = "app.companion"

    defaultConfig {
        applicationId = "app.companion"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        // BuildConfig.DEBUG для AboutViewModel. Ключей и номеров в BuildConfig нет (16.2).
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    testOptions {
        // JVM-тесты :app не запускают Android; заглушки android.jar возвращают значения по умолчанию.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(project(":sensors"))
    implementation(project(":speech"))
    implementation(project(":llm"))
    implementation(project(":ui"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // CompanionNavHost из :ui принимает NavHostController.
    implementation(libs.androidx.navigation.compose)
    // Типы :data в Hilt-модулях: CompanionDatabase (Room), DataStore, WorkManager.
    implementation(libs.room.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime)

    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(testFixtures(project(":core")))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
