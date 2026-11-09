import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension

// Jetpack Compose для Android-модуля. Применяется после android-library или android-application.
plugins {
    id("org.jetbrains.kotlin.plugin.compose")
}

fun addComposeDependencies() {
    dependencies {
        val bom = platform(libs.lib("androidx-compose-bom"))
        "implementation"(bom)
        "implementation"(libs.lib("androidx-compose-ui"))
        "implementation"(libs.lib("androidx-compose-ui-graphics"))
        "implementation"(libs.lib("androidx-compose-ui-tooling-preview"))
        "implementation"(libs.lib("androidx-compose-material3"))
        "debugImplementation"(libs.lib("androidx-compose-ui-tooling"))
        "androidTestImplementation"(bom)
    }
}

pluginManager.withPlugin("com.android.library") {
    extensions.configure<LibraryExtension> {
        buildFeatures { compose = true }
    }
    addComposeDependencies()
}

pluginManager.withPlugin("com.android.application") {
    extensions.configure<ApplicationExtension> {
        buildFeatures { compose = true }
    }
    addComposeDependencies()
}
