package app.companion.speech

import android.media.AudioDeviceInfo
import app.companion.core.speech.OutputKind

/**
 * Перевод констант `AudioDeviceInfo.TYPE_*` в [OutputKind] (решение О10, конфликт 8).
 *
 * Класс Bluetooth не читается (`BLUETOOTH_CONNECT` нет в перечне 2.5), поэтому классический Bluetooth и прочие
 * USB-устройства требуют ответа Пользователя. Неизвестный или новый тип — [OutputKind.OTHER], то есть
 * не Приватный_аудиовывод (8.3). Константы `TYPE_BLE_*` (API 31 и 33) встраиваются компилятором как числа:
 * на API 30–32 система такие типы просто не сообщает, поэтому проверка версии не нужна.
 */
object AudioDeviceKinds {
    fun kind(type: Int): OutputKind = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> OutputKind.WIRED_HEADPHONES
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> OutputKind.WIRED_HEADSET
        AudioDeviceInfo.TYPE_USB_HEADSET -> OutputKind.USB_HEADSET
        AudioDeviceInfo.TYPE_BLE_HEADSET -> OutputKind.BLE_HEADSET
        AudioDeviceInfo.TYPE_HEARING_AID -> OutputKind.HEARING_AID

        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        -> OutputKind.BLUETOOTH_CLASSIC
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        -> OutputKind.USB_OTHER

        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        -> OutputKind.BUILTIN_SPEAKER
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> OutputKind.BUILTIN_EARPIECE
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> OutputKind.BLE_SPEAKER
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> OutputKind.BLE_BROADCAST

        // HDMI, линейные выходы, док-станции, remote submix, шина, IP, группы каналов и будущие типы.
        else -> OutputKind.OTHER
    }
}
