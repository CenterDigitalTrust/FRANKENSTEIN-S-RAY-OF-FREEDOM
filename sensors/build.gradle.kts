plugins {
    id("android-library")
}

android {
    namespace = "app.companion.sensors"
}

dependencies {
    implementation(project(":core"))
}
