package app.companion.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.companion.core.record.SessionStore
import app.companion.core.reminder.ReminderLogStore
import app.companion.core.signing.SummarySigner
import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.time.Clock
import app.companion.data.crypto.KeystoreAesCipher
import app.companion.data.crypto.KeystoreEcSigner
import app.companion.data.crypto.KeystoreKeys
import app.companion.data.db.CompanionDatabase
import app.companion.data.erase.AllDataEraser
import app.companion.data.export.RecordExporter
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.DataStoreAudioDeviceAnswers
import app.companion.data.settings.SecretStore
import app.companion.data.settings.SettingsRepository
import app.companion.data.store.EncryptedReminderLogStore
import app.companion.data.store.EncryptedSessionStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Хранилища `:data`. Одна база [CompanionDatabase], один [KeystoreKeys] для ключа Записей и ключа подписи,
 * один DataStore для настроек, согласий, секретов и ответов об аудиоустройствах. Файлы лежат в приватной
 * папке приложения и исключены из резервного копирования (15.2, `backup_rules.xml`, `data_extraction_rules.xml`).
 */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    /** Имя файла DataStore: `files/datastore/companion_settings.preferences_pb`. */
    const val DATASTORE_NAME = "companion_settings"

    @Provides
    @Singleton
    fun preferences(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            produceFile = { context.preferencesDataStoreFile(DATASTORE_NAME) },
        )

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): CompanionDatabase = CompanionDatabase.create(context)

    @Provides
    @Singleton
    fun keystoreKeys(): KeystoreKeys = KeystoreKeys()

    @Provides
    @Singleton
    fun recordCipher(keys: KeystoreKeys): KeystoreAesCipher = KeystoreAesCipher(keys)

    @Provides
    @Singleton
    fun encryptedSessionStore(db: CompanionDatabase, cipher: KeystoreAesCipher): EncryptedSessionStore =
        EncryptedSessionStore(db, cipher)

    @Provides
    fun sessionStore(store: EncryptedSessionStore): SessionStore = store

    @Provides
    @Singleton
    fun reminderLogStore(db: CompanionDatabase, cipher: KeystoreAesCipher): ReminderLogStore =
        EncryptedReminderLogStore(db, cipher)

    @Provides
    @Singleton
    fun settingsRepository(store: DataStore<Preferences>): SettingsRepository = SettingsRepository(store)

    @Provides
    @Singleton
    fun consentRepository(store: DataStore<Preferences>, clock: Clock): ConsentRepository = ConsentRepository(store, clock)

    /** API_ключ и номера контактов; отдельный ключ Keystore `companion_secrets_aes`. */
    @Provides
    @Singleton
    fun secretStore(store: DataStore<Preferences>): SecretStore = SecretStore.withKeystore(store)

    @Provides
    @Singleton
    fun audioDeviceAnswers(
        store: DataStore<Preferences>,
        @ApplicationScope scope: CoroutineScope,
    ): DataStoreAudioDeviceAnswers = DataStoreAudioDeviceAnswers(store, scope)

    @Provides
    fun audioDeviceAnswersPort(answers: DataStoreAudioDeviceAnswers): AudioDeviceAnswers = answers

    @Provides
    @Singleton
    fun summarySigner(keys: KeystoreKeys, clock: Clock): SummarySigner = KeystoreEcSigner(keys, clock)

    @Provides
    @Singleton
    fun recordExporter(@ApplicationContext context: Context, signer: SummarySigner, clock: Clock): RecordExporter =
        RecordExporter(context, signer, clock)

    @Provides
    @Singleton
    fun allDataEraser(
        sessions: SessionStore,
        reminderLogs: ReminderLogStore,
        exporter: RecordExporter,
        secrets: SecretStore,
        consent: ConsentRepository,
        audioDevices: DataStoreAudioDeviceAnswers,
        keys: KeystoreKeys,
        settings: SettingsRepository,
    ): AllDataEraser = AllDataEraser(sessions, reminderLogs, exporter, secrets, consent, audioDevices, keys, settings)
}
