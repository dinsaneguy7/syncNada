package com.syncnada.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.syncnada.app.protocol.Role
import com.syncnada.app.protocol.SessionMode
import com.syncnada.app.protocol.SessionPolicy
import com.syncnada.app.protocol.VolumeConsentMode
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : FlutterActivity() {

    companion object {
        private const val METHOD_CHANNEL = "com.syncnada.app/methods"
        private const val EVENT_CHANNEL = "com.syncnada.app/events"
        private const val REQ_AUDIO_PICKER = 4101
        private const val REQ_QR_SCAN = 4102
        private const val REQ_PERMISSIONS = 4103
        private const val REQ_AUDIO_SCAN_PERMISSION = 4104
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var engine: SyncNadaEngine
    private var eventSink: EventChannel.EventSink? = null
    private var pendingQrResult: MethodChannel.Result? = null
    private var pendingPickResult: MethodChannel.Result? = null
    private var pendingScanResult: MethodChannel.Result? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        engine = SyncNadaEngine.getInstance(this)
        engine.onUiEvent = { json ->
            mainHandler.post {
                eventSink?.success(json.toString())
            }
        }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENT_CHANNEL).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    eventSink = events
                    engine.emitStateToUi()
                }

                override fun onCancel(arguments: Any?) {
                    eventSink = null
                }
            }
        )

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, METHOD_CHANNEL)
            .setMethodCallHandler { call, result -> handleMethod(call, result) }
    }

    private fun handleMethod(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getState" -> result.success(engine.buildFullStateJson().toString())

            "requestPermissions" -> {
                requestRuntimePermissions()
                result.success(true)
            }

            "isIgnoringBatteryOptimizations" -> {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                result.success(pm.isIgnoringBatteryOptimizations(packageName))
            }

            "openBatteryOptimizationSettings" -> {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                runCatching { startActivity(intent) }
                result.success(true)
            }

            "setDeviceName" -> {
                engine.setDeviceName(call.argument<String>("name") ?: "")
                result.success(true)
            }

            "createSession" -> {
                val name = call.argument<String>("sessionName") ?: "SyncNada Session"
                val mode = SessionMode.fromString(call.argument<String>("mode"))
                val allowVoting = call.argument<Boolean>("allowHostVoting")
                val allowSuggestions = call.argument<Boolean>("allowSuggestions")
                val relayEnabled = call.argument<Boolean>("relayEnabled")
                val requirePinForNearby = call.argument<Boolean>("requirePinForNearby")
                val base = SessionPolicy.forMode(mode)
                val policy = base.copy(
                    allowHostVoting = allowVoting ?: base.allowHostVoting,
                    allowSuggestions = allowSuggestions ?: base.allowSuggestions,
                    relayEnabled = relayEnabled ?: base.relayEnabled,
                    requirePinForNearby = requirePinForNearby ?: base.requirePinForNearby
                )
                ioScope.launch {
                    runCatching { engine.createSession(name, mode, policy) }
                        .onSuccess { qr -> mainHandler.post { result.success(qr.toString()) } }
                        .onFailure { err ->
                            mainHandler.post {
                                result.error("CREATE_SESSION_FAILED", err.message ?: "Unable to start session", null)
                            }
                        }
                }
            }

            "joinSession" -> {
                val hostIp = call.argument<String>("hostIp") ?: ""
                val wsPort = call.argument<Int>("wsPort") ?: 8765
                val httpPort = call.argument<Int>("httpPort") ?: 8766
                val pin = call.argument<String>("pin") ?: ""
                val token = call.argument<String>("token")
                val openJoin = call.argument<Boolean>("openJoin") ?: false
                ioScope.launch {
                    runCatching { engine.joinSession(hostIp, wsPort, httpPort, pin, token, openJoin) }
                        .onSuccess { mainHandler.post { result.success(true) } }
                        .onFailure { err ->
                            mainHandler.post {
                                result.error("JOIN_SESSION_FAILED", err.message ?: "Unable to join session", null)
                            }
                        }
                }
            }

            "leaveSession" -> {
                ioScope.launch {
                    runCatching { engine.leaveSession() }
                    mainHandler.post { result.success(true) }
                }
            }

            "startDiscovery" -> {
                engine.startDiscovery()
                result.success(true)
            }

            "stopDiscovery" -> {
                engine.stopDiscovery()
                result.success(true)
            }

            "scanDeviceMusic" -> {
                val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_AUDIO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
                if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
                    ioScope.launch {
                        val list = engine.scanDeviceAudioLibrary()
                        mainHandler.post { result.success(list.toString()) }
                    }
                } else {
                    pendingScanResult = result
                    ActivityCompat.requestPermissions(this, arrayOf(perm), REQ_AUDIO_SCAN_PERMISSION)
                }
            }

            "queueAudioUris" -> {
                val rawUris = call.argument<List<String>>("uris") ?: emptyList()
                val uris = rawUris.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
                val summary = engine.addLocalAudioUris(uris)
                result.success(summary.toString())
            }

            "pickAudioFiles" -> {
                pendingPickResult = result
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    putExtra(
                        Intent.EXTRA_MIME_TYPES,
                        arrayOf(
                            "audio/mpeg",
                            "audio/mp3",
                            "audio/aac",
                            "audio/mp4",
                            "audio/x-m4a",
                            "audio/wav",
                            "audio/x-wav",
                            "audio/flac",
                            "audio/ogg",
                            "application/ogg"
                        )
                    )
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                startActivityForResult(intent, REQ_AUDIO_PICKER)
            }

            "scanQrCode" -> {
                pendingQrResult = result
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_PERMISSIONS)
                }
                val opts = ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("Scan SyncNada Session QR Code")
                    setBeepEnabled(false)
                    setOrientationLocked(true)
                }
                startActivityForResult(ScanContract().createIntent(this, opts), REQ_QR_SCAN)
            }

            "selectTrack" -> {
                engine.selectTrack(call.argument<String>("trackId") ?: "")
                result.success(true)
            }

            "togglePlayPause" -> {
                engine.togglePlayPause()
                result.success(true)
            }

            "nextTrack" -> {
                engine.nextTrack()
                result.success(true)
            }

            "previousTrack" -> {
                engine.previousTrack()
                result.success(true)
            }

            "seekTo" -> {
                val pos = (call.argument<Number>("positionMs") ?: 0).toLong()
                engine.seekTo(pos)
                result.success(true)
            }

            "setShuffle" -> {
                engine.setShuffle(call.argument<Boolean>("enabled") ?: false)
                result.success(true)
            }

            "cycleRepeatMode" -> {
                engine.cycleRepeatMode()
                result.success(true)
            }

            "reorderQueue" -> {
                val oldIdx = call.argument<Int>("oldIndex") ?: -1
                val newIdx = call.argument<Int>("newIndex") ?: -1
                engine.reorderQueue(oldIdx, newIdx)
                result.success(true)
            }

            "requestBecomeHost" -> {
                engine.requestBecomeHost()
                result.success(true)
            }

            "castHostVote" -> {
                engine.castHostVote(call.argument<Boolean>("accept") ?: false)
                result.success(true)
            }

            "assignRole" -> {
                val targetId = call.argument<String>("targetDeviceId") ?: ""
                val role = Role.fromString(call.argument<String>("role"))
                engine.assignRole(targetId, role)
                result.success(true)
            }

            "kickDevice" -> {
                engine.kickDevice(call.argument<String>("targetDeviceId") ?: "")
                result.success(true)
            }

            "setVolumeConsent" -> {
                val mode = VolumeConsentMode.fromString(call.argument<String>("mode"))
                val maxVol = (call.argument<Number>("maxPermittedVolume") ?: 1.0).toFloat()
                val controllerId = call.argument<String>("controllerDeviceId")
                engine.setLocalVolumeConsent(mode, maxVol, controllerId)
                result.success(true)
            }

            "takeBackVolumeControl" -> {
                engine.takeBackVolumeControl()
                result.success(true)
            }

            "setLocalOutputVolume" -> {
                val vol = (call.argument<Number>("volume") ?: 1.0).toFloat()
                engine.setLocalOutputVolume(vol)
                result.success(true)
            }

            "sendRemoteVolume" -> {
                val targetId = call.argument<String>("targetDeviceId") ?: ""
                val vol = (call.argument<Number>("volume") ?: 1.0).toFloat()
                engine.sendRemoteVolumeCommand(targetId, vol)
                result.success(true)
            }

            "setCalibrationOffset" -> {
                val offsetMs = call.argument<Int>("offsetMs") ?: 0
                engine.setLocalCalibrationOffset(offsetMs)
                result.success(true)
            }

            "setClickTrackEnabled" -> {
                engine.setClickTrackEnabled(call.argument<Boolean>("enabled") ?: false)
                result.success(true)
            }

            "enableRelayMode" -> {
                result.success(engine.enableRelayChildServerIfSupported())
            }

            "clearNotice" -> {
                engine.clearNotice()
                result.success(true)
            }

            else -> result.notImplemented()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQ_AUDIO_PICKER) {
            val res = pendingPickResult
            pendingPickResult = null
            if (resultCode != Activity.RESULT_OK || data == null) {
                res?.success(JSONObject().put("queuedCount", 0).toString())
                return
            }
            val uris = mutableListOf<Uri>()
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i).uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
            uris.forEach { uri ->
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            val summary = engine.addLocalAudioUris(uris)
            res?.success(summary.toString())
        } else if (requestCode == REQ_QR_SCAN) {
            val res = pendingQrResult
            pendingQrResult = null
            val parsed = ScanContract().parseResult(resultCode, data)
            res?.success(parsed.contents)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO_SCAN_PERMISSION) {
            val res = pendingScanResult
            pendingScanResult = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                ioScope.launch {
                    val list = engine.scanDeviceAudioLibrary()
                    mainHandler.post { res?.success(list.toString()) }
                }
            } else {
                res?.success("[]")
            }
        }
    }

    private fun requestRuntimePermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.POST_NOTIFICATIONS
            needed += Manifest.permission.NEARBY_WIFI_DEVICES
            needed += Manifest.permission.READ_MEDIA_AUDIO
        } else {
            needed += Manifest.permission.ACCESS_FINE_LOCATION
            needed += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed += Manifest.permission.BLUETOOTH_CONNECT
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_PERMISSIONS)
        }
    }
}
