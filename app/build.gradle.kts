plugins {
    id("android-application")
    id("compose")
}

android {
    namespace = "app.companion"

    defaultConfig {
        applicationId = "app.companion"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(project(":sensors"))
    implementation(project(":speech"))
    implementation(project(":llm"))
    implementation(project(":ui"))
}
