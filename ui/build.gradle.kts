plugins {
    id("android-library")
    id("compose")
}

android {
    namespace = "app.companion.ui"
}

dependencies {
    implementation(project(":core"))
}
