package app.companion.core.settings

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

class ApiKeyMaskerTest : StringSpec({
    "shows only the last 4 characters" {
        val masked = ApiKeyMasker.mask("sk-test-0000000000abcd")
        masked shouldBe "••••abcd"
        masked shouldNotContain "sk-"
    }

    "blank and short keys" {
        ApiKeyMasker.mask("") shouldBe ""
        ApiKeyMasker.mask("   ") shouldBe ""
        ApiKeyMasker.mask("abc") shouldBe "••••"
        ApiKeyMasker.mask(" wxyz ") shouldBe "••••wxyz"
    }
})
