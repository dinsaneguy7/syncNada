package com.syncnada.app.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AudioOutputProfile(
    val deviceKey: String,
    val displayName: String,
    val routeCategory: String, // Speaker, Wired, Bluetooth, USB, Other
    val calibrationMs: Int,
    val isBluetooth: Boolean
)

class SharedPrefsCalibrationStore(context: Context) : CalibrationStore {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("syncnada_calibration", Context.MODE_PRIVATE)

    override fun getCalibrationMs(deviceKey: String): Int =
        prefs.getInt("cal_$deviceKey", 0).coerceIn(-300, 500)

    override fun setCalibrationMs(deviceKey: String, offsetMs: Int) {
        val snapped = ((offsetMs.coerceIn(-300, 500) + if (offsetMs >= 0) 2 else -2) / 5) * 5
        prefs.edit().putInt("cal_$deviceKey", snapped.coerceIn(-300, 500)).apply()
    }

    override fun getAllProfiles(): Map<String, Int> {
        val result = linkedMapOf<String, Int>()
        for ((key, value) in prefs.all) {
            if (key.startsWith("cal_") && value is Int) {
                result[key.removePrefix("cal_")] = value
            }
        }
        return result
    }
}

/**
 * Monitors active audio output devices via Android AudioDeviceCallback, identifies Speaker,
 * Wired, Bluetooth, and USB devices, and automatically loads local per-device latency calibration.
 */
class AudioOutputMonitor(
    context: Context,
    private val store: CalibrationStore = SharedPrefsCalibrationStore(context)
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())

    private val _activeProfile = MutableStateFlow(detectActiveProfile())
    val activeProfile: StateFlow<AudioOutputProfile> = _activeProfile.asStateFlow()

    var onProfileChanged: ((AudioOutputProfile) -> Unit)? = null

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refresh()
        }
    }

    fun start() {
        audioManager.registerAudioDeviceCallback(callback, handler)
        refresh()
    }

    fun stop() {
        audioManager.unregisterAudioDeviceCallback(callback)
    }

    fun refresh(): AudioOutputProfile {
        val profile = detectActiveProfile()
        _activeProfile.value = profile
        onProfileChanged?.invoke(profile)
        return profile
    }

    fun updateLocalCalibration(offsetMs: Int): AudioOutputProfile {
        val current = _activeProfile.value
        store.setCalibrationMs(current.deviceKey, offsetMs)
        val updated = current.copy(calibrationMs = store.getCalibrationMs(current.deviceKey))
        _activeProfile.value = updated
        onProfileChanged?.invoke(updated)
        return updated
    }

    fun getSavedProfiles(): Map<String, Int> = store.getAllProfiles()

    private fun detectActiveProfile(): AudioOutputProfile {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        val wiredDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        val speakerDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }

        val chosen = btDevice ?: wiredDevice ?: speakerDevice ?: outputs.firstOrNull()
        if (chosen == null) {
            val key = "speaker:default"
            return AudioOutputProfile(
                deviceKey = key,
                displayName = "Phone Speaker",
                routeCategory = "Speaker",
                calibrationMs = store.getCalibrationMs(key),
                isBluetooth = false
            )
        }

        val category = when (chosen.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired"
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (chosen.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    chosen.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            ) "Bluetooth" else "Other"
        }

        val isBt = category == "Bluetooth"
        val rawName = chosen.productName?.toString()?.trim().orEmpty()
        val displayName = when {
            category == "Speaker" -> "Phone Speaker"
            rawName.isNotEmpty() -> "$rawName ($category)"
            else -> category
        }
        val addressSuffix = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chosen.address.takeIf { it.isNotBlank() } ?: rawName
        } else {
            rawName
        }
        val key = "${category.lowercase()}:${addressSuffix.ifBlank { "default" }}"

        return AudioOutputProfile(
            deviceKey = key,
            displayName = displayName,
            routeCategory = category,
            calibrationMs = store.getCalibrationMs(key),
            isBluetooth = isBt
        )
    }
}
