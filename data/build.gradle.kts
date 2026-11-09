plugins {
    id("android-library")
}

android {
    namespace = "app.companion.data"
}

dependencies {
    implementation(project(":core"))
}
