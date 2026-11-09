plugins {
    id("android-library")
}

android {
    namespace = "app.companion.llm"
}

dependencies {
    implementation(project(":core"))
}
