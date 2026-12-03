import com.android.build.api.artifact.SingleArtifact
import javax.inject.Inject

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
        testInstrumentationRunner = "app.companion.CompanionTestRunner"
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

    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.kotlinx.serialization.json)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // LogoAssetsTest (24.5) читает ресурсы логотипа :app и :ui: их смена перезапускает тест.
    inputs.files(
        fileTree("src/main/res") { include("mipmap-*/ic_launcher*", "drawable*/ic_launcher*") },
        fileTree("../ui/src/main/res") { include("mipmap-*/companion_logo*", "drawable*/companion_logo*") },
    ).withPropertyName("logoResources").withPathSensitivity(PathSensitivity.RELATIVE)
}

/**
 * Копирует контент из корня проекта в assets APK (9.2, 9.4, 19.6): JSON-файлы верхнего уровня папок
 * `lang`, `scenarios` и `config`. Берутся только файлы с расширением `.json` из этих трёх папок, поэтому
 * тестовые наборы `test-legal-questions.{tag}.txt`, подпапка `scenarios/schema` (только для редакторов) и
 * любые другие файлы корня (ключи, архивы) в APK не попадают. Результат лежит в `build/` и не коммитится.
 */
abstract class CopyContentAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val langFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val scenarioFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val configFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun copy() {
        fs.sync {
            into(outputDir.get().asFile)
            from(langFiles) { into("lang") }
            from(scenarioFiles) { into("scenarios") }
            from(configFiles) { into("config") }
        }
    }
}

val contentRoot: Directory = rootProject.layout.projectDirectory

/** Только `*.json` верхнего уровня папки [name] корня проекта; подпапки не входят. */
fun contentJson(name: String): FileTree = contentRoot.dir(name).asFileTree.matching { include("*.json") }

val copyContentAssets = tasks.register<CopyContentAssets>("copyContentAssets") {
    langFiles.from(contentJson("lang"))
    scenarioFiles.from(contentJson("scenarios"))
    configFiles.from(contentJson("config"))
    outputDir.set(layout.buildDirectory.dir("generated/contentAssets"))
}

androidComponents {
    onVariants { variant ->
        // Сгенерированная папка становится источником assets варианта; merge*Assets зависит от копирования.
        variant.sources.assets?.addGeneratedSourceDirectory(copyContentAssets, CopyContentAssets::outputDir)

        if (variant.name == "debug") {
            // ContentAssetsTest проверяет объединённые assets отладочной сборки (результат mergeDebugAssets).
            val mergedAssets = variant.artifacts.get(SingleArtifact.ASSETS)
            tasks.withType<Test>().configureEach {
                if (name == "testDebugUnitTest") {
                    inputs.dir(mergedAssets).withPropertyName("mergedDebugAssets").withPathSensitivity(PathSensitivity.RELATIVE)
                    jvmArgumentProviders.add(
                        CommandLineArgumentProvider {
                            listOf("-Dcompanion.mergedAssetsDir=${mergedAssets.get().asFile.absolutePath}")
                        },
                    )
                }
            }
        }
    }
}
