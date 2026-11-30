package app.companion.ui.settings

import app.companion.core.FakeClock
import app.companion.core.consent.ConsentState
import app.companion.core.consent.InformedConsent
import app.companion.core.consent.ToggleConsent
import app.companion.core.escalation.ContactNotice
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.HelpContacts
import app.companion.core.escalation.VerifiedNumber
import app.companion.core.llm.BaseModeReason
import app.companion.core.llm.LlmMode
import app.companion.core.model.AddressForm
import app.companion.core.model.Language
import app.companion.core.retention.RetentionPeriod
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.VoiceSettings
import app.companion.core.time.Timestamp
import app.companion.ui.consent.ConsentText
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** Настройки в памяти; при [fail] запись бросает исключение и значение не меняется. */
private class MemoryPreferences : SettingsPreferences {
    override val values = MutableStateFlow(SettingsValues.Default)
    var fail = false

    private fun put(change: (SettingsValues) -> SettingsValues) {
        if (fail) error("write failed")
        values.update(change)
    }

    override suspend fun setLanguage(language: Language) = put { it.copy(language = language) }
    override suspend fun setAddressForm(form: AddressForm) = put { it.copy(addressForm = form) }
    override suspend fun setTextMode(enabled: Boolean) = put { it.copy(textMode = enabled) }
    override suspend fun setVoiceVolume(percent: Int): Int =
        VoiceSettings.volume(percent).also { v -> put { it.copy(ttsVolumePercent = v) } }
    override suspend fun setVoiceRate(rate: Float): Float =
        VoiceSettings.rate(rate).also { r -> put { it.copy(ttsRate = r) } }
    override suspend fun setRetention(period: RetentionPeriod) = put { it.copy(retention = period) }
    override suspend fun setAppLock(enabled: Boolean) = put { it.copy(appLock = enabled) }
    override suspend fun setOpenAiModel(model: String) =
        put { it.copy(openAiModel = model.ifBlank { SettingsValues.DEFAULT_OPENAI_MODEL }) }
    override suspend fun setEveningTime(time: LocalTime) = put { it.copy(eveningTime = time) }
    override suspend fun setExactAlarmRationaleShown(shown: Boolean) = put { it.copy(exactAlarmRationaleShown = shown) }
}

/** Ключ хранится только здесь; наружу отдаётся маска, как в `SecretStore`. */
private class MemoryApiKeys : ApiKeySettings {
    var stored: String? = null
    override val key = MutableStateFlow(ApiKeyView.Absent)

    override suspend fun setApiKey(key: String): Boolean {
        stored = key.ifEmpty { null }
        this.key.value = if (key.isEmpty()) ApiKeyView.Absent else ApiKeyView(ApiKeyStatus.PRESENT, "••••" + key.takeLast(4))
        return true
    }

    fun markInvalid() = key.update { it.copy(status = ApiKeyStatus.INVALID) }
}

private class MemoryConsents(initial: ConsentState) : ConsentSettings {
    override val state = MutableStateFlow(initial)
    var fail = false
    private var tick = 1_000L

    private fun at() = Timestamp(tick++, "Europe/Kyiv")

    override suspend fun setOpenAi(enabled: Boolean): Boolean {
        if (fail) return false
        state.update { it.copy(openAi = ToggleConsent(enabled, at())) }
        return true
    }

    override suspend fun setCuratorNotify(enabled: Boolean): Boolean {
        if (fail) return false
        state.update { it.copy(curatorNotify = ToggleConsent(enabled, at())) }
        return true
    }

    override suspend fun revoke(): Boolean {
        if (fail) return false
        state.update { it.copy(revoked = true) }
        return true
    }
}

private class MemoryContacts(initial: HelpContacts) : ContactSettings {
    override val contacts = MutableStateFlow(initial)

    override suspend fun setContact(role: ContactRole, number: String?): Boolean {
        contacts.update {
            when (role) {
                ContactRole.CURATOR -> it.copy(curator = number)
                ContactRole.TRUSTED_PERSON -> it.copy(trustedPerson = number)
                else -> return false
            }
        }
        return true
    }
}

