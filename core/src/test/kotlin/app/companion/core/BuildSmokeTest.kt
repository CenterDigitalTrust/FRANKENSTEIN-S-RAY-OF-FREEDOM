package app.companion.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** Проверяет, что раннер Kotest (JUnit 5) подключён и `./gradlew :core:test` выполняет тесты. */
class BuildSmokeTest : StringSpec({
    "Kotest runs in :core" {
        (1 + 1) shouldBe 2
    }
})
