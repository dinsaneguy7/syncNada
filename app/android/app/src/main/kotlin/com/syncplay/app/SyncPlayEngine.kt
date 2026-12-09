package com.syncplay.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import com.syncplay.app.audio.AudioDecoder
import com.syncplay.app.audio.AudioEngine
import com.syncplay.app.audio.AudioTelemetry
import com.syncplay.app.audio.RouteWatcher
import com.syncplay.app.network.HotspotBridge
import com.syncplay.app.network.LanHttpServer
import com.syncplay.app.network.LanMdnsDiscovery
import com.syncplay.app.network.LanWsClient
import com.syncplay.app.network.LanWsServer
import com.syncplay.app.network.NearbyBridge
import com.syncplay.app.network.NetworkSnapshot
import com.syncplay.app.network.TrackCacheStore
import com.syncplay.app.network.WifiBinder
import com.syncplay.app.service.MediaService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class NativeTrack(
    val trackId: String,
    val sha256: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val addedById: String,
    val localUri: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("trackId", trackId)
        put("sha256", sha256)
        put("title", title)
        put("artist", artist)
        put("durationMs", durationMs)
        put("sizeBytes", sizeBytes)
        put("addedById", addedById)
    }

    companion object {
        fun fromJson(j: JSONObject): NativeTrack = NativeTrack(
            trackId = j.optString("trackId"),
            sha256 = j.optString("sha256"),
            title = j.optString("title", "Unknown Title"),
            artist = j.optString("artist", "Unknown Artist"),
            durationMs = j.optLong("durationMs", 0L),
            sizeBytes = j.optLong("sizeBytes", 0L),
            addedById = j.optString("addedById", "")
        )
    }
}

data class NativePeer(
    val deviceId: String,
    val name: String,
    val role: String, // host, dj, listener
    val connected: Boolean = true,
    val treeDepth: Int = 0,
    val rttMs: Double = 0.0,
    val driftMs: Double = 0.0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("name", name)
        put("role", role)
        put("connected", connected)
        put("treeDepth", treeDepth)
        put("rttMs", rttMs)
        put("driftMs", driftMs)
    }
}

class SyncPlayEngine private constructor(private val appContext: Context) {
    companion object {
        @Volatile private var instance: SyncPlayEngine? = null

        fun getInstance(context: Context): SyncPlayEngine =
            instance ?: synchronized(this) {
                instance ?: SyncPlayEngine(context.applicationContext).also { instance = it }
            }

        fun getInstanceOrNull(): SyncPlayEngine? = instance
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = appContext.getSharedPreferences("syncplay_prefs", Context.MODE_PRIVATE)

    val deviceId: String = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device_id", it).apply()
    }
    private val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    val wifiBinder = WifiBinder(appContext)
    val cache = TrackCacheStore(appContext)
    val routeWatcher = RouteWatcher(appContext)
    val mdns = LanMdnsDiscovery(appContext)
    val nearby = NearbyBridge(appContext)
    val hotspot = HotspotBridge(appContext)

    private val httpServer = LanHttpServer(cache)
    private var wsServer: LanWsServer? = null
    private var wsClient: LanWsClient? = null

    @Volatile private var clockOffsetNanos: Long = 0L
    @Volatile private var bestRttMs: Double = 0.0
    @Volatile private var clockUncertaintyMs: Double = 0.0
    @Volatile private var clockLocked: Boolean = false
    private val pingBatch = mutableListOf<Triple<Long, Long, Long>>() // rtt, offset, uncertainty
    private var pingSeq = 0
    private var syncJob: Job? = null

    val audioEngine = AudioEngine(
        hostClockNowNanos = {
            if (isHost || !inSession) SystemClock.elapsedRealtimeNanos()
            else SystemClock.elapsedRealtimeNanos() + clockOffsetNanos
        },
        localFromHostNanos = { hostNs ->
            if (isHost || !inSession) hostNs else hostNs - clockOffsetNanos
        }
    )

    // Session & Offline Player State
    @Volatile private var inSession = false
    @Volatile private var localListenerPaused = false
    @Volatile private var isHost = false
    @Volatile private var sessionId = ""
    @Volatile private var sessionName = ""
    @Volatile private var hostDeviceId = ""
    @Volatile private var epoch = 1
    @Volatile private var seq = 0
    @Volatile private var poolMode = false
    @Volatile private var sessionVolume = 1.0f
    @Volatile private var myLocalVolume = 1.0f
    @Volatile private var playbackStatus = "stopped" // stopped, playing, paused
    @Volatile private var currentTrackId: String? = null
    @Volatile private var anchorHostTimeNanos: Long = 0L
    @Volatile private var anchorTrackPositionMs: Long = 0L
    @Volatile private var shuffle = false
    @Volatile private var repeatMode = "off" // off, all, one
    @Volatile private var hostIp = ""
    @Volatile private var wsPort = 8765
    @Volatile private var httpPort = 8766
    @Volatile private var lastNotice: String? = null
    @Volatile private var serviceRunning = false
    @Volatile private var lastNotifiedKey = ""
    @Volatile private var lastArtworkTrackSent: String? = null
    @Volatile private var lastNetInspectMs = 0L
    @Volatile private var cachedNetSnapshot: NetworkSnapshot = wifiBinder.inspect()
    @Volatile private var lastTelemetry = AudioTelemetry(null, false, 0L, 0L, 0.0, 100, 0)

