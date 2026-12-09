package com.syncnada.app.audio

/**
 * Hardware and OS abstractions so SyncNada's timing, audio output, networking, and relay
 * capabilities remain modular, replaceable, and deterministically testable.
 */
interface ClockProvider {
    fun elapsedRealtimeNanos(): Long
}

class SystemClockProvider : ClockProvider {
    override fun elapsedRealtimeNanos(): Long = android.os.SystemClock.elapsedRealtimeNanos()
}

interface CalibrationStore {
    fun getCalibrationMs(deviceKey: String): Int
    fun setCalibrationMs(deviceKey: String, offsetMs: Int)
    fun getAllProfiles(): Map<String, Int>
}

interface RelayHardwareCapability {
    fun isSimultaneousStaApSupported(): Boolean
    fun isWifiDirectSupported(): Boolean
    fun capabilityReason(): String
}
