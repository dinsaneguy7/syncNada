package com.syncplay.app

import android.Manifest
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
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MainActivity : FlutterActivity() {
    companion object {
        private const val METHOD_CHANNEL = "com.syncplay.app/methods"
        private const val EVENT_CHANNEL = "com.syncplay.app/events"
        private const val REQ_PERMISSIONS = 5001
        private const val REQ_LIBRARY_PERMISSION = 5002
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var engine: SyncPlayEngine
    private var eventSink: EventChannel.EventSink? = null
    private var pendingScanResult: MethodChannel.Result? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        engine = SyncPlayEngine.getInstance(this)
        engine.onStateJson = { json ->
            mainHandler.post { eventSink?.success(json.toString()) }
        }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENT_CHANNEL).setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    eventSink = events
                    engine.emitState()
                }

                override fun onCancel(arguments: Any?) {
                    eventSink = null
                }
            }
        )

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, METHOD_CHANNEL)
            .setMethodCallHandler { call, result -> onMethod(call, result) }
    }

    private fun onMethod(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getState" -> result.success(engine.buildStateJson().toString())
            "requestPermissions" -> {
                requestAllPermissions()
                result.success(true)
            }
            "isBatteryOptimizationIgnored" -> {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                result.success(pm.isIgnoringBatteryOptimizations(packageName))
            }
            "openBatteryOptimization" -> {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:$packageName")
                        }
                    )
                }
                result.success(true)
            }
            "hasAudioPermission" -> {
                val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_AUDIO
                } else Manifest.permission.READ_EXTERNAL_STORAGE
                result.success(
                    ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
                )
            }
            "scanLibrary" -> {
                val promptPermission = call.argument<Boolean>("promptPermission") ?: false
                val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_AUDIO
                } else Manifest.permission.READ_EXTERNAL_STORAGE
                if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
                    ioScope.launch {
                        val list = engine.scanLibrary()
                        mainHandler.post { result.success(list.toString()) }
                    }
                } else if (promptPermission) {
                    pendingScanResult?.success("[]")
                    pendingScanResult = result
                    ActivityCompat.requestPermissions(this, arrayOf(perm), REQ_LIBRARY_PERMISSION)
                } else {
                    result.success("[]")
                }
            }
            "playTracks" -> {
                val tracks = call.argument<List<Map<String, Any?>>>("tracks") ?: emptyList()
                val idx = call.argument<Int>("startIndex") ?: 0
                engine.playLocalTracks(tracks, idx)
                result.success(true)
            }
            "addUris" -> {
                val uris = call.argument<List<String>>("uris") ?: emptyList()
                engine.addUrisToQueue(uris)
                result.success(true)
            }
            "startHostSession" -> {
                val name = call.argument<String>("sessionName") ?: "SyncPlay"
                ioScope.launch {
                    runCatching { engine.startHostSession(name) }
                        .onSuccess { mainHandler.post { result.success(true) } }
                        .onFailure { mainHandler.post { result.error("START_FAILED", it.message, null) } }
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
            "joinSession" -> {
                val ip = call.argument<String>("hostIp") ?: ""
                val ws = call.argument<Int>("wsPort") ?: 8765
                val http = call.argument<Int>("httpPort") ?: 8766
                val ssid = call.argument<String>("hotspotSsid")
                val pass = call.argument<String>("hotspotPass")
                ioScope.launch {
                    runCatching { engine.joinSession(ip, ws, http, ssid, pass) }
                        .onSuccess { mainHandler.post { result.success(true) } }
                        .onFailure { mainHandler.post { result.error("JOIN_FAILED", it.message, null) } }
                }
            }
            "leaveOrEndSession" -> {
                ioScope.launch {
                    engine.leaveOrEndSession()
                    mainHandler.post { result.success(true) }
                }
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
                engine.seekTo((call.argument<Number>("positionMs") ?: 0).toLong())
                result.success(true)
            }
            "setShuffle" -> {
                engine.setShuffle(call.argument<Boolean>("enabled") ?: false)
                result.success(true)
            }
            "cycleRepeat" -> {
                engine.cycleRepeat()
                result.success(true)
            }
            "reorderQueue" -> {
                engine.reorderQueue(call.argument<Int>("oldIndex") ?: -1, call.argument<Int>("newIndex") ?: -1)
                result.success(true)
            }
            "setMyVolume" -> {
                engine.setMyVolume((call.argument<Number>("volume") ?: 1.0).toFloat())
                result.success(true)
            }
            "setSessionVolume" -> {
                engine.setSessionVolume((call.argument<Number>("volume") ?: 1.0).toFloat())
                result.success(true)
            }
            "setPoolMode" -> {
                engine.setPoolMode(call.argument<Boolean>("enabled") ?: false)
                result.success(true)
            }
            "setPeerDj" -> {
                engine.setPeerDj(call.argument<String>("targetId") ?: "", call.argument<Boolean>("isDj") ?: false)
                result.success(true)
            }
            "removePeer" -> {
                engine.removePeer(call.argument<String>("targetId") ?: "")
                result.success(true)
            }
            "setEarphoneDelayMs" -> {
                engine.setEarphoneDelayMs(call.argument<Int>("delayMs") ?: 0)
                result.success(true)
            }
            "clearNotice" -> {
                engine.clearNotice()
                result.success(true)
            }
            else -> result.notImplemented()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LIBRARY_PERMISSION) {
            val res = pendingScanResult
            pendingScanResult = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                ioScope.launch {
                    val list = engine.scanLibrary()
                    mainHandler.post { res?.success(list.toString()) }
                }
            } else {
                res?.success("[]")
            }
        }
    }

    private fun requestAllPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
            perms += Manifest.permission.NEARBY_WIFI_DEVICES
            perms += Manifest.permission.READ_MEDIA_AUDIO
        } else {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
            perms += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_ADVERTISE
            perms += Manifest.permission.BLUETOOTH_CONNECT
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_PERMISSIONS)
        }
    }
}
