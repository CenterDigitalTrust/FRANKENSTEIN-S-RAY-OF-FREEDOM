import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/** Общие параметры сборки всех модулей Companion. */
object CompanionBuild {
    /**
     * API 30 (Android 11, Допущение Д14). Вызовы API выше 30 защищены проверкой `Build.VERSION.SDK_INT`
     * или AndroidX-совместимостью (design.md, «Поддержка Android 11–12 (API 30–32)»).
     */
    const val MIN_SDK = 30
    const val TARGET_SDK = 35
    const val COMPILE_SDK = 35

    val javaVersion: JavaVersion = JavaVersion.VERSION_17
    val jvmTarget: JvmTarget = JvmTarget.JVM_17
}

/** Каталог версий `gradle/libs.versions.toml` внутри precompiled-скриптов. */
internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("Нет библиотеки '$alias' в libs.versions.toml") }