    private val queue = mutableListOf<NativeTrack>()
    private val peers = mutableListOf<NativePeer>()
    private val artworkByTrack = ConcurrentHashMap<String, String>()
    private val downloadPercentBySha = ConcurrentHashMap<String, Int>()
    private val logs = ArrayDeque<String>()

    var onStateJson: ((JSONObject) -> Unit)? = null

    init {
        routeWatcher.onRouteChanged = { route ->
            audioEngine.earphoneDelayMs = route.delayMs
            emitState()
        }
        audioEngine.earphoneDelayMs = routeWatcher.route.value.delayMs
        routeWatcher.start()

        audioEngine.onTelemetry = { t ->
            lastTelemetry = t
            updateMediaNotification()
            emitState(telemetryOnly = true)
        }
        audioEngine.onTrackCompleted = { id ->
            handleTrackCompleted(id)
        }
        cache.onProgress = { sha, pct, done ->
            if (done) downloadPercentBySha.remove(sha) else downloadPercentBySha[sha] = pct
            emitState(telemetryOnly = true)
        }
        scope.launch { mdns.sessions.collect { emitState() } }
        scope.launch { nearby.discovered.collect { emitState() } }
    }

    fun scanLibrary(): JSONArray = AudioDecoder.scanMediaStore(appContext)

    fun playLocalTracks(rawTracks: List<Map<String, Any?>>, startIndex: Int = 0) {
        scope.launch {
            val loaded = mutableListOf<NativeTrack>()
            for (item in rawTracks) {
                val uriStr = item["uri"] as? String ?: continue
                val uri = Uri.parse(uriStr)
                val title = (item["title"] as? String).orEmpty().ifBlank { "Track" }
                val artist = (item["artist"] as? String).orEmpty().ifBlank { "Local Audio" }
                val dur = (item["durationMs"] as? Number)?.toLong() ?: 0L
                runCatching {
                    val meta = AudioDecoder.extractMetadata(appContext, uri, title)
                    val (sha, file) = cache.ingestUri(uri)
                    val tid = UUID.randomUUID().toString()
                    meta.artworkBytes?.let { artworkByTrack[tid] = Base64.encodeToString(it, Base64.NO_WRAP) }
                    loaded.add(
                        NativeTrack(
                            trackId = tid,
                            sha256 = sha,
                            title = meta.title.ifBlank { title },
                            artist = meta.artist.ifBlank { artist },
                            durationMs = if (meta.durationMs > 0) meta.durationMs else dur,
                            sizeBytes = file.length(),
                            addedById = deviceId,
                            localUri = uriStr
                        )
                    )
                }
            }
            if (loaded.isEmpty()) return@launch
            if (!inSession) {
                synchronized(queue) {
                    queue.clear()
                    queue.addAll(loaded)
                }
                val pick = loaded[startIndex.coerceIn(0, loaded.lastIndex)]
                startStandaloneTrack(pick, 0L)
            } else {
                addTracksToSession(loaded)
            }
        }
    }

    fun addUrisToQueue(uris: List<String>) {
        val list = uris.map { mapOf<String, Any?>("uri" to it) }
        playLocalTracks(list, 0)
    }

    private fun startStandaloneTrack(track: NativeTrack, posMs: Long) {
        val file = cache.getCached(track.sha256) ?: return
        currentTrackId = track.trackId
        playbackStatus = "playing"
        anchorHostTimeNanos = SystemClock.elapsedRealtimeNanos()
        anchorTrackPositionMs = posMs
        applyEffectiveGain()
        startService()
        audioEngine.play(track.trackId, file, track.durationMs, anchorHostTimeNanos, posMs, syncToHost = false)
        updateMediaNotification()
        emitState()
    }

    // --- Listen Together Sessions ---

    fun startHostSession(name: String) {
        leaveOrEndSessionInternal(broadcastEnd = false)
        wifiBinder.bindToWifiNetwork()
        inSession = true
        isHost = true
        sessionId = UUID.randomUUID().toString()
        sessionName = name.ifBlank { "$deviceName's SyncPlay" }
        hostDeviceId = deviceId
        epoch = 1
        seq = 0
        poolMode = false
        sessionVolume = 1.0f
        clockOffsetNanos = 0L
        clockLocked = true
        bestRttMs = 0.0
        clockUncertaintyMs = 0.0

        httpPort = httpServer.start(8766)
        startWsServer()
        hostIp = wifiBinder.getLocalIpAddress() ?: "127.0.0.1"

        synchronized(peers) {
            peers.clear()
            peers.add(NativePeer(deviceId, deviceName, "host", true, 0))
        }

        runCatching { mdns.register(sessionId, sessionName, hostIp, wsPort, httpPort, deviceName) }
        runCatching {
            val adv = JSONObject().apply {
                put("sessionName", sessionName)
                put("ip", hostIp)
                put("port", wsPort)
            }.toString()
            nearby.startAdvertising(adv)
        }
        startService()
        log("Started session '$sessionName' on $hostIp:$wsPort")
        emitState()
    }

