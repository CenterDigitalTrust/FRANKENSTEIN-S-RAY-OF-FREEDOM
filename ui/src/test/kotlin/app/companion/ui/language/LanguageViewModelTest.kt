package app.companion.ui.language

import app.companion.core.model.Language
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class LanguageViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    val all = listOf(Language.UK, Language.RU, Language.EN)

    test("initial language outside the available list is not preselected (19.5)") {
        val vm = LanguageViewModel(listOf(Language.UK, Language.EN), Language.RU) {}
        vm.state.value.selected shouldBe null
        vm.state.value.canContinue shouldBe false
    }

    test("available initial language is preselected") {
        val vm = LanguageViewModel(all, Language.RU) {}
        vm.state.value.selected shouldBe Language.RU
        vm.state.value.canContinue shouldBe true
    }

    test("unavailable language cannot be selected") {
        val vm = LanguageViewModel(listOf(Language.UK), null) {}
        vm.onSelect(Language("de"))
        vm.state.value.selected shouldBe null
    }

    test("continue persists the selection and reports it (19.2, 19.4)") {
        val saved = mutableListOf<Language>()
        val done = mutableListOf<Language>()
        val vm = LanguageViewModel(all, null) { saved += it }
        vm.onContinue { done += it }
        saved.shouldBeEmpty()
        vm.onSelect(Language.UK)
        vm.onContinue { done += it }
        saved shouldContainExactly listOf(Language.UK)
        done shouldContainExactly listOf(Language.UK)
        vm.state.value.saving shouldBe false
    }

    test("failed save keeps the screen open and shows the error") {
        val done = mutableListOf<Language>()
        val vm = LanguageViewModel(all, Language.EN) { error("io") }
        vm.onContinue { done += it }
        done.shouldBeEmpty()
        vm.state.value.saveFailed shouldBe true
        vm.state.value.canContinue shouldBe true
    }
})
