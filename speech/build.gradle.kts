plugins {
    id("android-library")
}

android {
    namespace = "app.companion.speech"
}

dependencies {
    implementation(project(":core"))
}
