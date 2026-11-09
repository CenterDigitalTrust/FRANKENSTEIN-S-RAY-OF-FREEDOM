// Доменная логика без зависимостей от Android.
plugins {
    id("jvm-core")
}
dependencies {
    // StateFlow в интерфейсах `:core` (LocalizationManager и др.) виден потребителям модуля.
    api(libs.kotlinx.coroutines.core)
    // Виртуальное время для тестов таймингов эскалации (18.3–18.8).
    testImplementation(libs.kotlinx.coroutines.test)
}

/**
 * Генерирует `BuiltInLibrary.kt` со встроенной копией JSON-файлов из `scenarios/` (9.3, 9.10).
 * Подпапка `schema/` не входит. Строки экранируются как обычные литералы Kotlin и режутся на части,
 * чтобы не упереться в предел размера строковой константы JVM.
 */
abstract class GenerateBuiltInLibrary : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val scenarioFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val files = scenarioFiles.files.filter { it.isFile }.sortedBy { it.name }
        val out = StringBuilder()
        out.append("// Сгенерировано задачей :core:generateBuiltInLibrary из scenarios/. Не редактировать.\n")
        out.append("package app.companion.core.scenario\n\n")
        out.append("/** Встроенная копия Библиотеки_сценариев (9.3, 9.10): файлы `scenarios/` по имени. */\n")
        out.append("object BuiltInLibrary {\n")
        out.append("    val files: List<ScenarioFile> = listOf(\n")
        for (file in files) {
            val text = file.readText(Charsets.UTF_8)
            out.append("        ScenarioFile(\n")
            out.append("            ").append(literal(file.name)).append(",\n")
            out.append("            listOf(\n")
            for (chunk in chunks(text)) out.append("                ").append(literal(chunk)).append(",\n")
            out.append("            ).joinToString(\"\"),\n")
            out.append("        ),\n")
        }
        out.append("    )\n}\n")
        val dir = outputDir.get().asFile.resolve("app/companion/core/scenario")
        dir.mkdirs()
        dir.resolve("BuiltInLibrary.kt").writeText(out.toString(), Charsets.UTF_8)
    }

    private fun chunks(text: String, size: Int = 4000): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + size, text.length)
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) end--
            parts += text.substring(start, end)
            start = end
        }
        return parts.ifEmpty { listOf("") }
    }

    private fun literal(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '$' -> append("\\$")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }
}

val generateBuiltInLibrary = tasks.register<GenerateBuiltInLibrary>("generateBuiltInLibrary") {
    scenarioFiles.from(rootProject.layout.projectDirectory.dir("scenarios").asFileTree.matching { include("*.json") })
    outputDir.set(layout.buildDirectory.dir("generated/builtin/kotlin"))
}
// srcDir с провайдером задачи добавляет зависимость compileKotlin от генерации.
kotlin.sourceSets.getByName("main").kotlin.srcDir(generateBuiltInLibrary)

// Тесты читают реальный контент из корня проекта (lang/, scenarios/, config/).
tasks.withType<Test>().configureEach {
    val langDir = rootProject.layout.projectDirectory.dir("lang")
    inputs.dir(langDir).withPropertyName("langDir")
    systemProperty("companion.langDir", langDir.asFile.absolutePath)
    val scenariosDir = rootProject.layout.projectDirectory.dir("scenarios")
    inputs.dir(scenariosDir).withPropertyName("scenariosDir")
    systemProperty("companion.scenariosDir", scenariosDir.asFile.absolutePath)
    val configDir = rootProject.layout.projectDirectory.dir("config")
    inputs.dir(configDir).withPropertyName("configDir")
    systemProperty("companion.configDir", configDir.asFile.absolutePath)
}