/** Ответы об аудиоустройствах в памяти, как `DataStoreAudioDeviceAnswers.devices`; при [fail] запись бросает исключение. */
private class MemoryAudioDevices : AudioDeviceSettings {
    override val devices = MutableStateFlow<List<AudioDeviceView>>(emptyList())
    var fail = false

    override suspend fun setAnswer(key: DeviceKey, displayName: String, answer: DeviceAnswer) {
        if (fail) error("write failed")
        devices.update { list ->
            val entry = AudioDeviceView(key, displayName, answer)
            if (list.any { it.key == key }) list.map { if (it.key == key) entry else it } else list + entry
        }
    }

    override suspend fun forget(key: DeviceKey) {
        if (fail) error("write failed")
        devices.update { list -> list.filter { it.key != key } }
    }
}

/** Хранилище «записей» и «всех данных» для проверки удаления. */
private class MemoryData : DataEraser {
    var records = 3
    var everything = true
    var fail = false

    override suspend fun deleteAllRecords(): Boolean {
        if (fail) return false
        records = 0
        return true
    }

    override suspend fun deleteAllData(): Boolean {
        if (fail) return false
        records = 0
        everything = false
        return true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    val validConsent = ConsentState(informed = InformedConsent(Timestamp(1, "Europe/Kyiv"), ConsentText.VERSION, Language.RU))
    val today = LocalDate.of(2024, 1, 1)
    val freshHelpline = VerifiedNumber("100", today.minusDays(10), "test")
    val freshEmergency = VerifiedNumber("112", today.minusDays(10), "test")

    class Fixture(
        consent: ConsentState,
        contacts: HelpContacts = HelpContacts.NONE,
        curatorChannel: Boolean = false,
        exactAllowed: Boolean = true,
    ) {
        val prefs = MemoryPreferences()
        val keys = MemoryApiKeys()
        val consents = MemoryConsents(consent)
        val contactStore = MemoryContacts(contacts)
        val data = MemoryData()
        val audio = MemoryAudioDevices()
        var stops = 0
        var replans = 0
        var exact = exactAllowed
        val mode = MutableStateFlow<LlmMode>(LlmMode.Online)
        val vm = SettingsViewModel(
            availableLanguages = listOf(Language.UK, Language.RU, Language.EN),
            preferences = prefs,
            apiKeys = keys,
            consents = consents,
            contacts = contactStore,
            sessionStopper = { stops++ },
            exactAlarms = { exact },
            reminders = { replans++ },
            eraser = data,
            audioDevices = audio,
            llmMode = mode,
            curatorChannelAvailable = curatorChannel,
            clock = FakeClock(),
        )
    }

    test("loads saved values; address form is offered only for Ukrainian and Russian (11.4)") {
        val f = Fixture(validConsent)
        f.vm.state.value.loading.shouldBeFalse()
        f.vm.state.value.addressFormAvailable.shouldBeFalse()
        f.vm.onSelectLanguage(Language.UK) {}
        f.vm.state.value.addressFormAvailable.shouldBeTrue()
        f.vm.onSelectLanguage(Language.EN) {}
        f.vm.state.value.addressFormAvailable.shouldBeFalse()
    }

    test("language change is saved and applied right away; unavailable languages are ignored (19.4, 19.5)") {
        val f = Fixture(validConsent)
        val applied = mutableListOf<Language>()
        f.vm.onSelectLanguage(Language("de")) { applied += it }
        f.vm.onSelectLanguage(Language.RU) { applied += it }
        applied shouldContainExactly listOf(Language.RU)
        f.prefs.values.value.language shouldBe Language.RU
        f.stops shouldBe 0
    }

    test("voice settings and text mode are saved within the allowed range (8.5, 8.6)") {
        val f = Fixture(validConsent)
        f.vm.onVolumeChange(47)
        f.vm.onRateChange(1.73f)
        f.vm.onTextModeChange(true)
        val v = f.vm.state.value.values
        v.ttsVolumePercent shouldBe 50
        v.ttsRate shouldBe 1.7f
        v.textMode.shouldBeTrue()
    }

    test("a failed save keeps the previous value and shows a notice") {
        val f = Fixture(validConsent)
        f.prefs.fail = true
        f.vm.onRetentionChange(RetentionPeriod.DAYS_30)
        f.vm.state.value.values.retention shouldBe RetentionPeriod.NONE
        f.vm.state.value.notices shouldContainExactly listOf(SettingsNotice.SAVE_FAILED)
        f.prefs.fail = false
        f.vm.onRetentionChange(RetentionPeriod.DAYS_30)
        f.vm.state.value.values.retention shouldBe RetentionPeriod.DAYS_30
        f.vm.state.value.notices.shouldBeEmpty()
    }

    test("API key is shown only masked and never kept in the screen state (16.3)") {
        val f = Fixture(validConsent)
        val secret = "sk-test-not-a-real-key-WXYZ"
        f.vm.onSaveApiKey(secret)
        f.keys.stored shouldBe secret
        val s = f.vm.state.value
        s.apiKey shouldBe ApiKeyView(ApiKeyStatus.PRESENT, "••••WXYZ")
        s.toString() shouldNotContain secret
        s.notices shouldContain SettingsNotice.KEY_SAVED
        f.vm.onRemoveApiKey()
        f.keys.stored.shouldBeNull()
        f.vm.state.value.apiKey.status shouldBe ApiKeyStatus.ABSENT
    }

    test("status shows basic mode until a valid key and OpenAI consent are present (16.4, 16.9)") {
        val f = Fixture(validConsent)
        f.vm.state.value.llmStatus shouldBe LlmMode.BaseMode(BaseModeReason.NO_KEY)
        f.vm.onSaveApiKey("sk-test-1234")
        f.vm.state.value.llmStatus shouldBe LlmMode.BaseMode(BaseModeReason.NO_CONSENT)
        f.vm.onOpenAiConsentChange(true)
        f.vm.state.value.llmStatus shouldBe LlmMode.Online
        f.keys.markInvalid()
        f.vm.state.value.llmStatus shouldBe LlmMode.BaseMode(BaseModeReason.KEY_INVALID)
    }

    test("empty model returns the default gpt-4o-mini (16.10)") {
        val f = Fixture(validConsent)
        f.vm.onSaveModel("gpt-4o")
        f.vm.state.value.values.openAiModel shouldBe "gpt-4o"
        f.vm.onSaveModel("  ")
        f.vm.state.value.values.openAiModel shouldBe "gpt-4o-mini"
    }

    test("OpenAI consent change is saved with a time stamp (1.11, 1.13)") {
        val f = Fixture(validConsent)
        f.vm.onOpenAiConsentChange(true)
        val toggle = f.consents.state.value.openAi
        toggle.enabled.shouldBeTrue()
        (toggle.changedAt != null).shouldBeTrue()
    }

    test("curator switch does nothing while the notification channel is unavailable (О2)") {
        val f = Fixture(validConsent, contacts = HelpContacts("0501234567", null, null, null), curatorChannel = false)
        f.vm.state.value.curatorToggleEnabled.shouldBeFalse()
        f.vm.onCuratorNotifyChange(true)
        f.vm.state.value.curatorDialog.shouldBeFalse()
        f.consents.state.value.curatorNotify.enabled.shouldBeFalse()
    }

    test("curator consent is saved only after the separate confirmation (1.12)") {
        val f = Fixture(validConsent, contacts = HelpContacts("0501234567", null, null, null), curatorChannel = true)
        f.vm.onCuratorNotifyChange(true)
        f.vm.state.value.curatorDialog.shouldBeTrue()
        f.consents.state.value.curatorNotify.enabled.shouldBeFalse()
        f.vm.onCancelCuratorNotify()
        f.consents.state.value.curatorNotify.enabled.shouldBeFalse()
        f.vm.onCuratorNotifyChange(true)
        f.vm.onConfirmCuratorNotify()
        f.vm.state.value.curatorDialog.shouldBeFalse()
        f.consents.state.value.curatorNotify.enabled.shouldBeTrue()
    }

    test("curator consent cannot be confirmed without the curator's number") {
        val f = Fixture(validConsent, curatorChannel = true)
        f.vm.onCuratorNotifyChange(true)
        f.vm.state.value.curatorConfirmEnabled.shouldBeFalse()
        f.vm.onConfirmCuratorNotify()
        f.consents.state.value.curatorNotify.enabled.shouldBeFalse()
    }

    test("revoking consent stops the session first and keeps records when the choice is closed (1.8, 1.9)") {
        val f = Fixture(validConsent)
        f.vm.onRequestRevoke()
        f.vm.state.value.revokeStep shouldBe RevokeStep.CONFIRM
        f.stops shouldBe 0
        f.vm.onConfirmRevoke()
        f.stops shouldBe 1
        f.consents.state.value.revoked.shouldBeTrue()
        f.vm.state.value.consentValid.shouldBeFalse()
        f.vm.state.value.revokeStep shouldBe RevokeStep.CHOOSE_RECORDS
        f.vm.onKeepRecords()
        f.vm.state.value.revokeStep.shouldBeNull()
        f.data.records shouldBe 3
    }

    test("deleting records after revoking removes them and confirms the deletion (1.9)") {
        val f = Fixture(validConsent)
        f.vm.onRequestRevoke()
        f.vm.onConfirmRevoke()
        f.vm.onDeleteRecordsAfterRevoke()
        f.data.records shouldBe 0
        f.vm.state.value.notices shouldContainExactly listOf(SettingsNotice.RECORDS_DELETED)
    }

    test("cancel in the revoke dialog changes nothing") {
        val f = Fixture(validConsent)
        f.vm.onRequestRevoke()
        f.vm.onCancelRevoke()
        f.stops shouldBe 0
        f.consents.state.value.revoked.shouldBeFalse()
    }

    test("withdrawal that failed to save still stops the session and shows a notice") {
        val f = Fixture(validConsent)
        f.consents.fail = true
        f.vm.onRequestRevoke()
        f.vm.onConfirmRevoke()
        f.stops shouldBe 1
        f.vm.state.value.revokeStep.shouldBeNull()
        f.vm.state.value.notices shouldContainExactly listOf(SettingsNotice.REVOKE_FAILED)
    }

    test("'Delete all data': cancel keeps everything, confirm erases and returns to first launch (15.6)") {
        val f = Fixture(validConsent)
        var deleted = 0
        f.vm.onRequestDeleteAll()
        f.vm.onCancelDeleteAll()
        f.vm.onConfirmDeleteAll { deleted++ }
        f.data.everything.shouldBeTrue()
        deleted shouldBe 0
        f.vm.onRequestDeleteAll()
        f.vm.onConfirmDeleteAll { deleted++ }
        f.stops shouldBe 1
        f.data.everything.shouldBeFalse()
        deleted shouldBe 1
    }

    test("failed 'Delete all data' shows a notice and does not leave the screen") {
        val f = Fixture(validConsent)
        f.data.fail = true
        var deleted = 0
        f.vm.onRequestDeleteAll()
        f.vm.onConfirmDeleteAll { deleted++ }
        deleted shouldBe 0
        f.vm.state.value.erasing.shouldBeFalse()
        f.vm.state.value.notices shouldContainExactly listOf(SettingsNotice.DELETE_ALL_FAILED)
    }

    test("first reminder setup without exact alarm permission shows the rationale once (12.23, 12.24)") {
        val f = Fixture(validConsent, exactAllowed = false)
        var rationale = 0
        f.vm.state.value.exactAlarmAllowed.shouldBeFalse()
        f.vm.onEveningTimeChange(LocalTime.of(20, 30)) { rationale++ }
        f.vm.onEveningTimeChange(LocalTime.of(21, 15)) { rationale++ }
        rationale shouldBe 1
        f.replans shouldBe 2
        f.vm.state.value.values.eveningTime shouldBe LocalTime.of(21, 15)
    }

    test("granting the permission later removes the warning and replans the reminders") {
        val f = Fixture(validConsent, exactAllowed = false)
        f.exact = true
        f.vm.onResumed()
        f.vm.state.value.exactAlarmAllowed.shouldBeTrue()
        f.replans shouldBe 1
        f.vm.onResumed()
        f.replans shouldBe 1
    }

    test("help number warnings: not configured and checked more than 180 days ago (18.12, 18.13)") {
        Fixture(validConsent).vm.state.value.contactNotices shouldBe
            setOf(ContactNotice.HELPLINE_NOT_CONFIGURED, ContactNotice.EMERGENCY_NOT_CONFIGURED)
        Fixture(validConsent, contacts = HelpContacts(null, null, freshHelpline, freshEmergency))
            .vm.state.value.contactNotices.shouldBeEmpty()
        val stale = freshHelpline.copy(verifiedAt = today.minusDays(181))
        Fixture(validConsent, contacts = HelpContacts(null, null, stale, freshEmergency))
            .vm.state.value.contactNotices shouldBe setOf(ContactNotice.VERIFICATION_STALE)
    }

    test("curator and trusted person numbers are saved; an empty value removes the number") {
        val f = Fixture(validConsent)
        f.vm.onSaveContact(ContactRole.CURATOR, " 0501234567 ")
        f.vm.state.value.contacts.curator shouldBe "0501234567"
        f.vm.onSaveContact(ContactRole.CURATOR, "")
        f.vm.state.value.contacts.curator.shouldBeNull()
        f.vm.onSaveContact(ContactRole.HELPLINE, "100")
        f.vm.state.value.contacts.helpline.shouldBeNull()
    }

    val buds = DeviceKey("a".repeat(64))
    val speaker = DeviceKey("b".repeat(64))

    test("audio devices are listed with name and answer; changing the answer keeps the name (8.3)") {
        val f = Fixture(validConsent)
        f.audio.devices.value = listOf(
            AudioDeviceView(buds, "Buds Pro", DeviceAnswer.PRIVATE),
            AudioDeviceView(speaker, "", DeviceAnswer.NOT_PRIVATE),
        )
        f.vm.state.value.audioDevices.map { it.key } shouldContainExactly listOf(buds, speaker)
        f.vm.onDeviceAnswerChange(buds, DeviceAnswer.NOT_PRIVATE)
        f.vm.onDeviceAnswerChange(speaker, DeviceAnswer.PRIVATE)
        f.vm.state.value.audioDevices shouldContainExactly listOf(
            AudioDeviceView(buds, "Buds Pro", DeviceAnswer.NOT_PRIVATE),
            AudioDeviceView(speaker, "", DeviceAnswer.PRIVATE),
        )
        f.vm.state.value.notices.shouldBeEmpty()
    }

    test("'Forget device' removes the device and says the question will be asked again") {
        val f = Fixture(validConsent)
        f.audio.devices.value = listOf(AudioDeviceView(buds, "Buds Pro", DeviceAnswer.PRIVATE))
        f.vm.onForgetDevice(speaker)
        f.vm.state.value.notices.shouldBeEmpty()
        f.vm.onForgetDevice(buds)
        f.vm.state.value.audioDevices.shouldBeEmpty()
        f.vm.state.value.notices shouldContainExactly listOf(SettingsNotice.DEVICE_FORGOTTEN)
    }

    test("a failed answer change or 'Forget device' keeps the previous answer and shows a notice") {
        val f = Fixture(validConsent)
        f.audio.devices.value = listOf(AudioDeviceView(buds, "Buds Pro", DeviceAnswer.PRIVATE))
        f.audio.fail = true
        f.vm.onDeviceAnswerChange(buds, DeviceAnswer.NOT_PRIVATE)
        f.vm.onForgetDevice(buds)
        f.vm.state.value.audioDevices.single().answer shouldBe DeviceAnswer.PRIVATE
        f.vm.state.value.notices shouldContainExactly listOf(SettingsNotice.SAVE_FAILED)
    }
})

@OptIn(ExperimentalCoroutinesApi::class)
class ExactAlarmRationaleViewModelTest : FunSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    test("returning with the permission granted replans the reminders once (12.23)") {
        var allowed = false
        var replans = 0
        val vm = ExactAlarmRationaleViewModel({ allowed }, { replans++ })
        vm.state.value.allowed.shouldBeFalse()
        vm.onResumed()
        replans shouldBe 0
        allowed = true
        vm.onResumed()
        vm.state.value.allowed.shouldBeTrue()
        replans shouldBe 1
        vm.onResumed()
        replans shouldBe 1
    }

    test("a permission check error counts as not granted") {
        val vm = ExactAlarmRationaleViewModel({ error("no service") }, {})
        vm.state.value.allowed.shouldBeFalse()
        vm.onOpenFailed()
        vm.state.value.openFailed.shouldBeTrue()
    }
})
