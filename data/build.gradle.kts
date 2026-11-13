plugins {
    id("android-library")
}
android {
    namespace = "app.companion.data"
}
dependencies {
    implementation(project(":core"))

    testImplementation(libs.junit)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
