package com.syncnada.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import com.syncnada.app.audio.AudioDecoder
import com.syncnada.app.audio.AudioOutputMonitor
import com.syncnada.app.audio.ClockProvider
import com.syncnada.app.audio.PlaybackTelemetry
import com.syncnada.app.audio.SyncAudioPlayer
import com.syncnada.app.audio.SystemClockProvider
import com.syncnada.app.cache.TrackCacheManager
import com.syncnada.app.cache.TransferProgress
import com.syncnada.app.network.DiscoveredSession
import com.syncnada.app.network.LocalHttpFileServer
import com.syncnada.app.network.NetworkBindingHelper
import com.syncnada.app.network.NsdDiscoveryManager
import com.syncnada.app.network.SessionWebSocketClient
import com.syncnada.app.network.SessionWebSocketServer
import com.syncnada.app.protocol.CommandFence
import com.syncnada.app.protocol.ParticipantInfo
import com.syncnada.app.protocol.PlaybackCommandEnvelope
import com.syncnada.app.protocol.PlaybackState
import com.syncnada.app.protocol.RepeatMode
import com.syncnada.app.protocol.Role
import com.syncnada.app.protocol.SessionMode
import com.syncnada.app.protocol.SessionPolicy
import com.syncnada.app.protocol.SessionStateSnapshot
import com.syncnada.app.protocol.TrackInfo
import com.syncnada.app.protocol.VolumeConsentMode
import com.syncnada.app.relay.RelayTopologyManager
import com.syncnada.app.service.SyncNadaService
import com.syncnada.app.session.ActiveHostVote
import com.syncnada.app.session.HostVotingManager
import com.syncnada.app.session.RoleManager
import com.syncnada.app.session.RemoteVolumeDecision
import com.syncnada.app.session.VoteOutcome
import com.syncnada.app.session.VolumeConsentManager
import com.syncnada.app.sync.ClockSynchronizer
import com.syncnada.app.sync.SyncSample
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
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class SyncNadaEngine private constructor(private val appContext: Context) {

    companion object {
        @Volatile
        private var instance: SyncNadaEngine? = null

        fun getInstance(context: Context): SyncNadaEngine =
            instance ?: synchronized(this) {
                instance ?: SyncNadaEngine(context.applicationContext).also { instance = it }
            }

        fun getInstanceOrNull(): SyncNadaEngine? = instance
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = appContext.getSharedPreferences("syncnada_prefs", Context.MODE_PRIVATE)

    val deviceId: String = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device_id", it).apply()
    }

    @Volatile
    var deviceName: String = prefs.getString("device_name", null) ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        private set

    private val clockProvider: ClockProvider = SystemClockProvider()
    val clockSync = ClockSynchronizer(minBatchSize = 8, resyncIntervalMs = 10_000L)
    val networkHelper = NetworkBindingHelper(appContext)
    val nsdDiscovery = NsdDiscoveryManager(appContext)
    val cacheManager = TrackCacheManager(appContext)
    val outputMonitor = AudioOutputMonitor(appContext)
    val audioPlayer = SyncAudioPlayer(clockProvider, clockSync)
    val volumeConsent = VolumeConsentManager()
    val votingManager = HostVotingManager()
    val relayTopology = RelayTopologyManager()

    private val httpServer = LocalHttpFileServer(cacheManager)
    private var wsServer: SessionWebSocketServer? = null
    private var wsClient: SessionWebSocketClient? = null

    private var commandFence = CommandFence("")
    private var syncLoopJob: Job? = null
    private var voteTimerJob: Job? = null
    private var stateBroadcastJob: Job? = null

    // Artwork base64 cache by trackId
    private val artworkCache = ConcurrentHashMap<String, String>()
    private val downloadProgressMap = ConcurrentHashMap<String, TransferProgress>()
    private val eventLog = ArrayDeque<String>()

    @Volatile
    private var isCoordinator = false

    @Volatile
    private var isRelayActive = false

    @Volatile
    private var serviceActive = false

    @Volatile
    private var activeSessionToken: String = ""

    @Volatile
    private var currentHostIp: String = ""

    @Volatile
    private var currentWsPort: Int = 8765

    @Volatile
    private var currentHttpPort: Int = 8766

    @Volatile
    private var sessionSnapshot: SessionStateSnapshot? = null

    @Volatile
    private var lastTelemetry: PlaybackTelemetry = PlaybackTelemetry(null, false, 0L, 0L, 0.0, 1.0f, 100, 0)

    @Volatile
    private var lastNotificationText: String? = null

    @Volatile
    private var connectionStatusText: String = "Idle"

    private val pendingPingT1 = ConcurrentHashMap<Int, Long>()
    private var pingSeq = 0

    @Volatile
    private var cachedNetworkStatus = networkHelper.inspectStatus()

    @Volatile
    private var lastNetworkInspectMs = 0L

    @Volatile
    private var lastNotifiedKey: String = ""

    @Volatile
    private var lastArtworkSentTrackId: String? = null

    var onUiEvent: ((JSONObject) -> Unit)? = null

    init {
        outputMonitor.onProfileChanged = { profile ->
            audioPlayer.calibrationOffsetMs = profile.calibrationMs
            updateLocalOutputRoute(profile.routeCategory)
            emitStateToUi()
        }
        audioPlayer.calibrationOffsetMs = outputMonitor.activeProfile.value.calibrationMs
        outputMonitor.start()

        audioPlayer.onTelemetry = { telemetry ->
            lastTelemetry = telemetry
            updateForegroundNotification()
            emitStateToUi(telemetryOnly = true)
        }

        audioPlayer.onTrackCompleted = { completedTrackId ->
            handleLocalTrackCompleted(completedTrackId)
        }

        cacheManager.onProgress = { progress ->
            downloadProgressMap[progress.sha256] = progress
            emitStateToUi()
        }

        httpServer.onTrackUploaded = { sha, _ ->
            addEventLog("Received DJ track upload ${sha.take(8)}...")
        }

        scope.launch {
            nsdDiscovery.discoveredSessions.collect {
                emitStateToUi()
            }
        }
    }

    fun setDeviceName(name: String) {
        val trimmed = name.trim().take(32)
        if (trimmed.isNotEmpty()) {
            deviceName = trimmed
            prefs.edit().putString("device_name", trimmed).apply()
            emitStateToUi()
        }
    }

    fun createSession(
        sessionName: String,
        mode: SessionMode,
        customPolicy: SessionPolicy? = null
    ): JSONObject {
        leaveSession()

        val sessionId = UUID.randomUUID().toString()
        val pin = "%06d".format(SecureRandom().nextInt(1_000_000))
        val tokenBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val token = Base64.encodeToString(tokenBytes, Base64.NO_WRAP or Base64.URL_SAFE)

        val policy = customPolicy ?: SessionPolicy.forMode(mode)
        isCoordinator = true
        isRelayActive = false
        activeSessionToken = token
        clockSync.reset()
        commandFence = CommandFence(sessionId)

        val httpPort = httpServer.start(8766, token)
        val wsPort = findOpenWsPort(8765)
        startWsServer(wsPort)

        currentHttpPort = httpPort
        currentWsPort = wsPort
        currentHostIp = networkHelper.getLocalIpAddress() ?: "127.0.0.1"

        val me = ParticipantInfo(
            deviceId = deviceId,
            deviceName = deviceName,
            role = Role.OWNER,
            connected = true,
            relayCapable = networkHelper.isSimultaneousStaApSupported() || networkHelper.isWifiDirectSupported(),
            outputRoute = outputMonitor.activeProfile.value.routeCategory
        )

        val snapshot = SessionStateSnapshot(
            sessionId = sessionId,
            sessionName = sessionName.ifBlank { "SyncNada Session" },
            sessionPin = pin,
            sessionEpoch = 1L,
            sequenceNumber = 0L,
            ownerDeviceId = deviceId,
            primaryHostDeviceId = deviceId,
            clockAuthorityDeviceId = deviceId,
            policy = policy,
            currentTrackId = null,
            nextTrackId = null,
            playbackState = PlaybackState.STOPPED,
            anchorHostTimeNanos = clockProvider.elapsedRealtimeNanos(),
            anchorTrackPositionMs = 0L,
            shuffle = false,
            repeatMode = RepeatMode.OFF,
            queue = emptyList(),
            participants = listOf(me)
        )
        sessionSnapshot = snapshot

        relayTopology.clear()
        relayTopology.registerRoot(deviceId, deviceName, "ws://$currentHostIp:$wsPort")

        runCatching {
            nsdDiscovery.registerSession(
                sessionId = sessionId,
                deviceIdSuffix = deviceId,
                sessionName = snapshot.sessionName,
                targetHostIp = currentHostIp,
                wsPort = wsPort,
                httpPort = httpPort,
                mode = policy.mode.name,
                deviceName = deviceName,
                peerRole = "HOST",
                openJoin = !policy.requirePinForNearby
            )
        }
        startForegroundService()
        startVoteMonitorLoop()
        runCatching {
            saveRecentSession(snapshot.sessionName, currentHostIp, wsPort, httpPort, pin)
        }

        connectionStatusText = "Hosting on $currentHostIp:$wsPort"
        addEventLog("Created session '${snapshot.sessionName}' (PIN $pin)")
        emitStateToUi()

        return buildQrPayload(snapshot)
    }

    fun joinSession(
        hostIp: String,
        wsPort: Int,
        httpPort: Int,
        pin: String,
        token: String? = null,
        openJoin: Boolean = false
    ) {
        leaveSession()

        isCoordinator = false
        isRelayActive = false
        currentHostIp = hostIp.trim()
        currentWsPort = wsPort
        currentHttpPort = httpPort
        activeSessionToken = token.orEmpty()
        clockSync.reset()
        volumeConsent.revokeConsent()

        connectionStatusText = "Connecting to $currentHostIp:$currentWsPort..."
        addEventLog("Joining $currentHostIp:$currentWsPort")
        startForegroundService()

        val client = SessionWebSocketClient(
            httpClientProvider = { networkHelper.buildBoundOkHttpClient() },
            onConnected = {
                connectionStatusText = "Connected, authenticating..."
                val auth = JSONObject().apply {
                    put("type", "AUTH_JOIN")
                    put("deviceId", deviceId)
                    put("deviceName", deviceName)
                    put("pin", pin.trim())
                    put("token", activeSessionToken)
                    put("openJoin", openJoin)
                    put("relayCapable", networkHelper.isSimultaneousStaApSupported())
                    put("outputRoute", outputMonitor.activeProfile.value.routeCategory)
                }
                wsClient?.sendJson(auth)
            },
            onMessageJson = { json -> handleClientIncomingMessage(json) },
            onDisconnected = { reason ->
                connectionStatusText = "Reconnecting (${reason ?: "network interrupted"}) — playing locally"
                emitStateToUi()
            }
        )
        wsClient = client
        client.connect("ws://$currentHostIp:$currentWsPort")
        emitStateToUi()
    }

    fun leaveSession() {
        syncLoopJob?.cancel()
        voteTimerJob?.cancel()
        stateBroadcastJob?.cancel()
        audioPlayer.stopAll()
        cacheManager.cancelAll()
        wsClient?.disconnect()
        wsClient = null
        runCatching { wsServer?.stop(500) }
        wsServer = null
        httpServer.stop()
        nsdDiscovery.unregisterSession()
        volumeConsent.revokeConsent()
        votingManager.reset()
        relayTopology.clear()
        sessionSnapshot = null
        isCoordinator = false
        isRelayActive = false
        connectionStatusText = "Idle"
        if (serviceActive) {
            stopForegroundService()
        }
        emitStateToUi()
    }

    fun startDiscovery() {
        nsdDiscovery.startDiscovery()
        emitStateToUi()
    }

    fun stopDiscovery() {
        nsdDiscovery.stopDiscovery()
    }

    // --- Track Selection & Queue Management ---

    fun scanDeviceAudioLibrary(): JSONArray {
        val results = JSONArray()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DISPLAY_NAME
        )
        val selection = "${MediaStore.Audio.Media.SIZE} > 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        runCatching {
            appContext.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)

                val supportedExt = setOf("mp3", "aac", "m4a", "wav", "flac", "ogg", "opus")
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = cursor.getString(nameCol) ?: ""
                    val mime = cursor.getString(mimeCol) ?: ""
                    val ext = displayName.substringAfterLast('.', "").lowercase()
                    if (!mime.startsWith("audio/") && ext !in supportedExt) continue

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
                        ?: displayName.substringBeforeLast('.')
                        .ifBlank { "Audio $id" }
                    val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                        ?: "Local Audio"
                    val durationMs = cursor.getLong(durCol).coerceAtLeast(0L)
                    val sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L)

                    results.put(JSONObject().apply {
                        put("uri", contentUri.toString())
                        put("title", title)
                        put("artist", artist)
                        put("durationMs", durationMs)
                        put("sizeBytes", sizeBytes)
                        put("mimeType", mime.ifBlank { "audio/mpeg" })
                        put("displayName", displayName)
                    })
                }
            }
        }.onFailure { err ->
            addEventLog("MediaStore scan error: ${err.message}")
        }
        return results
    }

    fun addLocalAudioUris(uris: List<Uri>): JSONObject {
        val snap = sessionSnapshot ?: return JSONObject().put("error", "No active session")
        val myRole = myRole()
        if (!RoleManager.canSuggestTrack(myRole, snap.policy)) {
            return JSONObject().put("error", "Your role ($myRole) cannot add tracks")
        }

        val warnings = JSONArray()
        scope.launch {
            val total = uris.size
            var imported = 0
            for (uri in uris) {
                runCatching {
                    val displayName = queryDisplayName(uri) ?: "track.mp3"
                    val meta = AudioDecoder.extractMetadata(appContext, uri, displayName)
                    val (sha, file) = cacheManager.ingestContentUri(uri)
                    val trackId = UUID.randomUUID().toString()
                    meta.artworkBytes?.let { art ->
                        artworkCache[trackId] = Base64.encodeToString(art, Base64.NO_WRAP)
                    }
                    val track = TrackInfo(
                        trackId = trackId,
                        sha256 = sha,
                        title = meta.title,
                        artist = meta.artist,
                        durationMs = meta.durationMs,
                        sizeBytes = file.length(),
                        mimeType = meta.mimeType,
                        addedByDeviceId = deviceId,
                        sourceHostUrl = "http://$currentHostIp:$currentHttpPort/tracks/$sha",
                        hasArtwork = meta.artworkBytes != null
                    )
                    if (track.isLargeFile) {
                        warnings.put("${track.title} is ${track.sizeBytes / (1024 * 1024)} MB (>50 MB)")
                        addEventLog("Large file warning: ${track.title} (${track.sizeBytes / (1024 * 1024)} MB)")
                        lastNotificationText = "Warning: '${track.title}' exceeds 50 MB and may take longer on slower Wi-Fi."
                    }

                    imported++
                    val shouldBroadcastNow = (imported <= 2 || imported % 10 == 0 || imported == total)
                    if (isCoordinator) {
                        coordinatorAddTrack(track, broadcastNow = shouldBroadcastNow)
                    } else {
                        // Upload DJ/participant track to coordinator first, then propose addition.
                        val uploadUrl = "http://$currentHostIp:$currentHttpPort/tracks/upload"
                        val ok = cacheManager.uploadTrackToCoordinator(
                            file, sha, uploadUrl, activeSessionToken, networkHelper.buildBoundOkHttpClient()
                        )
                        if (ok) {
                            wsClient?.sendJson(JSONObject().apply {
                                put("type", "ADD_TRACK_REQ")
                                put("senderDeviceId", deviceId)
                                put("track", track.toJson())
                            })
                        } else {
                            addEventLog("Failed to upload ${track.title} to coordinator")
                        }
                    }
                    if (imported >= 2) {
                        delay(25L)
                    }
                }.onFailure { err ->
                    addEventLog("Failed to import track: ${err.message}")
                }
            }
            if (isCoordinator && imported > 0) {
                broadcastSnapshot()
            }
        }
        return JSONObject().put("queuedCount", uris.size).put("warnings", warnings)
    }

    private fun coordinatorAddTrack(track: TrackInfo, broadcastNow: Boolean = true) {
        val snap = sessionSnapshot ?: return
        val updatedQueue = snap.queue + track
        val updated = snap.copy(
            sequenceNumber = snap.sequenceNumber + 1,
            queue = updatedQueue
        )
        sessionSnapshot = updated
        if (broadcastNow) {
            broadcastSnapshot()
        }

        // Auto-start if nothing is currently selected
        if (updated.currentTrackId == null) {
            selectTrack(track.trackId)
        } else if (broadcastNow) {
            prefetchNextTrack(updated)
        }
    }

    // --- Playback Controls (Authoritative Scheduled Host-Time Commands) ---

    fun selectTrack(trackId: String) {
        sendControlAction("SELECT_TRACK", trackId = trackId, positionMs = 0L, state = PlaybackState.PLAYING)
    }

    fun togglePlayPause() {
        val snap = sessionSnapshot ?: return
        if (snap.playbackState == PlaybackState.PLAYING) {
            val pos = computeCurrentHostTrackPositionMs(snap)
            sendControlAction("PAUSE", trackId = snap.currentTrackId, positionMs = pos, state = PlaybackState.PAUSED)
        } else {
            val targetId = snap.currentTrackId ?: snap.queue.firstOrNull()?.trackId ?: return
            sendControlAction("PLAY", trackId = targetId, positionMs = snap.anchorTrackPositionMs, state = PlaybackState.PLAYING)
        }
    }

    fun togglePlayPauseFromNotification() = togglePlayPause()
    fun nextTrackFromNotification() = nextTrack()
    fun previousTrackFromNotification() = previousTrack()

    fun nextTrack() {
        val snap = sessionSnapshot ?: return
        if (snap.queue.isEmpty()) return
        val idx = snap.queue.indexOfFirst { it.trackId == snap.currentTrackId }
        val nextIdx = if (snap.shuffle && snap.queue.size > 1) {
            val candidates = snap.queue.indices.filter { it != idx }
            candidates.random()
        } else if (idx >= 0 && idx + 1 < snap.queue.size) {
            idx + 1
        } else if (snap.repeatMode == RepeatMode.ALL) {
            0
        } else {
            return
        }
        selectTrack(snap.queue[nextIdx].trackId)
    }

    fun previousTrack() {
        val snap = sessionSnapshot ?: return
        if (snap.queue.isEmpty()) return
        val pos = computeCurrentHostTrackPositionMs(snap)
        if (pos > 3000L && snap.currentTrackId != null) {
            seekTo(0L)
            return
        }
        val idx = snap.queue.indexOfFirst { it.trackId == snap.currentTrackId }
        val prevIdx = if (idx > 0) idx - 1 else if (snap.repeatMode == RepeatMode.ALL) snap.queue.lastIndex else 0
        selectTrack(snap.queue[prevIdx].trackId)
    }

    fun seekTo(positionMs: Long) {
        val snap = sessionSnapshot ?: return
        val trackId = snap.currentTrackId ?: return
        sendControlAction("SEEK", trackId = trackId, positionMs = positionMs.coerceAtLeast(0L), state = snap.playbackState)
    }

    fun setShuffle(enabled: Boolean) {
        val snap = sessionSnapshot ?: return
        sendControlAction(
            "SET_MODE",
            trackId = snap.currentTrackId,
            positionMs = computeCurrentHostTrackPositionMs(snap),
            state = snap.playbackState,
            shuffleOverride = enabled
        )
    }

    fun cycleRepeatMode() {
        val snap = sessionSnapshot ?: return
        val next = when (snap.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        sendControlAction(
            "SET_MODE",
            trackId = snap.currentTrackId,
            positionMs = computeCurrentHostTrackPositionMs(snap),
            state = snap.playbackState,
            repeatOverride = next
        )
    }

    fun reorderQueue(oldIndex: Int, newIndex: Int) {
        val snap = sessionSnapshot ?: return
        if (!RoleManager.canReorderQueue(myRole(), snap.policy)) return
        if (isCoordinator) {
            applyQueueReorder(oldIndex, newIndex)
        } else {
            wsClient?.sendJson(JSONObject().apply {
                put("type", "REORDER_QUEUE_REQ")
                put("senderDeviceId", deviceId)
                put("oldIndex", oldIndex)
                put("newIndex", newIndex)
            })
        }
    }

    private fun applyQueueReorder(oldIndex: Int, newIndex: Int) {
        val snap = sessionSnapshot ?: return
        if (oldIndex !in snap.queue.indices || newIndex !in snap.queue.indices) return
        val mutable = snap.queue.toMutableList()
        val item = mutable.removeAt(oldIndex)
        mutable.add(newIndex, item)
        sessionSnapshot = snap.copy(sequenceNumber = snap.sequenceNumber + 1, queue = mutable)
        broadcastSnapshot()
    }

    private fun sendControlAction(
        commandType: String,
        trackId: String?,
        positionMs: Long,
        state: PlaybackState,
        shuffleOverride: Boolean? = null,
        repeatOverride: RepeatMode? = null
    ) {
        val snap = sessionSnapshot ?: return
        if (!RoleManager.canControlPlayback(myRole())) {
            lastNotificationText = "Only Host, Co-Host, or DJ can control playback."
            emitStateToUi()
            return
        }

        if (isCoordinator) {
            val hostNow = currentHostTimeNanos()
            val track = snap.queue.firstOrNull { it.trackId == trackId }
            val countdownMs = when {
                state != PlaybackState.PLAYING -> 80L
                track != null && cacheManager.getCachedFile(track.sha256) != null -> 500L
                else -> 1_200L
            }
            val scheduledStart = hostNow + countdownMs * 1_000_000L
            val env = PlaybackCommandEnvelope(
                sessionId = snap.sessionId,
                sessionEpoch = snap.sessionEpoch,
                sequenceNumber = snap.sequenceNumber + 1L,
                senderDeviceId = deviceId,
                commandType = commandType,
                trackId = trackId,
                scheduledHostTimeNanos = scheduledStart,
                trackPositionMs = positionMs,
                playbackState = state,
                shuffle = shuffleOverride ?: snap.shuffle,
                repeatMode = repeatOverride ?: snap.repeatMode
            )
            coordinatorCommitAndBroadcastCommand(env)
        } else {
            val req = JSONObject().apply {
                put("type", "CONTROL_REQ")
                put("senderDeviceId", deviceId)
                put("commandType", commandType)
                put("trackId", trackId)
                put("trackPositionMs", positionMs)
                put("playbackState", state.name)
                shuffleOverride?.let { put("shuffle", it) }
                repeatOverride?.let { put("repeatMode", it.name) }
            }
            wsClient?.sendJson(req)
        }
    }

    private fun coordinatorCommitAndBroadcastCommand(env: PlaybackCommandEnvelope) {
        val snap = sessionSnapshot ?: return
        if (commandFence.validateAndAdvance(env) is CommandFence.ValidationResult.Rejected) {
            return
        }

        val nextTrackId = computeNextTrackId(snap.queue, env.trackId, env.shuffle, env.repeatMode)
        val updated = snap.copy(
            sequenceNumber = env.sequenceNumber,
            currentTrackId = env.trackId,
            nextTrackId = nextTrackId,
            playbackState = env.playbackState,
            anchorHostTimeNanos = env.scheduledHostTimeNanos,
            anchorTrackPositionMs = env.trackPositionMs,
            shuffle = env.shuffle,
            repeatMode = env.repeatMode
        )
        sessionSnapshot = updated

        val msg = JSONObject().apply {
            put("type", "PLAYBACK_CMD")
            put("command", env.toJson())
            put("nextTrackId", nextTrackId)
        }
        wsServer?.broadcastJson(msg)
        applyPlaybackCommandLocally(updated, env)
        prefetchNextTrack(updated)
        emitStateToUi()
    }

    private fun applyPlaybackCommandLocally(snap: SessionStateSnapshot, env: PlaybackCommandEnvelope) {
        val activeHashes = listOfNotNull(env.trackId, snap.nextTrackId)
            .mapNotNull { id -> snap.queue.firstOrNull { it.trackId == id }?.sha256 }
            .toSet()
        cacheManager.cancelAllExcept(activeHashes)

        if (env.playbackState == PlaybackState.PAUSED || env.playbackState == PlaybackState.STOPPED) {
            audioPlayer.pause(env.trackPositionMs)
            return
        }

        val track = snap.queue.firstOrNull { it.trackId == env.trackId } ?: return
        val cached = cacheManager.getCachedFile(track.sha256)
        if (cached != null) {
            audioPlayer.playAtHostTime(
                trackId = track.trackId,
                file = cached,
                durationMs = track.durationMs,
                scheduledHostStartNanos = env.scheduledHostTimeNanos,
                startPositionMs = env.trackPositionMs
            )
        } else {
            val url = track.sourceHostUrl ?: "http://$currentHostIp:$currentHttpPort/tracks/${track.sha256}"
            cacheManager.downloadTrackAsync(
                sha256 = track.sha256,
                url = url,
                sessionToken = activeSessionToken,
                expectedBytes = track.sizeBytes,
                httpClient = networkHelper.buildBoundOkHttpClient(),
                onReady = { file ->
                    // Ensure this command is still the active track when download finishes (late-ready join!)
                    val latest = sessionSnapshot
                    if (latest?.currentTrackId == track.trackId && latest.playbackState == PlaybackState.PLAYING) {
                        audioPlayer.playAtHostTime(
                            trackId = track.trackId,
                            file = file,
                            durationMs = track.durationMs,
                            scheduledHostStartNanos = latest.anchorHostTimeNanos,
                            startPositionMs = latest.anchorTrackPositionMs
                        )
                    }
                },
                onError = { err ->
                    addEventLog("Track download failed: $err")
                }
            )
        }
    }

    private fun prefetchNextTrack(snap: SessionStateSnapshot) {
        val nextId = snap.nextTrackId ?: computeNextTrackId(snap.queue, snap.currentTrackId, snap.shuffle, snap.repeatMode)
        val nextTrack = snap.queue.firstOrNull { it.trackId == nextId } ?: return
        if (cacheManager.getCachedFile(nextTrack.sha256) != null) return
        val url = nextTrack.sourceHostUrl ?: "http://$currentHostIp:$currentHttpPort/tracks/${nextTrack.sha256}"
        cacheManager.downloadTrackAsync(
            sha256 = nextTrack.sha256,
            url = url,
            sessionToken = activeSessionToken,
            expectedBytes = nextTrack.sizeBytes,
            httpClient = networkHelper.buildBoundOkHttpClient(),
            onReady = { addEventLog("Prefetched '${nextTrack.title}'") },
            onError = {}
        )
    }

    private fun handleLocalTrackCompleted(completedTrackId: String) {
        val snap = sessionSnapshot ?: return
        if (snap.currentTrackId != completedTrackId || snap.playbackState != PlaybackState.PLAYING) return
        if (!isCoordinator) return

        when (snap.repeatMode) {
            RepeatMode.ONE -> {
                selectTrack(completedTrackId)
            }
            else -> {
                val idx = snap.queue.indexOfFirst { it.trackId == completedTrackId }
                val nextTrack = when {
                    snap.shuffle && snap.queue.size > 1 -> snap.queue.filter { it.trackId != completedTrackId }.random()
                    idx >= 0 && idx + 1 < snap.queue.size -> snap.queue[idx + 1]
                    snap.repeatMode == RepeatMode.ALL && snap.queue.isNotEmpty() -> snap.queue.first()
                    else -> null
                }
                if (nextTrack != null) {
                    selectTrack(nextTrack.trackId)
                } else {
                    sendControlAction("STOP", trackId = completedTrackId, positionMs = 0L, state = PlaybackState.STOPPED)
                }
            }
        }
    }

    // --- Host Requests, Majority Voting, Roles, and Handoff ---

    fun requestBecomeHost() {
        val snap = sessionSnapshot ?: return
        if (!snap.policy.allowHostVoting) {
            lastNotificationText = "Host requests are disabled in ${snap.policy.mode.name} mode."
            emitStateToUi()
            return
        }
        if (isCoordinator) {
            handleHostRequestOnCoordinator(deviceId, deviceName)
        } else {
            wsClient?.sendJson(JSONObject().apply {
                put("type", "HOST_REQUEST")
                put("deviceId", deviceId)
                put("deviceName", deviceName)
            })
        }
    }

    fun castHostVote(accept: Boolean) {
        if (isCoordinator) {
            handleVoteCastOnCoordinator(deviceId, accept)
        } else {
            wsClient?.sendJson(JSONObject().apply {
                put("type", "HOST_VOTE")
                put("voterDeviceId", deviceId)
                put("accept", accept)
            })
        }
        clearVoteNotification()
    }

    fun assignRole(targetDeviceId: String, newRole: Role) {
        val snap = sessionSnapshot ?: return
        if (!RoleManager.canAssignRole(myRole(), newRole)) return
        if (isCoordinator) {
            applyRoleChangeOnCoordinator(targetDeviceId, newRole)
        } else {
            wsClient?.sendJson(JSONObject().apply {
                put("type", "ASSIGN_ROLE_REQ")
                put("senderDeviceId", deviceId)
                put("targetDeviceId", targetDeviceId)
                put("newRole", newRole.name)
            })
        }
    }

    fun kickDevice(targetDeviceId: String) {
        val snap = sessionSnapshot ?: return
        val target = snap.participants.firstOrNull { it.deviceId == targetDeviceId } ?: return
        if (!RoleManager.canRemoveDevice(myRole(), target.role)) return
        if (isCoordinator) {
            wsServer?.kickDevice(targetDeviceId)
            removeParticipantOnCoordinator(targetDeviceId)
        } else {
            wsClient?.sendJson(JSONObject().apply {
                put("type", "KICK_REQ")
                put("senderDeviceId", deviceId)
                put("targetDeviceId", targetDeviceId)
            })
        }
    }

    private fun handleHostRequestOnCoordinator(requesterId: String, requesterName: String) {
        val snap = sessionSnapshot ?: return
        val res = votingManager.requestHost(
            requesterDeviceId = requesterId,
            requesterName = requesterName,
            connectedParticipants = snap.participants,
            currentPrimaryHostId = snap.primaryHostDeviceId,
            nowMs = System.currentTimeMillis()
        )
        when (res) {
            is HostVotingManager.RequestResult.Started -> {
                broadcastVoteState(res.vote)
            }
            is HostVotingManager.RequestResult.Queued -> {
                lastNotificationText = "$requesterName queued for host vote (#${res.position})"
                emitStateToUi()
            }
            is HostVotingManager.RequestResult.Denied -> {
                val msg = JSONObject().apply {
                    put("type", "INFO_NOTICE")
                    put("message", res.reason)
                }
                if (requesterId == deviceId) {
                    lastNotificationText = res.reason
                } else {
                    wsServer?.sendToDevice(requesterId, msg)
                }
                emitStateToUi()
            }
        }
    }

    private fun handleVoteCastOnCoordinator(voterId: String, accept: Boolean) {
        val snap = sessionSnapshot ?: return
        when (val result = votingManager.castVote(voterId, accept, snap.participants, System.currentTimeMillis())) {
            is HostVotingManager.CastResult.Recorded -> broadcastVoteState(result.vote)
            is HostVotingManager.CastResult.Completed -> handleVoteOutcome(result.outcome, result.nextVote)
            is HostVotingManager.CastResult.Ignored -> {}
        }
    }

    private fun handleVoteOutcome(outcome: VoteOutcome, nextVote: ActiveHostVote?) {
        val snap = sessionSnapshot ?: return
        clearVoteNotification()
        when (outcome) {
            is VoteOutcome.Approved -> {
                val oldPrimary = snap.primaryHostDeviceId
                val updatedParticipants = snap.participants.map { p ->
                    when (p.deviceId) {
                        outcome.requesterDeviceId -> p.copy(role = Role.PRIMARY_HOST)
                        oldPrimary -> if (p.role == Role.PRIMARY_HOST && snap.policy.demotePreviousHostToCoHost) {
                            p.copy(role = Role.CO_HOST)
                        } else p
                        else -> p
                    }
                }
                // Preserve existing playback timeline & clock authority!
                val updated = snap.copy(
                    sequenceNumber = snap.sequenceNumber + 1,
                    primaryHostDeviceId = outcome.requesterDeviceId,
                    participants = updatedParticipants
                )
                sessionSnapshot = updated
                volumeConsent.onHostChanged(outcome.requesterDeviceId)
                lastNotificationText = "${outcome.requesterName} is now Host (${outcome.reason})"
                addEventLog(lastNotificationText!!)
                wsServer?.broadcastJson(JSONObject().apply {
                    put("type", "VOTE_OUTCOME")
                    put("approved", true)
                    put("message", lastNotificationText)
                })
                broadcastSnapshot()
            }
            is VoteOutcome.Rejected -> {
                lastNotificationText = "Host request by ${outcome.requesterName} rejected (${outcome.reason})"
                addEventLog(lastNotificationText!!)
                wsServer?.broadcastJson(JSONObject().apply {
                    put("type", "VOTE_OUTCOME")
                    put("approved", false)
                    put("message", lastNotificationText)
                })
            }
        }
        if (nextVote != null) {
            broadcastVoteState(nextVote)
        }
        emitStateToUi()
    }

    private fun broadcastVoteState(vote: ActiveHostVote) {
        val json = JSONObject().apply {
            put("type", "VOTE_STATE")
            put("requestId", vote.requestId)
            put("requesterDeviceId", vote.requesterDeviceId)
            put("requesterName", vote.requesterName)
            put("acceptCount", vote.acceptCount)
            put("rejectCount", vote.rejectCount)
            put("totalEligible", vote.totalEligible)
            put("expiresAtMs", vote.expiresAtMs)
            put("eligibleVoterIds", JSONArray(vote.eligibleVoterIds.toList()))
        }
        wsServer?.broadcastJson(json)
        if (deviceId in vote.eligibleVoterIds && !vote.votes.containsKey(deviceId)) {
            showVoteNotification(
                vote.requesterName,
                "${vote.acceptCount} of ${vote.totalEligible} participants accepted"
            )
        }
        emitStateToUi()
    }

    private fun applyRoleChangeOnCoordinator(targetDeviceId: String, newRole: Role) {
        val snap = sessionSnapshot ?: return
        var newPrimary = snap.primaryHostDeviceId
        val updatedParticipants = snap.participants.map { p ->
            if (p.deviceId == targetDeviceId) {
                if (newRole == Role.PRIMARY_HOST) newPrimary = targetDeviceId
                p.copy(role = newRole)
            } else if (newRole == Role.PRIMARY_HOST && p.deviceId == snap.primaryHostDeviceId && p.role == Role.PRIMARY_HOST) {
                if (snap.policy.demotePreviousHostToCoHost) p.copy(role = Role.CO_HOST) else p
            } else {
                p
            }
        }
        sessionSnapshot = snap.copy(
            sequenceNumber = snap.sequenceNumber + 1,
            primaryHostDeviceId = newPrimary,
            participants = updatedParticipants
        )
        if (newPrimary != snap.primaryHostDeviceId) {
            volumeConsent.onHostChanged(newPrimary)
        }
        broadcastSnapshot()
    }

    // --- Consent-Based Remote Volume Control ---

    fun setLocalVolumeConsent(mode: VolumeConsentMode, maxPermittedVolume: Float, controllerDeviceId: String?) {
        val snap = sessionSnapshot ?: return
        val targetController = controllerDeviceId ?: snap.primaryHostDeviceId
        volumeConsent.setConsent(snap.sessionId, targetController, mode, maxPermittedVolume)

        val notify = JSONObject().apply {
            put("type", "VOLUME_CONSENT_UPDATE")
            put("deviceId", deviceId)
            put("mode", mode.name)
            put("maxPermittedVolume", maxPermittedVolume.coerceIn(0f, 1f).toDouble())
        }
        if (isCoordinator) {
            updateParticipantVolumeConsentOnCoordinator(deviceId, mode, maxPermittedVolume)
        } else {
            wsClient?.sendJson(notify)
        }
        emitStateToUi()
    }

    fun takeBackVolumeControl() {
        volumeConsent.onLocalVolumeOverride()
        volumeConsent.revokeConsent()
        val snap = sessionSnapshot
        if (snap != null) {
            if (isCoordinator) {
                updateParticipantVolumeConsentOnCoordinator(deviceId, VolumeConsentMode.NONE, 1.0f)
            } else {
                wsClient?.sendJson(JSONObject().apply {
                    put("type", "VOLUME_CONSENT_UPDATE")
                    put("deviceId", deviceId)
                    put("mode", VolumeConsentMode.NONE.name)
                    put("maxPermittedVolume", 1.0)
                })
            }
        }
        emitStateToUi()
    }

    fun setLocalOutputVolume(volume: Float) {
        volumeConsent.onLocalVolumeOverride()
        audioPlayer.setLocalVolume(volume, rampMs = 0L)
        emitStateToUi()
    }

    fun sendRemoteVolumeCommand(targetDeviceId: String, targetVolume: Float) {
        val snap = sessionSnapshot ?: return
        if (!RoleManager.canControlPlayback(myRole())) return
        val cmd = JSONObject().apply {
            put("type", "REMOTE_VOLUME_CMD")
            put("sessionId", snap.sessionId)
            put("senderDeviceId", deviceId)
            put("targetDeviceId", targetDeviceId)
            put("volume", targetVolume.coerceIn(0f, 1f).toDouble())
        }
        if (isCoordinator) {
            if (targetDeviceId == deviceId) {
                applyIncomingRemoteVolume(cmd)
            } else {
                wsServer?.sendToDevice(targetDeviceId, cmd)
            }
        } else {
            wsClient?.sendJson(cmd)
        }
    }

    private fun applyIncomingRemoteVolume(json: JSONObject) {
        val sessionId = json.optString("sessionId")
        val senderId = json.optString("senderDeviceId")
        val requested = json.optDouble("volume", 1.0).toFloat()
        when (val decision = volumeConsent.evaluateRemoteVolumeCommand(
            sessionId = sessionId,
            senderDeviceId = senderId,
            requestedVolume = requested,
            currentLocalAppVolume = audioPlayer.localAppVolume
        )) {
            is RemoteVolumeDecision.Apply -> {
                audioPlayer.setLocalVolume(decision.clampedVolume, rampMs = 300L)
                emitStateToUi()
            }
            is RemoteVolumeDecision.Rejected -> {
                addEventLog("Rejected unauthorized remote volume from $senderId: ${decision.reason}")
            }
        }
    }

    // --- Calibration & Click Track ---

    fun setLocalCalibrationOffset(offsetMs: Int) {
        val updated = outputMonitor.updateLocalCalibration(offsetMs)
        audioPlayer.calibrationOffsetMs = updated.calibrationMs
        emitStateToUi()
    }

    fun setClickTrackEnabled(enabled: Boolean) {
        if (enabled) audioPlayer.startClickTrack() else audioPlayer.stopClickTrack()
    }

    // --- Relay Mode ---

    fun enableRelayChildServerIfSupported(): Boolean {
        val snap = sessionSnapshot ?: return false
        if (isCoordinator) return true
        if (!snap.policy.relayEnabled) return false
        val canRelay = networkHelper.isSimultaneousStaApSupported() || networkHelper.isWifiDirectSupported()
        if (!canRelay) return false

        val httpPort = httpServer.start(8776, activeSessionToken)
        val wsPort = findOpenWsPort(8775)
        startWsServer(wsPort)
        isRelayActive = true
        addEventLog("Relay mode active on ports WS:$wsPort HTTP:$httpPort")
        emitStateToUi()
        return true
    }

    // --- Audio Focus / Service Helpers ---

    fun isLocallyPlaying(): Boolean = audioPlayer.isPlaying

    fun onAudioFocusLost(permanent: Boolean) {
        if (audioPlayer.isPlaying) {
            audioPlayer.pause(audioPlayer.measureActualTrackPositionMs())
        }
        if (permanent) {
            addEventLog("Audio focus lost permanently")
        }
    }

    fun onAudioFocusDuck(duck: Boolean) {
        val target = if (duck) (audioPlayer.localAppVolume * 0.25f) else audioPlayer.localAppVolume
        audioPlayer.setLocalVolume(if (duck) target else 1.0f, rampMs = 150L)
    }

    fun onAudioFocusRegained() {
        val snap = sessionSnapshot ?: return
        if (snap.playbackState == PlaybackState.PLAYING && snap.currentTrackId != null) {
            val track = snap.queue.firstOrNull { it.trackId == snap.currentTrackId } ?: return
            val cached = cacheManager.getCachedFile(track.sha256) ?: return
            audioPlayer.playAtHostTime(
                trackId = track.trackId,
                file = cached,
                durationMs = track.durationMs,
                scheduledHostStartNanos = snap.anchorHostTimeNanos,
                startPositionMs = snap.anchorTrackPositionMs
            )
        }
    }

    // --- WebSocket Server Handling (Coordinator or Relay) ---

    private fun startWsServer(port: Int) {
        wsServer = SessionWebSocketServer(
            port = port,
            clockProvider = clockProvider,
            clockTimeProvider = {
                if (isCoordinator) clockProvider.elapsedRealtimeNanos()
                else clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
            },
            onClientMessage = { devId, socket, json ->
                if (isCoordinator) {
                    handleServerIncomingMessage(devId, socket, json)
                } else if (isRelayActive) {
                    // Relay node forwards control/requests upstream to Coordinator
                    if (json.optString("type") == "AUTH_JOIN") {
                        val joinId = json.optString("deviceId")
                        wsServer?.registerAuthenticatedDevice(joinId, socket)
                    }
                    wsClient?.sendJson(json)
                }
            },
            onClientDisconnected = { devId ->
                if (devId != null && isCoordinator) {
                    handleParticipantDisconnectedOnCoordinator(devId)
                }
            }
        ).also { it.start() }
    }

    private fun handleServerIncomingMessage(
        senderId: String?,
        socket: SessionWebSocketServer.ClientConnection,
        json: JSONObject
    ) {
        val snap = sessionSnapshot ?: return
        when (val type = json.optString("type")) {
            "AUTH_JOIN" -> {
                val devId = json.optString("deviceId").takeIf { it.isNotBlank() } ?: return
                val devName = json.optString("deviceName", "Phone").take(32)
                val pin = json.optString("pin", "")
                val token = json.optString("token", "")
                val openJoin = json.optBoolean("openJoin", false)
                val openAllowed = !snap.policy.requirePinForNearby && openJoin
                if (!openAllowed && pin != snap.sessionPin && token != activeSessionToken) {
                    socket.send(JSONObject().put("type", "AUTH_ERROR").put("message", "Invalid PIN or session token").toString())
                    socket.close(4003, "Invalid auth")
                    return
                }
                wsServer?.registerAuthenticatedDevice(devId, socket)
                val participant = ParticipantInfo(
                    deviceId = devId,
                    deviceName = devName,
                    role = Role.LISTENER,
                    connected = true,
                    relayCapable = json.optBoolean("relayCapable", false),
                    outputRoute = json.optString("outputRoute", "Speaker")
                )
                relayTopology.attachDevice(
                    deviceId = devId,
                    deviceName = devName,
                    preferredParentId = deviceId,
                    relayCapable = participant.relayCapable,
                    endpointUrl = null,
                    linkUncertaintyMs = 3.0
                )
                val updatedParts = relayTopology.applyToParticipants(
                    snap.participants.filterNot { it.deviceId == devId } + participant
                )
                sessionSnapshot = snap.copy(
                    sequenceNumber = snap.sequenceNumber + 1,
                    participants = updatedParts
                )
                socket.send(JSONObject().apply {
                    put("type", "AUTH_OK")
                    put("sessionToken", activeSessionToken)
                    put("httpPort", currentHttpPort)
                    put("snapshot", sessionSnapshot!!.toJson())
                }.toString())
                addEventLog("$devName joined the session")
                broadcastSnapshot()
            }

            "CONTROL_REQ" -> {
                val devId = senderId ?: return
                val p = snap.participants.firstOrNull { it.deviceId == devId } ?: return
                if (!RoleManager.canControlPlayback(p.role)) {
                    wsServer?.sendToDevice(devId, JSONObject().put("type", "INFO_NOTICE").put("message", "Permission denied for role ${p.role}"))
                    return
                }
                val cmdType = json.optString("commandType")
                val trackId = json.optString("trackId", "").takeIf { it.isNotEmpty() }
                val posMs = json.optLong("trackPositionMs", 0L)
                val state = PlaybackState.fromString(json.optString("playbackState"))
                val shuffle = if (json.has("shuffle")) json.optBoolean("shuffle") else snap.shuffle
                val repeat = if (json.has("repeatMode")) RepeatMode.fromString(json.optString("repeatMode")) else snap.repeatMode

                val track = snap.queue.firstOrNull { it.trackId == trackId }
                val countdownMs = if (track != null && cacheManager.getCachedFile(track.sha256) != null) 500L else 1200L
                val env = PlaybackCommandEnvelope(
                    sessionId = snap.sessionId,
                    sessionEpoch = snap.sessionEpoch,
                    sequenceNumber = snap.sequenceNumber + 1L,
                    senderDeviceId = devId,
                    commandType = cmdType,
                    trackId = trackId,
                    scheduledHostTimeNanos = currentHostTimeNanos() + countdownMs * 1_000_000L,
                    trackPositionMs = posMs,
                    playbackState = state,
                    shuffle = shuffle,
                    repeatMode = repeat
                )
                coordinatorCommitAndBroadcastCommand(env)
            }

            "ADD_TRACK_REQ" -> {
                val devId = senderId ?: return
                val p = snap.participants.firstOrNull { it.deviceId == devId } ?: return
                if (!RoleManager.canSuggestTrack(p.role, snap.policy)) return
                val trackJson = json.optJSONObject("track") ?: return
                val track = TrackInfo.fromJson(trackJson).copy(
                    sourceHostUrl = "http://$currentHostIp:$currentHttpPort/tracks/${trackJson.optString("sha256")}"
                )
                coordinatorAddTrack(track)
            }

            "REORDER_QUEUE_REQ" -> {
                val devId = senderId ?: return
                val p = snap.participants.firstOrNull { it.deviceId == devId } ?: return
                if (!RoleManager.canReorderQueue(p.role, snap.policy)) return
                applyQueueReorder(json.optInt("oldIndex", -1), json.optInt("newIndex", -1))
            }

            "HOST_REQUEST" -> {
                val devId = senderId ?: return
                if (!snap.policy.allowHostVoting) return
                handleHostRequestOnCoordinator(devId, json.optString("deviceName", "Participant"))
            }

            "HOST_VOTE" -> {
                val devId = senderId ?: return
                handleVoteCastOnCoordinator(devId, json.optBoolean("accept", false))
            }

            "ASSIGN_ROLE_REQ" -> {
                val devId = senderId ?: return
                val actor = snap.participants.firstOrNull { it.deviceId == devId } ?: return
                val targetId = json.optString("targetDeviceId")
                val newRole = Role.fromString(json.optString("newRole"))
                if (RoleManager.canAssignRole(actor.role, newRole)) {
                    applyRoleChangeOnCoordinator(targetId, newRole)
                }
            }

            "KICK_REQ" -> {
                val devId = senderId ?: return
                val actor = snap.participants.firstOrNull { it.deviceId == devId } ?: return
                val targetId = json.optString("targetDeviceId")
                val target = snap.participants.firstOrNull { it.deviceId == targetId } ?: return
                if (RoleManager.canRemoveDevice(actor.role, target.role)) {
                    wsServer?.kickDevice(targetId)
                    removeParticipantOnCoordinator(targetId)
                }
            }

            "VOLUME_CONSENT_UPDATE" -> {
                val devId = senderId ?: return
                val mode = VolumeConsentMode.fromString(json.optString("mode"))
                val maxVol = json.optDouble("maxPermittedVolume", 1.0).toFloat()
                updateParticipantVolumeConsentOnCoordinator(devId, mode, maxVol)
            }

            "REMOTE_VOLUME_CMD" -> {
                val devId = senderId ?: return
                val actor = snap.participants.firstOrNull { it.deviceId == devId } ?: return
                if (!RoleManager.canControlPlayback(actor.role)) return
                val targetId = json.optString("targetDeviceId")
                if (targetId == deviceId) {
                    applyIncomingRemoteVolume(json)
                } else {
                    wsServer?.sendToDevice(targetId, json)
                }
            }

            "TELEMETRY_REPORT" -> {
                val devId = senderId ?: return
                val rtt = json.optDouble("rttMs", 0.0)
                val offset = json.optDouble("clockOffsetMs", 0.0)
                val drift = json.optDouble("driftMs", 0.0)
                val unc = json.optDouble("uncertaintyMs", 0.0)
                val route = json.optString("outputRoute", "Speaker")
                val updated = snap.participants.map {
                    if (it.deviceId == devId) it.copy(
                        rttMs = rtt,
                        clockOffsetMs = offset,
                        driftMs = drift,
                        uncertaintyMs = unc,
                        outputRoute = route
                    ) else it
                }
                sessionSnapshot = snap.copy(participants = updated)
                emitStateToUi()
            }
        }
    }

    private fun handleParticipantDisconnectedOnCoordinator(devId: String) {
        val snap = sessionSnapshot ?: return
        val departed = snap.participants.firstOrNull { it.deviceId == devId }
        val orphans = relayTopology.handleRelayDisconnect(devId)
        if (orphans.isNotEmpty()) {
            addEventLog("Relay $devId disconnected; reassigning ${orphans.size} children")
        }

        var updatedParts = snap.participants.map {
            if (it.deviceId == devId) it.copy(connected = false) else it
        }
        var newPrimaryHostId = snap.primaryHostDeviceId

        if (devId == snap.primaryHostDeviceId) {
            val elected = RoleManager.electReplacementHost(updatedParts, devId)
            if (elected != null) {
                newPrimaryHostId = elected.deviceId
                updatedParts = updatedParts.map {
                    if (it.deviceId == elected.deviceId) it.copy(role = Role.PRIMARY_HOST) else it
                }
                lastNotificationText = "Primary Host left — ${elected.deviceName} elected as new Host without interrupting audio"
                addEventLog(lastNotificationText!!)
                volumeConsent.onHostChanged(newPrimaryHostId)
            }
        }

        sessionSnapshot = snap.copy(
            primaryHostDeviceId = newPrimaryHostId,
            participants = relayTopology.applyToParticipants(updatedParts)
        )
        if (departed != null) {
            addEventLog("${departed.deviceName} disconnected")
        }
        broadcastSnapshot()
    }

    private fun removeParticipantOnCoordinator(targetId: String) {
        val snap = sessionSnapshot ?: return
        relayTopology.handleRelayDisconnect(targetId)
        sessionSnapshot = snap.copy(
            sequenceNumber = snap.sequenceNumber + 1,
            participants = snap.participants.filterNot { it.deviceId == targetId }
        )
        broadcastSnapshot()
    }

    private fun updateParticipantVolumeConsentOnCoordinator(
        devId: String,
        mode: VolumeConsentMode,
        maxVol: Float
    ) {
        val snap = sessionSnapshot ?: return
        sessionSnapshot = snap.copy(
            participants = snap.participants.map {
                if (it.deviceId == devId) it.copy(volumeConsentMode = mode, maxPermittedVolume = maxVol) else it
            }
        )
        broadcastSnapshot()
    }

    private fun broadcastSnapshot() {
        val snap = sessionSnapshot ?: return
        wsServer?.broadcastJson(JSONObject().apply {
            put("type", "SESSION_SNAPSHOT")
            put("snapshot", snap.toJson())
        })
        emitStateToUi()
    }

    // --- WebSocket Client Message Handling ---

    private fun handleClientIncomingMessage(json: JSONObject) {
        if (isRelayActive) {
            // Forward host broadcasts down to relay children
            val t = json.optString("type")
            if (t in setOf("PLAYBACK_CMD", "SESSION_SNAPSHOT", "VOTE_STATE", "VOTE_OUTCOME", "INFO_NOTICE")) {
                wsServer?.broadcastJson(json)
            }
        }

        when (val type = json.optString("type")) {
            "AUTH_OK" -> {
                activeSessionToken = json.optString("sessionToken", activeSessionToken)
                currentHttpPort = json.optInt("httpPort", currentHttpPort)
                val snapJson = json.optJSONObject("snapshot") ?: return
                val snap = SessionStateSnapshot.fromJson(snapJson)
                sessionSnapshot = snap
                commandFence = CommandFence(snap.sessionId).apply {
                    reset(snap.sessionEpoch, snap.sequenceNumber)
                }
                connectionStatusText = "Synchronizing clock..."
                runCatching {
                    nsdDiscovery.registerSession(
                        sessionId = snap.sessionId,
                        deviceIdSuffix = deviceId,
                        sessionName = snap.sessionName,
                        targetHostIp = currentHostIp,
                        wsPort = currentWsPort,
                        httpPort = currentHttpPort,
                        mode = snap.policy.mode.name,
                        deviceName = deviceName,
                        peerRole = "PEER",
                        openJoin = !snap.policy.requirePinForNearby
                    )
                }
                startPeriodicClockSync()
                syncTrackAndJoinLive(snap)
                emitStateToUi()
            }

            "AUTH_ERROR" -> {
                connectionStatusText = json.optString("message", "Authentication failed")
                leaveSession()
                lastNotificationText = connectionStatusText
                emitStateToUi()
            }

            "SYNC_PONG" -> {
                val t4 = clockProvider.elapsedRealtimeNanos()
                val seq = json.optInt("seq", -1)
                val t1 = pendingPingT1.remove(seq) ?: json.optLong("t1", 0L)
                val t2 = json.optLong("t2", 0L)
                val t3 = json.optLong("t3", 0L)
                if (t1 > 0 && t2 > 0 && t3 > 0) {
                    val est = clockSync.addSample(SyncSample(t1, t2, t3, t4))
                    if (est != null) {
                        connectionStatusText = "Synced (±${"%.1f".format(est.uncertaintyMs)} ms)"
                        sendClientTelemetry()
                        emitStateToUi()
                    }
                }
            }

            "SESSION_SNAPSHOT" -> {
                val snapJson = json.optJSONObject("snapshot") ?: return
                val prevHost = sessionSnapshot?.primaryHostDeviceId
                val snap = SessionStateSnapshot.fromJson(snapJson)
                sessionSnapshot = snap
                if (prevHost != null && prevHost != snap.primaryHostDeviceId) {
                    volumeConsent.onHostChanged(snap.primaryHostDeviceId)
                }
                prefetchNextTrack(snap)
                emitStateToUi()
            }

            "PLAYBACK_CMD" -> {
                val cmdJson = json.optJSONObject("command") ?: return
                val env = PlaybackCommandEnvelope.fromJson(cmdJson)
                if (commandFence.validateAndAdvance(env) is CommandFence.ValidationResult.Rejected) {
                    return
                }
                val snap = sessionSnapshot ?: return
                val nextId = json.optString("nextTrackId", "").takeIf { it.isNotEmpty() }
                val updated = snap.copy(
                    sessionEpoch = env.sessionEpoch,
                    sequenceNumber = env.sequenceNumber,
                    currentTrackId = env.trackId,
                    nextTrackId = nextId,
                    playbackState = env.playbackState,
                    anchorHostTimeNanos = env.scheduledHostTimeNanos,
                    anchorTrackPositionMs = env.trackPositionMs,
                    shuffle = env.shuffle,
                    repeatMode = env.repeatMode
                )
                sessionSnapshot = updated
                applyPlaybackCommandLocally(updated, env)
                prefetchNextTrack(updated)
                emitStateToUi()
            }

            "VOTE_STATE" -> {
                val reqName = json.optString("requesterName", "Participant")
                val acceptCount = json.optInt("acceptCount", 0)
                val total = json.optInt("totalEligible", 0)
                val eligibleArr = json.optJSONArray("eligibleVoterIds") ?: JSONArray()
                val eligible = buildSet {
                    for (i in 0 until eligibleArr.length()) add(eligibleArr.getString(i))
                }
                if (deviceId in eligible) {
                    showVoteNotification(reqName, "$acceptCount of $total participants accepted")
                }
                lastNotificationText = "$reqName wants to become Host ($acceptCount of $total accepted)"
                emitStateToUi(voteJson = json)
            }

            "VOTE_OUTCOME" -> {
                clearVoteNotification()
                lastNotificationText = json.optString("message", "")
                emitStateToUi()
            }

            "REMOTE_VOLUME_CMD" -> {
                if (json.optString("targetDeviceId") == deviceId) {
                    applyIncomingRemoteVolume(json)
                }
            }

            "INFO_NOTICE" -> {
                lastNotificationText = json.optString("message", "")
                emitStateToUi()
            }
        }
    }

    private fun syncTrackAndJoinLive(snap: SessionStateSnapshot) {
        if (snap.playbackState == PlaybackState.PLAYING && snap.currentTrackId != null) {
            val env = PlaybackCommandEnvelope(
                sessionId = snap.sessionId,
                sessionEpoch = snap.sessionEpoch,
                sequenceNumber = snap.sequenceNumber,
                senderDeviceId = snap.primaryHostDeviceId,
                commandType = "LATE_JOIN",
                trackId = snap.currentTrackId,
                scheduledHostTimeNanos = snap.anchorHostTimeNanos,
                trackPositionMs = snap.anchorTrackPositionMs,
                playbackState = snap.playbackState,
                shuffle = snap.shuffle,
                repeatMode = snap.repeatMode
            )
            applyPlaybackCommandLocally(snap, env)
        }
        prefetchNextTrack(snap)
    }

    private fun startPeriodicClockSync() {
        syncLoopJob?.cancel()
        syncLoopJob = scope.launch {
            sendSyncPingBurst(10)
            while (isActive) {
                delay(clockSync.resyncIntervalMs)
                sendSyncPingBurst(10)
            }
        }
    }

    private suspend fun sendSyncPingBurst(count: Int) {
        for (i in 0 until count) {
            val seq = ++pingSeq
            val t1 = clockProvider.elapsedRealtimeNanos()
            pendingPingT1[seq] = t1
            wsClient?.sendJson(JSONObject().apply {
                put("type", "SYNC_PING")
                put("seq", seq)
                put("t1", t1)
            })
            delay(35L)
        }
    }

    private fun sendClientTelemetry() {
        val est = clockSync.currentEstimate
        wsClient?.sendJson(JSONObject().apply {
            put("type", "TELEMETRY_REPORT")
            put("rttMs", est.bestRttMs)
            put("clockOffsetMs", est.offsetMs)
            put("driftMs", lastTelemetry.driftMs)
            put("uncertaintyMs", est.uncertaintyMs)
            put("outputRoute", outputMonitor.activeProfile.value.routeCategory)
        })
    }

    private fun startVoteMonitorLoop() {
        voteTimerJob?.cancel()
        voteTimerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val snap = sessionSnapshot ?: continue
                val expired = votingManager.checkTimeout(snap.participants, System.currentTimeMillis())
                if (expired != null) {
                    handleVoteOutcome(expired.first, expired.second)
                }
            }
        }
    }

    // --- Helpers & Serialization ---

    private fun currentHostTimeNanos(): Long =
        if (isCoordinator) clockProvider.elapsedRealtimeNanos()
        else clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())

    private fun computeCurrentHostTrackPositionMs(snap: SessionStateSnapshot): Long {
        if (snap.playbackState != PlaybackState.PLAYING) return snap.anchorTrackPositionMs
        val elapsedMs = ((currentHostTimeNanos() - snap.anchorHostTimeNanos) / 1_000_000L).coerceAtLeast(0L)
        return snap.anchorTrackPositionMs + elapsedMs
    }

    private fun computeNextTrackId(
        queue: List<TrackInfo>,
        currentId: String?,
        shuffle: Boolean,
        repeat: RepeatMode
    ): String? {
        if (queue.isEmpty() || currentId == null) return queue.firstOrNull()?.trackId
        if (repeat == RepeatMode.ONE) return currentId
        val idx = queue.indexOfFirst { it.trackId == currentId }
        return when {
            shuffle && queue.size > 1 -> queue.firstOrNull { it.trackId != currentId }?.trackId
            idx >= 0 && idx + 1 < queue.size -> queue[idx + 1].trackId
            repeat == RepeatMode.ALL -> queue.first().trackId
            else -> null
        }
    }

    private fun myRole(): Role =
        sessionSnapshot?.participants?.firstOrNull { it.deviceId == deviceId }?.role ?: Role.LISTENER

    private fun updateLocalOutputRoute(route: String) {
        val snap = sessionSnapshot ?: return
        if (isCoordinator) {
            sessionSnapshot = snap.copy(
                participants = snap.participants.map {
                    if (it.deviceId == deviceId) it.copy(outputRoute = route) else it
                }
            )
            broadcastSnapshot()
        } else {
            sendClientTelemetry()
        }
    }

    private fun buildQrPayload(snap: SessionStateSnapshot): JSONObject = JSONObject().apply {
        put("app", "syncnada")
        put("sessionId", snap.sessionId)
        put("sessionName", snap.sessionName)
        put("sessionPin", snap.sessionPin)
        put("sessionToken", activeSessionToken)
        put("hostIp", currentHostIp)
        put("wsPort", currentWsPort)
        put("httpPort", currentHttpPort)
    }

    private fun findOpenWsPort(preferred: Int): Int {
        return runCatching {
            java.net.ServerSocket(preferred).use { it.localPort }
        }.getOrElse {
            runCatching { java.net.ServerSocket(0).use { it.localPort } }.getOrDefault(8765)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun saveRecentSession(name: String, ip: String, wsPort: Int, httpPort: Int, pin: String) {
        val existing = JSONArray(prefs.getString("recent_sessions", "[]"))
        val item = JSONObject().apply {
            put("sessionName", name)
            put("hostIp", ip)
            put("wsPort", wsPort)
            put("httpPort", httpPort)
            put("pin", pin)
            put("timestampMs", System.currentTimeMillis())
        }
        val next = JSONArray().put(item)
        for (i in 0 until minOf(existing.length(), 4)) {
            next.put(existing.getJSONObject(i))
        }
        prefs.edit().putString("recent_sessions", next.toString()).apply()
    }

    fun getRecentSessions(): JSONArray =
        runCatching { JSONArray(prefs.getString("recent_sessions", "[]")) }.getOrDefault(JSONArray())

    private fun addEventLog(entry: String) {
        synchronized(eventLog) {
            eventLog.addFirst(entry)
            while (eventLog.size > 40) eventLog.removeLast()
        }
    }

    private fun startForegroundService() {
        val intent = Intent(appContext, SyncNadaService::class.java).apply {
            action = SyncNadaService.ACTION_START_SESSION
        }
        runCatching {
            appContext.startForegroundService(intent)
            serviceActive = true
        }.onFailure { err ->
            addEventLog("Foreground service notice: ${err.message}")
        }
    }

    private fun stopForegroundService() {
        serviceActive = false
        val intent = Intent(appContext, SyncNadaService::class.java).apply {
            action = SyncNadaService.ACTION_STOP_SESSION
        }
        runCatching { appContext.startService(intent) }
    }

    private fun updateForegroundNotification() {
        val snap = sessionSnapshot ?: return
        val track = snap.queue.firstOrNull { it.trackId == snap.currentTrackId }
        val connectedCount = snap.participants.count { it.connected }
        val key = "${snap.currentTrackId}|${snap.playbackState}|$connectedCount"
        if (key == lastNotifiedKey) return
        lastNotifiedKey = key
        val title = track?.title ?: snap.sessionName
        val sub = if (track != null) "${track.artist} • $connectedCount devices" else "$connectedCount connected"
        val intent = Intent(appContext, SyncNadaService::class.java).apply {
            action = SyncNadaService.ACTION_UPDATE_METADATA
            putExtra(SyncNadaService.EXTRA_TITLE, title)
            putExtra(SyncNadaService.EXTRA_SUBTITLE, sub)
            putExtra(SyncNadaService.EXTRA_IS_PLAYING, snap.playbackState == PlaybackState.PLAYING)
        }
        runCatching { appContext.startService(intent) }
    }

    private fun showVoteNotification(requester: String, progress: String) {
        val intent = Intent(appContext, SyncNadaService::class.java).apply {
            action = SyncNadaService.ACTION_SHOW_VOTE_NOTIFICATION
            putExtra(SyncNadaService.EXTRA_REQUESTER_NAME, requester)
            putExtra(SyncNadaService.EXTRA_VOTE_PROGRESS, progress)
        }
        runCatching { appContext.startService(intent) }
    }

    private fun clearVoteNotification() {
        val intent = Intent(appContext, SyncNadaService::class.java).apply {
            action = SyncNadaService.ACTION_CLEAR_VOTE_NOTIFICATION
        }
        runCatching { appContext.startService(intent) }
    }

    fun buildFullStateJson(voteJson: JSONObject? = null, telemetryOnly: Boolean = false): JSONObject {
        val nowWallMs = System.currentTimeMillis()
        if (!telemetryOnly || nowWallMs - lastNetworkInspectMs >= 5000L) {
            cachedNetworkStatus = networkHelper.inspectStatus()
            lastNetworkInspectMs = nowWallMs
        }
        val net = cachedNetworkStatus
        val cal = outputMonitor.activeProfile.value
        val est = clockSync.currentEstimate
        val snap = sessionSnapshot
        val consent = volumeConsent.currentGrant

        val currentTrackId = snap?.currentTrackId
        val shouldIncludeArtwork = !telemetryOnly || currentTrackId != lastArtworkSentTrackId
        if (shouldIncludeArtwork) {
            lastArtworkSentTrackId = currentTrackId
        }

        val activeVoteObj = voteJson ?: votingManager.activeVote?.let { v ->
            JSONObject().apply {
                put("requestId", v.requestId)
                put("requesterDeviceId", v.requesterDeviceId)
                put("requesterName", v.requesterName)
                put("acceptCount", v.acceptCount)
                put("rejectCount", v.rejectCount)
                put("totalEligible", v.totalEligible)
                put("expiresAtMs", v.expiresAtMs)
                put("eligibleVoterIds", JSONArray(v.eligibleVoterIds.toList()))
            }
        }

        return JSONObject().apply {
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("isCoordinator", isCoordinator)
            put("isRelayActive", isRelayActive)
            put("connectionStatus", connectionStatusText)
            put("hostIp", currentHostIp)
            put("wsPort", currentWsPort)
            put("httpPort", currentHttpPort)
            put("notice", lastNotificationText)
            put("qrPayload", snap?.let { buildQrPayload(it).toString() })
            put("session", snap?.toJson())
            put("activeVote", activeVoteObj)
            if (shouldIncludeArtwork) {
                put("artworkBase64", currentTrackId?.let { artworkCache[it] })
            }

            put("telemetry", JSONObject().apply {
                put("trackId", lastTelemetry.trackId)
                put("isPlaying", lastTelemetry.isPlaying)
                put("positionMs", lastTelemetry.positionMs)
                put("durationMs", lastTelemetry.durationMs)
                put("driftMs", lastTelemetry.driftMs)
                put("playbackSpeed", lastTelemetry.playbackSpeed.toDouble())
                put("bufferHealthPercent", lastTelemetry.bufferHealthPercent)
                put("hardSeeksCount", lastTelemetry.hardSeeksCount)
            })

            put("clock", JSONObject().apply {
                put("offsetMs", est.offsetMs)
                put("uncertaintyMs", est.uncertaintyMs)
                put("bestRttMs", est.bestRttMs)
                put("medianRttMs", est.medianRttMs)
                put("locked", est.locked)
            })

            put("calibration", JSONObject().apply {
                put("deviceKey", cal.deviceKey)
                put("displayName", cal.displayName)
                put("routeCategory", cal.routeCategory)
                put("calibrationMs", cal.calibrationMs)
                put("isBluetooth", cal.isBluetooth)
                put("savedProfiles", JSONObject(outputMonitor.getSavedProfiles()))
            })

            put("volume", JSONObject().apply {
                put("localVolume", audioPlayer.localAppVolume.toDouble())
                put("remoteControlActive", volumeConsent.remoteControlActiveIndicator)
                put("activeControllerDeviceId", volumeConsent.activeControllerDeviceId)
                put("consentMode", (consent?.mode ?: VolumeConsentMode.NONE).name)
                put("maxPermittedVolume", (consent?.maxPermittedVolume ?: 1.0f).toDouble())
            })

            put("network", JSONObject().apply {
                put("activeTransport", net.activeTransport)
                put("localIpAddress", net.localIpAddress)
                put("hasInternet", net.hasInternet)
                put("wifiNoInternetWarning", net.wifiNoInternetWarning)
                put("staApConcurrencySupported", net.staApConcurrencySupported)
                put("wifiDirectSupported", net.wifiDirectSupported)
                put("capabilitySummary", net.capabilitySummary)
            })

            put("discoveredSessions", JSONArray().apply {
                nsdDiscovery.discoveredSessions.value.forEach { d ->
                    put(JSONObject().apply {
                        put("serviceName", d.serviceName)
                        put("sessionName", d.sessionName)
                        put("hostIp", d.hostIp)
                        put("wsPort", d.wsPort)
                        put("httpPort", d.httpPort)
                        put("mode", d.mode)
                        put("hostDeviceName", d.hostDeviceName)
                        put("peerRole", d.peerRole)
                        put("openJoin", d.openJoin)
                    })
                }
            })

            put("downloads", JSONArray().apply {
                downloadProgressMap.values.forEach { dp ->
                    put(JSONObject().apply {
                        put("sha256", dp.sha256)
                        put("percent", dp.percent)
                        put("completed", dp.completed)
                        put("error", dp.error)
                    })
                }
            })

            put("recentSessions", getRecentSessions())

            put("eventLog", JSONArray().apply {
                synchronized(eventLog) {
                    eventLog.forEach { put(it) }
                }
            })
        }
    }

    fun clearNotice() {
        lastNotificationText = null
        emitStateToUi()
    }

    fun emitStateToUi(voteJson: JSONObject? = null, telemetryOnly: Boolean = false) {
        onUiEvent?.invoke(buildFullStateJson(voteJson, telemetryOnly))
    }
}
