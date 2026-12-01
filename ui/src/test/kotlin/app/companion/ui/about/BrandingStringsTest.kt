package app.companion.ui.about

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Строки Реквизитов_разработчика на трёх Обязательных_языках (24.6, 24.7, 24.9, 24.10).
 * Обычный JVM-тест: `:ui` не зависит от Robolectric, поэтому тест читает `strings.xml` и другие
 * XML из `values`, `values-ru`, `values-uk` напрямую и разрешает строки так же, как Android:
 * строка языка, если она есть, иначе строка из `values`. Рабочая папка теста — `ui/`.
 */
private val RES = File("src/main/res")
private val LANGUAGE_DIRS = mapOf("en" to "values", "ru" to "values-ru", "uk" to "values-uk")

private const val RU_TEXT =
    "Разработано NGO Center for Digital Trust под торговой маркой MIRACLE DROPLET MD " +
        "(зарегистрирована CIPO, Канада, класс 9). Разработано с помощью Kiro (Amazon)."

/** Названия, знак, номера и адрес, которые не переводятся (24.7). */
private val UNCHANGED = listOf(
    "NGO Center for Digital Trust", "MIRACLE DROPLET MD", "CIPO", "Kiro", "Amazon",
    "D-U-N-S®", "46286915", "667676387", "admin@digitaltrust.living",
)

private val FIXED_KEYS = listOf("developer_org", "developer_trademark", "developer_edrpou", "developer_duns", "developer_email")
private val TRANSLATED_KEYS = listOf("about_developer_text", "about_edrpou", "about_duns", "about_contact", "about_privacy_button")
private val CHECKED_PREFIXES = listOf("about_", "developer_", "consent_", "privacy_")
private val FORBIDDEN_WORDS = listOf("web3", "blockchain", "блокчейн", "токен", "token", "nft")

private data class StringEntry(val text: String, val translatable: Boolean)

/** Простые экранирования ресурсов Android: `\'`, `\"`, `\n`, `\\`. */
private fun unescape(raw: String): String = buildString {
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '\\' && i + 1 < raw.length) {
            append(if (raw[i + 1] == 'n') '\n' else raw[i + 1])
            i += 2
        } else {
            append(c)
            i++
        }
    }
}

/** Все строки одной папки `values*`: `<string>`, элементы `<plurals>` и `<string-array>` (как `name#n`). */
private fun readDir(dirName: String): Map<String, StringEntry> {
    val dir = File(RES, dirName)
    val result = linkedMapOf<String, StringEntry>()
    val files = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "xml" }.sortedBy { it.name }
    for (file in files) {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val children = root.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            val name = el.getAttribute("name")
            val translatable = el.getAttribute("translatable") != "false"
            when (el.tagName) {
                "string" -> result[name] = StringEntry(unescape(el.textContent), translatable)
                "plurals", "string-array" -> {
                    val items = el.getElementsByTagName("item")
                    for (j in 0 until items.length) {
                        result["$name#$j"] = StringEntry(unescape(items.item(j).textContent), translatable)
                    }
                }
            }
        }
    }
    return result
}

private val DEFAULT = readDir("values")
private val BY_LANGUAGE = LANGUAGE_DIRS.mapValues { (_, dir) -> if (dir == "values") DEFAULT else readDir(dir) }

/** Строка для языка с запасным вариантом из `values`, как при выборе ресурса Android. */
private fun string(language: String, key: String): String =
    (BY_LANGUAGE.getValue(language)[key] ?: DEFAULT[key])?.text ?: error("no string $key for $language")

private fun format(language: String, key: String, vararg args: String): String =
    String.format(Locale.ROOT, string(language, key), *args)

/** Реквизиты_разработчика в том виде, в каком их собирает `AboutScreen`. */
private fun requisites(language: String): List<String> = listOf(
    format(language, "about_developer_text", string(language, "developer_org"), string(language, "developer_trademark")),
    format(language, "about_edrpou", string(language, "developer_edrpou")),
    format(language, "about_duns", string(language, "developer_duns")),
    format(language, "about_contact", string(language, "developer_email")),
)

class BrandingStringsTest : FunSpec({
    test("fixed names, numbers and the address exist only in values and are not translatable (24.7)") {
        for (key in FIXED_KEYS) {
            withClue(key) {
                val entry = DEFAULT[key]
                entry shouldNotBe null
                entry!!.translatable shouldBe false
                BY_LANGUAGE.getValue("ru").containsKey(key) shouldBe false
                BY_LANGUAGE.getValue("uk").containsKey(key) shouldBe false
            }
        }
    }

    test("requisite strings are present in all three languages (24.10)") {
        for ((language, dir) in LANGUAGE_DIRS) {
            for (key in TRANSLATED_KEYS) {
                withClue("$dir/$key") {
                    val entry = BY_LANGUAGE.getValue(language)[key]
                    entry shouldNotBe null
                    entry!!.text.isNotBlank() shouldBe true
                }
            }
        }
    }

    test("Russian requisites match criterion 24.6 character by character") {
        requisites("ru") shouldBe listOf(
            RU_TEXT,
            "ЕДРПОУ: 46286915",
            "D-U-N-S®: 667676387",
            "Контакт: admin@digitaltrust.living",
        )
    }

    test("Ukrainian and English requisites keep names, numbers and the address unchanged (24.7, 24.10)") {
        for (language in listOf("uk", "en")) {
            val text = requisites(language).joinToString("\n")
            withClue(language) {
                for (fixed in UNCHANGED) text shouldContain fixed
            }
        }
        requisites("uk")[1] shouldBe "ЄДРПОУ: 46286915"
        requisites("en")[1] shouldBe "EDRPOU: 46286915"
        requisites("uk")[0] shouldContain "Канада"
        requisites("en")[0] shouldContain "Canada"
        requisites("uk")[2] shouldBe "D-U-N-S®: 667676387"
        requisites("en")[2] shouldBe "D-U-N-S®: 667676387"
        requisites("uk")[3] shouldBe "Контакт: admin@digitaltrust.living"
        requisites("en")[3] shouldBe "Contact: admin@digitaltrust.living"
    }

    test("about, developer, consent and privacy strings do not mention Web3, tokens or blockchain (24.9)") {
        val hits = BY_LANGUAGE.flatMap { (language, strings) ->
            strings.filterKeys { key -> CHECKED_PREFIXES.any { key.startsWith(it) } }
                .flatMap { (key, entry) ->
                    val lower = entry.text.lowercase(Locale.ROOT)
                    FORBIDDEN_WORDS.filter { it in lower }.map { "$language/$key: $it" }
                }
        }
        hits.shouldBeEmpty()
    }

    test("the forbidden-word check sees the strings it is meant to check") {
        for (language in LANGUAGE_DIRS.keys) {
            withClue(language) {
                val checked = BY_LANGUAGE.getValue(language).keys.count { key -> CHECKED_PREFIXES.any { key.startsWith(it) } }
                (checked > TRANSLATED_KEYS.size) shouldBe true
            }
        }
    }
})
