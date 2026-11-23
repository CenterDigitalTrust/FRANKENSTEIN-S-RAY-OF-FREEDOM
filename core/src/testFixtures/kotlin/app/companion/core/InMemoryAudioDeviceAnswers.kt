package app.companion.core

import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** [AudioDeviceAnswers] в памяти; [names] — имена для показа по ключу. */
class InMemoryAudioDeviceAnswers(initial: Map<DeviceKey, DeviceAnswer> = emptyMap()) : AudioDeviceAnswers {
    private val state = MutableStateFlow(initial)
    private val displayNames = MutableStateFlow<Map<DeviceKey, String>>(emptyMap())

    override val answers: StateFlow<Map<DeviceKey, DeviceAnswer>> = state.asStateFlow()

    val names: StateFlow<Map<DeviceKey, String>> = displayNames.asStateFlow()

    override suspend fun set(key: DeviceKey, displayName: String, answer: DeviceAnswer) {
        displayNames.update { it + (key to displayName) }
        state.update { it + (key to answer) }
    }

    override suspend fun forget(key: DeviceKey) {
        displayNames.update { it - key }
        state.update { it - key }
    }
}