    fun startDiscovery() {
        wifiBinder.bindToWifiNetwork()
        mdns.startDiscovery()
        nearby.startDiscovery()
        emitState()
    }

    fun stopDiscovery() {
        mdns.stopDiscovery()
        nearby.stopAll()
    }

    fun joinSession(
        targetIp: String,
        targetWsPort: Int,
        targetHttpPort: Int,
        hotspotSsid: String? = null,
        hotspotPass: String? = null
    ) {
        leaveOrEndSessionInternal(broadcastEnd = false)
        inSession = true
        isHost = false
        hostIp = targetIp.trim()
        wsPort = targetWsPort
        httpPort = targetHttpPort
        clockOffsetNanos = 0L
        clockLocked = false
        pingBatch.clear()

        val connectLan = {
            wifiBinder.bindToWifiNetwork()
            startService()
            val client = LanWsClient(
                clientProvider = { wifiBinder.buildBoundOkHttpClient() },
                onConnected = {
                    val hello = JSONObject().apply {
                        put("v", 1)
                        put("type", "hello")
                        put("sessionId", sessionId)
                        put("epoch", epoch)
                        put("seq", 0)
                        put("senderId", deviceId)
                        put("hostTimeNanos", 0L)
                        put("payload", JSONObject().apply {
                            put("name", deviceName)
                            put("relayCapable", hotspot.canActAsRelay())
                        })
                    }
                    wsClient?.send(hello)
                },
                onMessage = { handleClientMessage(it) },
                onDisconnected = { reason ->
                    log("Reconnecting (${reason ?: "dropped"}) — keeping local audio")
                    emitState()
                }
            )
            wsClient = client
            client.connect("ws://$hostIp:$wsPort")
            emitState()
        }

        if (!hotspotSsid.isNullOrBlank()) {
            hotspot.joinRelayHotspot(hotspotSsid, hotspotPass.orEmpty()) { ok ->
                if (ok) connectLan() else connectLan()
            }
        } else {
            connectLan()
        }
    }

    fun leaveOrEndSessionFromService() {
        leaveOrEndSessionInternal(broadcastEnd = true)
    }

    fun leaveOrEndSession() {
        leaveOrEndSessionInternal(broadcastEnd = true)
    }

    private fun leaveOrEndSessionInternal(broadcastEnd: Boolean) {
        localListenerPaused = false
        syncJob?.cancel()
        syncJob = null
        if (broadcastEnd && isHost && inSession) {
            val endMsg = JSONObject().apply {
                put("v", 1)
                put("type", "end_session")
                put("sessionId", sessionId)
                put("epoch", epoch)
                put("seq", ++seq)
                put("senderId", deviceId)
                put("hostTimeNanos", SystemClock.elapsedRealtimeNanos())
                put("payload", JSONObject().put("reason", "Host ended the session"))
            }
            wsServer?.broadcast(endMsg)
        }
        audioEngine.stop()
        cache.cancelAll()
        wsClient?.disconnect()
        wsClient = null
        wsServer?.stop()
        wsServer = null
        httpServer.stop()
        mdns.unregister()
        nearby.stopAll()
        hotspot.stopAll()
        wifiBinder.unbindProcessNetwork()

        inSession = false
        isHost = false
        sessionId = ""
        playbackStatus = "stopped"
        synchronized(peers) { peers.clear() }
        if (serviceRunning) stopService()
        emitState()
    }

    // --- Playback & Role Actions ---

    private fun addTracksToSession(tracks: List<NativeTrack>) {
        if (!canPerform("add_song")) {
            lastNotice = "Only host, DJs, or Pool mode can add songs"
            emitState()
            return
        }
        val warnings = tracks.filter { it.sizeBytes > 50L * 1024L * 1024L }
        if (warnings.isNotEmpty()) {
            lastNotice = "Warning: '${warnings.first().title}' is over 50 MB and may take longer to transfer."
        }
        scope.launch {
            for (t in tracks) {
                if (isHost) {
                    hostAddTrack(t)
                } else {
                    val f = cache.getCached(t.sha256) ?: continue
                    val ok = cache.uploadToHost(
                        f, t.sha256, "http://$hostIp:$httpPort/tracks/upload",
                        wifiBinder.buildBoundOkHttpClient()
                    )
                    if (ok) {
                        sendCommandToHost("add_song", JSONObject().put("track", t.toJson()))
                    }
                }
            }
        }
    }

    private fun hostAddTrack(track: NativeTrack) {
        synchronized(queue) { queue.add(track) }
        val autoPlay = currentTrackId == null
        if (autoPlay) {
            hostScheduleTrack(track.trackId, 0L, "playing")
        } else {
            seq++
            broadcastState()
            prefetchNextTrack()
        }
    }

    fun selectTrack(trackId: String) {
        if (!inSession) {
            val t = synchronized(queue) { queue.firstOrNull { it.trackId == trackId } } ?: return
            startStandaloneTrack(t, 0L)
            return
        }
        if (!canPerform("skip")) {
            lastNotice = "Only the host and DJs can skip songs"
            emitState()
            return
        }
        if (isHost) hostScheduleTrack(trackId, 0L, "playing")
        else sendCommandToHost("skip", JSONObject().put("trackId", trackId))
    }

