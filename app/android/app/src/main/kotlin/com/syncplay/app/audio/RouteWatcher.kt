package com.syncplay.app.audio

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

data class OutputRouteState(
    val deviceKey: String,
    val displayName: String,
    val category: String,
    val delayMs: Int,
    val isBluetooth: Boolean
)

class EarphoneDelayStore(private val prefs: SharedPreferences) {
    fun getDelayMs(deviceKey: String): Int =
        prefs.getInt("delay_$deviceKey", 0).coerceIn(0, 500)

    fun setDelayMs(deviceKey: String, delayMs: Int): Int {
        val clamped = ((delayMs.coerceIn(0, 500) + 2) / 5) * 5
        prefs.edit().putInt("delay_$deviceKey", clamped).apply()
        return clamped
    }
}

class RouteWatcher(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val store = EarphoneDelayStore(
        context.getSharedPreferences("syncplay_routes", Context.MODE_PRIVATE)
    )
    private val handler = Handler(Looper.getMainLooper())

    private val _route = MutableStateFlow(detect())
    val route: StateFlow<OutputRouteState> = _route.asStateFlow()

    var onRouteChanged: ((OutputRouteState) -> Unit)? = null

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

    fun refresh(): OutputRouteState {
        val next = detect()
        _route.value = next
        onRouteChanged?.invoke(next)
        return next
    }

    fun setDelayForActiveRoute(delayMs: Int): OutputRouteState {
        val cur = _route.value
        val saved = store.setDelayMs(cur.deviceKey, delayMs)
        val updated = cur.copy(delayMs = saved)
        _route.value = updated
        onRouteChanged?.invoke(updated)
        return updated
    }

    private fun detect(): OutputRouteState {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bt = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        val wired = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        val speaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val chosen = bt ?: wired ?: speaker ?: outputs.firstOrNull()

        if (chosen == null) {
            val key = "speaker:default"
            return OutputRouteState(key, "Phone Speaker", "Speaker", store.getDelayMs(key), false)
        }

        val cat = when (chosen.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (chosen.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    chosen.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            ) "Bluetooth" else "Other"
        }

        val name = chosen.productName?.toString()?.trim().orEmpty()
        val display = if (cat == "Speaker") "Phone Speaker" else if (name.isNotEmpty()) "$name ($cat)" else cat
        val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chosen.address.takeIf { it.isNotBlank() } ?: name
        } else name
        val key = "${cat.lowercase()}:${addr.ifBlank { "default" }}"
        return OutputRouteState(key, display, cat, store.getDelayMs(key), cat == "Bluetooth")
    }
}