    fun togglePlayPause() {
        val tId = currentTrackId ?: synchronized(queue) { queue.firstOrNull()?.trackId } ?: return
        if (!inSession) {
            if (playbackStatus == "playing") {
                val pos = audioEngine.measureCurrentPositionMs()
                playbackStatus = "paused"
                anchorTrackPositionMs = pos
                audioEngine.pause(pos)
            } else {
                val t = synchronized(queue) { queue.firstOrNull { it.trackId == tId } } ?: return
                startStandaloneTrack(t, anchorTrackPositionMs)
            }
            updateMediaNotification()
            emitState()
            return
        }
        if (!canPerform("play")) {
            localListenerPaused = !localListenerPaused
            if (localListenerPaused) {
                audioEngine.pause(audioEngine.measureCurrentPositionMs())
                lastNotice = "Paused on this device only. Tap Play to resync."
            } else {
                lastNotice = "Resyncing with session..."
                applyPlaybackLocally()
            }
            updateMediaNotification()
            emitState()
            return
        }
        val nextStatus = if (playbackStatus == "playing") "paused" else "playing"
        val pos = if (playbackStatus == "playing") audioEngine.measureCurrentPositionMs() else anchorTrackPositionMs
        if (isHost) hostScheduleTrack(tId, pos, nextStatus)
        else sendCommandToHost(if (nextStatus == "paused") "pause" else "play", JSONObject().apply {
            put("trackId", tId)
            put("positionMs", pos)
        })
    }

    fun nextTrack() {
        val next = computeNextTrack() ?: return
        selectTrack(next.trackId)
    }

    fun previousTrack() {
        val pos = if (playbackStatus == "playing") audioEngine.measureCurrentPositionMs() else anchorTrackPositionMs
        if (pos > 3000L && currentTrackId != null) {
            seekTo(0L)
            return
        }
        val prev = synchronized(queue) {
            val idx = queue.indexOfFirst { it.trackId == currentTrackId }
            if (idx > 0) queue[idx - 1] else queue.firstOrNull()
        } ?: return
        selectTrack(prev.trackId)
    }

    fun seekTo(positionMs: Long) {
        val tId = currentTrackId ?: return
        if (!inSession) {
            val t = synchronized(queue) { queue.firstOrNull { it.trackId == tId } } ?: return
            if (playbackStatus == "playing") startStandaloneTrack(t, positionMs)
            else {
                anchorTrackPositionMs = positionMs
                emitState()
            }
            return
        }
        if (!canPerform("seek")) {
            lastNotice = "Only the host and DJs can seek"
            emitState()
            return
        }
        if (isHost) hostScheduleTrack(tId, positionMs, playbackStatus)
        else sendCommandToHost("seek", JSONObject().apply {
            put("trackId", tId)
            put("positionMs", positionMs)
        })
    }

    fun setShuffle(enabled: Boolean) {
        shuffle = enabled
        if (isHost && inSession) {
            seq++
            broadcastState()
        }
        emitState()
    }

    fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            "off" -> "all"
            "all" -> "one"
            else -> "off"
        }
        if (isHost && inSession) {
            seq++
            broadcastState()
        }
        emitState()
    }

    fun reorderQueue(oldIdx: Int, newIdx: Int) {
        if (inSession && !canPerform("reorder")) {
            lastNotice = "Only the host and DJs can reorder the queue"
            emitState()
            return
        }
        if (!inSession || isHost) {
            synchronized(queue) {
                if (oldIdx in queue.indices && newIdx in queue.indices) {
                    val m = queue.removeAt(oldIdx)
                    queue.add(newIdx, m)
                }
            }
            if (isHost) {
                seq++
                broadcastState()
            } else emitState()
        } else {
            sendCommandToHost("reorder", JSONObject().apply {
                put("oldIndex", oldIdx)
                put("newIndex", newIdx)
            })
        }
    }

    fun setMyVolume(vol: Float) {
        myLocalVolume = vol.coerceIn(0f, 1f)
        applyEffectiveGain()
        emitState()
    }

    fun setSessionVolume(vol: Float) {
        if (inSession && !canPerform("volume")) {
            lastNotice = "Only the host and DJs can move Everyone volume"
            emitState()
            return
        }
        val clamped = vol.coerceIn(0f, 1f)
        if (!inSession || isHost) {
            sessionVolume = clamped
            applyEffectiveGain()
            if (isHost) {
                seq++
                broadcastState()
            } else emitState()
        } else {
            wsClient?.send(JSONObject().apply {
                put("v", 1)
                put("type", "volume")
                put("sessionId", sessionId)
                put("epoch", epoch)
                put("seq", 0)
                put("senderId", deviceId)
                put("hostTimeNanos", 0L)
                put("payload", JSONObject().put("sessionVolume", clamped.toDouble()))
            })
        }
    }

    fun setPoolMode(enabled: Boolean) {
        if (!isHost) return
        poolMode = enabled
        seq++
        broadcastState()
    }

    fun setPeerDj(targetId: String, isDj: Boolean) {
        if (!isHost || targetId == deviceId) return
        synchronized(peers) {
            for (i in peers.indices) {
                if (peers[i].deviceId == targetId) {
                    peers[i] = peers[i].copy(role = if (isDj) "dj" else "listener")
                }
            }
        }
        seq++
        broadcastState()
    }

    fun removePeer(targetId: String) {
        if (!isHost || targetId == deviceId) return
        wsServer?.kick(targetId)
        synchronized(peers) { peers.removeAll { it.deviceId == targetId } }
        seq++
        broadcastState()
    }

    fun setEarphoneDelayMs(ms: Int) {
        val updated = routeWatcher.setDelayForActiveRoute(ms)
        audioEngine.earphoneDelayMs = updated.delayMs
        emitState()
    }

    private fun hostScheduleTrack(trackId: String, posMs: Long, status: String) {
        val t = synchronized(queue) { queue.firstOrNull { it.trackId == trackId } } ?: return
        val prefetched = cache.getCached(t.sha256) != null
        val countdownMs = when {
            status != "playing" -> 80L
            prefetched -> 500L
            else -> 2000L
        }
        val hostNow = SystemClock.elapsedRealtimeNanos()
        currentTrackId = trackId
        playbackStatus = status
        anchorHostTimeNanos = hostNow + countdownMs * 1_000_000L
        anchorTrackPositionMs = posMs
        seq++
        broadcastState()
        applyPlaybackLocally()
        prefetchNextTrack()
    }

    private fun applyPlaybackLocally() {
        val tId = currentTrackId ?: return
        val t = synchronized(queue) { queue.firstOrNull { it.trackId == tId } } ?: return
        val nextT = computeNextTrack()
        cache.cancelExcept(listOfNotNull(t.sha256, nextT?.sha256).toSet())

        if (playbackStatus != "playing" || (inSession && !canPerform("play") && localListenerPaused)) {
            audioEngine.pause(anchorTrackPositionMs)
            updateMediaNotification()
            emitState()
            return
        }
        val cached = cache.getCached(t.sha256)
        if (cached != null) {
            applyEffectiveGain()
            audioEngine.play(
                t.trackId, cached, t.durationMs,
                anchorHostTimeNanos, anchorTrackPositionMs, syncToHost = inSession
            )
            updateMediaNotification()
        } else if (inSession && !isHost) {
            val url = "http://$hostIp:$httpPort/tracks/${t.sha256}"
            cache.downloadAsync(
                sha256 = t.sha256,
                url = url,
                expectedBytes = t.sizeBytes,
                client = wifiBinder.buildBoundOkHttpClient(),
                onReady = { file ->
                    if (currentTrackId == t.trackId && playbackStatus == "playing") {
                        applyEffectiveGain()
                        audioEngine.play(
                            t.trackId, file, t.durationMs,
                            anchorHostTimeNanos, anchorTrackPositionMs, syncToHost = true
                        )
                        updateMediaNotification()
                    }
                },
                onError = { err -> log("Transfer failed: $err") }
            )
        }
    }

    private fun prefetchNextTrack() {
        if (!inSession || isHost) return
        val nextT = computeNextTrack() ?: return
        if (cache.getCached(nextT.sha256) != null) return
        cache.downloadAsync(
            sha256 = nextT.sha256,
            url = "http://$hostIp:$httpPort/tracks/${nextT.sha256}",
            expectedBytes = nextT.sizeBytes,
            client = wifiBinder.buildBoundOkHttpClient(),
            onReady = { log("Prefetched '${nextT.title}'") },
            onError = {}
        )
    }

    private fun handleTrackCompleted(completedId: String) {
        if (currentTrackId != completedId || playbackStatus != "playing") return
        if (inSession && !isHost) return
        val next = computeNextTrack()
        if (next != null) {
            if (isHost) hostScheduleTrack(next.trackId, 0L, "playing")
            else startStandaloneTrack(next, 0L)
        } else {
            playbackStatus = "stopped"
            anchorTrackPositionMs = 0L
            if (isHost) {
                seq++
                broadcastState()
            } else emitState()
        }
    }

    private fun computeNextTrack(): NativeTrack? = synchronized(queue) {
        if (queue.isEmpty()) return@synchronized null
        if (currentTrackId == null) return@synchronized queue.first()
        if (repeatMode == "one") return@synchronized queue.firstOrNull { it.trackId == currentTrackId }
        val idx = queue.indexOfFirst { it.trackId == currentTrackId }
        if (shuffle && queue.size > 1) {
            queue.filter { it.trackId != currentTrackId }.random()
        } else if (idx >= 0 && idx + 1 < queue.size) {
            queue[idx + 1]
        } else if (repeatMode == "all") {
            queue.first()
        } else null
    }

    // --- Host & Client Protocol Handling ---

    private fun startWsServer() {
        val srv = LanWsServer(
            port = 8765,
            clockNowNanos = { SystemClock.elapsedRealtimeNanos() },
            onMessage = { devId, conn, json -> handleHostMessage(devId, conn, json) },
            onDisconnected = { devId ->
                if (devId != null && isHost) {
                    synchronized(peers) {
                        for (i in peers.indices) {
                            if (peers[i].deviceId == devId) peers[i] = peers[i].copy(connected = false)
                        }
                    }
                    seq++
                    broadcastState()
                }
            }
        )
        wsPort = srv.start()
        wsServer = srv
    }

    private fun handleHostMessage(senderId: String?, conn: LanWsServer.Conn, json: JSONObject) {
        val type = json.optString("type")
        val payload = json.optJSONObject("payload") ?: JSONObject()
        when (type) {
            "hello" -> {
                val id = json.optString("senderId").takeIf { it.isNotBlank() } ?: return
                val name = payload.optString("name", "Phone").take(32)
                conn.let { wsServer?.registerDevice(id, it) }
                synchronized(peers) {
                    peers.removeAll { it.deviceId == id }
                    peers.add(NativePeer(id, name, if (id == hostDeviceId) "host" else "listener", true, 1))
                }
                seq++
                broadcastState()
            }
            "command" -> {
                val id = senderId ?: return
                val action = payload.optString("action")
                if (!roleCanPerform(roleFor(id), action)) {
                    wsServer?.sendTo(id, errorMsg("Permission denied for $action"))
                    return
                }
                when (action) {
                    "add_song" -> {
                        val tJson = payload.optJSONObject("track") ?: return
                        hostAddTrack(NativeTrack.fromJson(tJson))
                    }
                    "play", "pause", "skip", "seek" -> {
                        val tId = payload.optString("trackId", currentTrackId ?: "")
                        if (tId.isBlank()) return
                        val status = if (action == "pause") "paused" else if (action == "seek") playbackStatus else "playing"
                        val pos = payload.optLong("positionMs", 0L)
                        hostScheduleTrack(tId, pos, status)
                    }
                    "reorder" -> {
                        val o = payload.optInt("oldIndex", -1)
                        val n = payload.optInt("newIndex", -1)
                        synchronized(queue) {
                            if (o in queue.indices && n in queue.indices) {
                                val item = queue.removeAt(o)
                                queue.add(n, item)
                            }
                        }
                        seq++
                        broadcastState()
                    }
                }
            }
            "volume" -> {
                val id = senderId ?: return
                if (!roleCanPerform(roleFor(id), "volume")) {
                    wsServer?.sendTo(id, errorMsg("Only host and DJs can move Everyone volume"))
                    return
                }
                sessionVolume = payload.optDouble("sessionVolume", 1.0).toFloat().coerceIn(0f, 1f)
                applyEffectiveGain()
                seq++
                broadcastState()
            }
        }
    }

    private fun handleClientMessage(json: JSONObject) {
        when (json.optString("type")) {
            "pong" -> {
                val t4 = SystemClock.elapsedRealtimeNanos()
                val p = json.optJSONObject("payload") ?: return
                val t1 = p.optLong("t1", 0L)
                val t2 = p.optLong("t2", 0L)
                val t3 = p.optLong("t3", 0L)
                val rtt = (t4 - t1) - (t3 - t2)
                if (rtt in 0L..2_000_000_000L) {
                    val offset = ((t2 - t1) + (t3 - t4)) / 2L
                    synchronized(pingBatch) {
                        pingBatch.add(Triple(rtt, offset, rtt / 2L))
                        if (pingBatch.size >= 8) {
                            val best = pingBatch.minByOrNull { it.first }!!
                            pingBatch.clear()
                            clockOffsetNanos = if (!clockLocked) best.second else (clockOffsetNanos + best.second) / 2L
                            bestRttMs = best.first / 1_000_000.0
                            clockUncertaintyMs = best.third / 1_000_000.0
                            clockLocked = true
                            emitState()
                        }
                    }
                }
            }
            "state" -> {
                val st = json.optJSONObject("payload")?.optJSONObject("state") ?: return
                val nextEpoch = st.optInt("epoch", 1)
                val nextSeq = st.optInt("sequenceNumber", 0)
                if (nextEpoch < epoch || (nextEpoch == epoch && nextSeq <= seq)) return

                val prevTrack = currentTrackId
                val prevStatus = playbackStatus
                val prevAnchorPos = anchorTrackPositionMs
                val prevAnchorNs = anchorHostTimeNanos

                sessionId = st.optString("sessionId", sessionId)
                sessionName = st.optString("sessionName", sessionName)
                hostDeviceId = st.optString("hostDeviceId", hostDeviceId)
                epoch = nextEpoch
                seq = nextSeq
                poolMode = st.optBoolean("poolMode", false)
                sessionVolume = st.optDouble("sessionVolume", 1.0).toFloat().coerceIn(0f, 1f)
                playbackStatus = st.optString("status", "stopped")
                currentTrackId = st.optString("currentTrackId", "").takeIf { it.isNotEmpty() }
                anchorHostTimeNanos = st.optLong("anchorHostTimeNanos", 0L)
                anchorTrackPositionMs = st.optLong("anchorTrackPositionMs", 0L)
                shuffle = st.optBoolean("shuffle", false)
                repeatMode = st.optString("repeatMode", "off")

                val qArr = st.optJSONArray("queue") ?: JSONArray()
                synchronized(queue) {
                    queue.clear()
                    for (i in 0 until qArr.length()) queue.add(NativeTrack.fromJson(qArr.getJSONObject(i)))
                }
                val pArr = st.optJSONArray("peers") ?: JSONArray()
                synchronized(peers) {
                    peers.clear()
                    for (i in 0 until pArr.length()) {
                        val pj = pArr.getJSONObject(i)
                        peers.add(
                            NativePeer(
                                deviceId = pj.optString("deviceId"),
                                name = pj.optString("name"),
                                role = pj.optString("role", "listener"),
                                connected = pj.optBoolean("connected", true),
                                treeDepth = pj.optInt("treeDepth", 0),
                                rttMs = pj.optDouble("rttMs", 0.0),
                                driftMs = pj.optDouble("driftMs", 0.0)
                            )
                        )
                    }
                }

                applyEffectiveGain()
                if (syncJob == null) startPeriodicClockSync()

                val playbackChanged = prevTrack != currentTrackId ||
                    prevStatus != playbackStatus ||
                    prevAnchorPos != anchorTrackPositionMs ||
                    prevAnchorNs != anchorHostTimeNanos
                if (playbackChanged) applyPlaybackLocally()
                prefetchNextTrack()
                emitState()
            }
            "end_session" -> {
                val reason = json.optJSONObject("payload")?.optString("reason") ?: "Host ended the session"
                lastNotice = reason
                leaveOrEndSessionInternal(broadcastEnd = false)
            }
            "error" -> {
                lastNotice = json.optJSONObject("payload")?.optString("reason")
                emitState()
            }
        }
    }

    private fun startPeriodicClockSync() {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive && inSession && !isHost) {
                for (i in 0 until 8) {
                    val t1 = SystemClock.elapsedRealtimeNanos()
                    wsClient?.send(JSONObject().apply {
                        put("v", 1)
                        put("type", "ping")
                        put("sessionId", sessionId)
                        put("epoch", epoch)
                        put("seq", ++pingSeq)
                        put("senderId", deviceId)
                        put("hostTimeNanos", t1)
                        put("payload", JSONObject().put("t1", t1))
                    })
                    delay(35L)
                }
                delay(10_000L)
            }
        }
    }

    private fun sendCommandToHost(action: String, payload: JSONObject) {
        payload.put("action", action)
        wsClient?.send(JSONObject().apply {
            put("v", 1)
            put("type", "command")
            put("sessionId", sessionId)
            put("epoch", epoch)
            put("seq", 0)
            put("senderId", deviceId)
            put("hostTimeNanos", 0L)
            put("payload", payload)
        })
    }

    private fun broadcastState() {
        val stateObj = JSONObject().apply {
            put("sessionId", sessionId)
            put("sessionName", sessionName)
            put("hostDeviceId", hostDeviceId)
            put("epoch", epoch)
            put("sequenceNumber", seq)
            put("poolMode", poolMode)
            put("sessionVolume", sessionVolume.toDouble())
            put("status", playbackStatus)
            put("currentTrackId", currentTrackId)
            put("anchorHostTimeNanos", anchorHostTimeNanos)
            put("anchorTrackPositionMs", anchorTrackPositionMs)
            put("shuffle", shuffle)
            put("repeatMode", repeatMode)
            put("queue", JSONArray().apply { synchronized(queue) { queue.forEach { put(it.toJson()) } } })
            put("peers", JSONArray().apply { synchronized(peers) { peers.forEach { put(it.toJson()) } } })
        }
        wsServer?.broadcast(JSONObject().apply {
            put("v", 1)
            put("type", "state")
            put("sessionId", sessionId)
            put("epoch", epoch)
            put("seq", seq)
            put("senderId", deviceId)
            put("hostTimeNanos", SystemClock.elapsedRealtimeNanos())
            put("payload", JSONObject().put("state", stateObj))
        })
        emitState()
    }

    private fun errorMsg(reason: String) = JSONObject().apply {
        put("v", 1)
        put("type", "error")
        put("sessionId", sessionId)
        put("epoch", epoch)
        put("seq", seq)
        put("senderId", deviceId)
        put("hostTimeNanos", SystemClock.elapsedRealtimeNanos())
        put("payload", JSONObject().put("reason", reason))
    }

    private fun roleFor(id: String): String =
        synchronized(peers) { peers.firstOrNull { it.deviceId == id }?.role } ?: "listener"

    private fun canPerform(action: String): Boolean =
        if (!inSession) true else roleCanPerform(roleFor(deviceId), action)

    private fun roleCanPerform(role: String, action: String): Boolean = when (action) {
        "add_song" -> role == "host" || role == "dj" || poolMode
        else -> role == "host" || role == "dj"
    }

    private fun applyEffectiveGain() {
        val gain = if (inSession) minOf(sessionVolume, myLocalVolume) else myLocalVolume
        audioEngine.setOutputGain(gain, rampMs = 300L)
    }

    fun isLocallyPlaying(): Boolean = audioEngine.isPlaying

    fun onAudioFocusLost(permanent: Boolean) {
        if (audioEngine.isPlaying) audioEngine.pause(audioEngine.measureCurrentPositionMs())
        if (permanent) log("Audio focus lost")
    }

    fun onAudioFocusDuck(duck: Boolean) {
        val base = if (inSession) minOf(sessionVolume, myLocalVolume) else myLocalVolume
        audioEngine.setOutputGain(if (duck) base * 0.25f else base, rampMs = 150L)
    }

    fun onAudioFocusRegained() {
        if (playbackStatus == "playing") applyPlaybackLocally()
    }

    private fun startService() {
        if (serviceRunning) return
        val i = Intent(appContext, MediaService::class.java).apply { action = MediaService.ACTION_START }
        runCatching {
            appContext.startForegroundService(i)
            serviceRunning = true
        }
    }

    private fun stopService() {
        serviceRunning = false
        val i = Intent(appContext, MediaService::class.java).apply { action = MediaService.ACTION_STOP }
        runCatching { appContext.startService(i) }
    }

    private fun updateMediaNotification() {
        if (!serviceRunning) return
        val t = synchronized(queue) { queue.firstOrNull { it.trackId == currentTrackId } }
        val key = "${t?.trackId}|$playbackStatus|${peers.size}"
        if (key == lastNotifiedKey) return
        lastNotifiedKey = key
        val i = Intent(appContext, MediaService::class.java).apply {
            action = MediaService.ACTION_UPDATE
            putExtra(MediaService.EXTRA_TITLE, t?.title ?: "SyncPlay")
            putExtra(
                MediaService.EXTRA_SUBTITLE,
                if (inSession) "${t?.artist ?: sessionName} • ${peers.count { it.connected }} listening"
                else (t?.artist ?: "Offline Player")
            )
            putExtra(MediaService.EXTRA_PLAYING, playbackStatus == "playing")
        }
        runCatching { appContext.startService(i) }
    }

    private fun log(msg: String) {
        synchronized(logs) {
            logs.addFirst(msg)
            while (logs.size > 40) logs.removeLast()
        }
    }

    fun clearNotice() {
        lastNotice = null
        emitState()
    }

    fun buildStateJson(telemetryOnly: Boolean = false): JSONObject {
        val nowMs = System.currentTimeMillis()
        if (!telemetryOnly || nowMs - lastNetInspectMs >= 5000L) {
            cachedNetSnapshot = wifiBinder.inspect()
            lastNetInspectMs = nowMs
        }
        val net = cachedNetSnapshot
        val route = routeWatcher.route.value
        val curId = currentTrackId
        val sendArt = !telemetryOnly || curId != lastArtworkTrackSent
        if (sendArt) lastArtworkTrackSent = curId

        return JSONObject().apply {
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("inSession", inSession)
            put("isHost", isHost)
            put("sessionId", sessionId)
            put("sessionName", sessionName)
            put("myRole", if (inSession) roleFor(deviceId) else "host")
            put("poolMode", poolMode)
            put("sessionVolume", sessionVolume.toDouble())
            put("myVolume", myLocalVolume.toDouble())
            put("playbackStatus", playbackStatus)
            put("currentTrackId", curId)
            put("shuffle", shuffle)
            put("repeatMode", repeatMode)
            put("notice", lastNotice)
            if (sendArt) put("artworkBase64", curId?.let { artworkByTrack[it] })

            put("positionMs", lastTelemetry.positionMs)
            put("durationMs", lastTelemetry.durationMs)
            put("driftMs", lastTelemetry.driftMs)
            put("bufferHealthPercent", lastTelemetry.bufferHealthPercent)
            put("hardSeeksCount", lastTelemetry.hardSeeksCount)
            put("clockOffsetMs", clockOffsetNanos / 1_000_000.0)
            put("bestRttMs", bestRttMs)
            put("uncertaintyMs", clockUncertaintyMs)
            put("clockLocked", clockLocked)

            put("outputDevice", route.displayName)
            put("outputCategory", route.category)
            put("earphoneDelayMs", route.delayMs)
            put("isBluetooth", route.isBluetooth)

            put("transportLabel", net.transportLabel)
            put("localIp", net.localIp)
            put("staApSupported", net.staApSupported)
            put("nearbyAvailable", nearby.isAvailable())

            put("queue", JSONArray().apply { synchronized(queue) { queue.forEach { put(it.toJson()) } } })
            put("peers", JSONArray().apply { synchronized(peers) { peers.forEach { put(it.toJson()) } } })

            put("nearbySessions", JSONArray().apply {
                mdns.sessions.value.forEach { s ->
                    put(JSONObject().apply {
                        put("source", "lan")
                        put("sessionName", s.sessionName)
                        put("hostName", s.hostName)
                        put("hostIp", s.hostIp)
                        put("wsPort", s.wsPort)
                        put("httpPort", s.httpPort)
                    })
                }
                nearby.discovered.value.forEach { n ->
                    put(JSONObject().apply {
                        put("source", "nearby")
                        put("sessionName", n.sessionName)
                        put("hostName", n.endpointName)
                        put("hostIp", n.hostIp ?: "")
                        put("wsPort", n.wsPort)
                        put("httpPort", n.wsPort + 1)
                        put("hotspotSsid", n.hotspotSsid)
                        put("hotspotPass", n.hotspotPassphrase)
                    })
                }
            })

            put("downloads", JSONObject().apply {
                downloadPercentBySha.forEach { (k, v) -> put(k, v) }
            })

            put("logs", JSONArray().apply { synchronized(logs) { logs.forEach { put(it) } } })
        }
    }

    fun emitState(telemetryOnly: Boolean = false) {
        onStateJson?.invoke(buildStateJson(telemetryOnly))
    }
}
