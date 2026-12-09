package com.syncnada.app.protocol

import org.json.JSONArray
import org.json.JSONObject

enum class Role {
    OWNER,
    PRIMARY_HOST,
    CO_HOST,
    DJ,
    LISTENER;

    companion object {
        fun fromString(value: String?): Role =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: LISTENER
    }
}

enum class SessionMode {
    CLASSROOM,
    PARTY,
    TRIP,
    CUSTOM;

    companion object {
        fun fromString(value: String?): SessionMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: PARTY
    }
}

enum class PlaybackState {
    STOPPED,
    PREPARING,
    PLAYING,
    PAUSED;

    companion object {
        fun fromString(value: String?): PlaybackState =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: STOPPED
    }
}

enum class RepeatMode {
    OFF,
    ONE,
    ALL;

    companion object {
        fun fromString(value: String?): RepeatMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: OFF
    }
}

enum class VolumeConsentMode {
    NONE,
    LOWER_ONLY,
    LOWER_AND_RAISE;

    companion object {
        fun fromString(value: String?): VolumeConsentMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NONE
    }
}

data class SessionPolicy(
    val mode: SessionMode = SessionMode.PARTY,
    val allowHostVoting: Boolean = true,
    val allowSuggestions: Boolean = true,
    val allowDjReorder: Boolean = true,
    val demotePreviousHostToCoHost: Boolean = true,
    val maxRelayChildren: Int = 6,
    val maxRelayDepth: Int = 3,
    val relayEnabled: Boolean = false,
    val requirePinForNearby: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mode", mode.name)
        put("allowHostVoting", allowHostVoting)
        put("allowSuggestions", allowSuggestions)
        put("allowDjReorder", allowDjReorder)
        put("demotePreviousHostToCoHost", demotePreviousHostToCoHost)
        put("maxRelayChildren", maxRelayChildren)
        put("maxRelayDepth", maxRelayDepth)
        put("relayEnabled", relayEnabled)
        put("requirePinForNearby", requirePinForNearby)
    }

    companion object {
        fun forMode(mode: SessionMode): SessionPolicy = when (mode) {
            SessionMode.CLASSROOM -> SessionPolicy(
                mode = SessionMode.CLASSROOM,
                allowHostVoting = false,
                allowSuggestions = false,
                allowDjReorder = false,
                demotePreviousHostToCoHost = true,
                relayEnabled = true,
                requirePinForNearby = true
            )
            SessionMode.PARTY -> SessionPolicy(
                mode = SessionMode.PARTY,
                allowHostVoting = true,
                allowSuggestions = true,
                allowDjReorder = true,
                demotePreviousHostToCoHost = true,
                relayEnabled = true,
                requirePinForNearby = false
            )
            SessionMode.TRIP -> SessionPolicy(
                mode = SessionMode.TRIP,
                allowHostVoting = true,
                allowSuggestions = true,
                allowDjReorder = true,
                demotePreviousHostToCoHost = true,
                relayEnabled = true,
                requirePinForNearby = false
            )
            SessionMode.CUSTOM -> SessionPolicy(mode = SessionMode.CUSTOM)
        }

        fun fromJson(json: JSONObject?): SessionPolicy {
            if (json == null) return SessionPolicy()
            return SessionPolicy(
                mode = SessionMode.fromString(json.optString("mode")),
                allowHostVoting = json.optBoolean("allowHostVoting", true),
                allowSuggestions = json.optBoolean("allowSuggestions", true),
                allowDjReorder = json.optBoolean("allowDjReorder", true),
                demotePreviousHostToCoHost = json.optBoolean("demotePreviousHostToCoHost", true),
                maxRelayChildren = json.optInt("maxRelayChildren", 6).coerceIn(1, 16),
                maxRelayDepth = json.optInt("maxRelayDepth", 3).coerceIn(1, 5),
                relayEnabled = json.optBoolean("relayEnabled", false),
                requirePinForNearby = json.optBoolean("requirePinForNearby", false)
            )
        }
    }
}

data class TrackInfo(
    val trackId: String,
    val sha256: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val addedByDeviceId: String,
    val sourceHostUrl: String? = null,
    val hasArtwork: Boolean = false
) {
    val isLargeFile: Boolean get() = sizeBytes > 50L * 1024L * 1024L

    fun toJson(): JSONObject = JSONObject().apply {
        put("trackId", trackId)
        put("sha256", sha256)
        put("title", title)
        put("artist", artist)
        put("durationMs", durationMs)
        put("sizeBytes", sizeBytes)
        put("mimeType", mimeType)
        put("addedByDeviceId", addedByDeviceId)
        put("sourceHostUrl", sourceHostUrl)
        put("hasArtwork", hasArtwork)
    }

    companion object {
        fun fromJson(json: JSONObject): TrackInfo = TrackInfo(
            trackId = json.getString("trackId"),
            sha256 = json.getString("sha256"),
            title = json.optString("title", "Unknown Title"),
            artist = json.optString("artist", "Unknown Artist"),
            durationMs = json.optLong("durationMs", 0L),
            sizeBytes = json.optLong("sizeBytes", 0L),
            mimeType = json.optString("mimeType", "audio/mpeg"),
            addedByDeviceId = json.optString("addedByDeviceId", ""),
            sourceHostUrl = json.optString("sourceHostUrl", "").takeIf { it.isNotEmpty() },
            hasArtwork = json.optBoolean("hasArtwork", false)
        )
    }
}

data class ParticipantInfo(
    val deviceId: String,
    val deviceName: String,
    val role: Role,
    val connected: Boolean = true,
    val rttMs: Double = 0.0,
    val clockOffsetMs: Double = 0.0,
    val driftMs: Double = 0.0,
    val uncertaintyMs: Double = 0.0,
    val relayDepth: Int = 0,
    val parentDeviceId: String? = null,
    val childCount: Int = 0,
    val relayCapable: Boolean = false,
    val volumeConsentMode: VolumeConsentMode = VolumeConsentMode.NONE,
    val maxPermittedVolume: Float = 1.0f,
    val outputRoute: String = "Speaker",
    val readyTrackId: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("role", role.name)
        put("connected", connected)
        put("rttMs", rttMs)
        put("clockOffsetMs", clockOffsetMs)
        put("driftMs", driftMs)
        put("uncertaintyMs", uncertaintyMs)
        put("relayDepth", relayDepth)
        put("parentDeviceId", parentDeviceId)
        put("childCount", childCount)
        put("relayCapable", relayCapable)
        put("volumeConsentMode", volumeConsentMode.name)
        put("maxPermittedVolume", maxPermittedVolume.toDouble())
        put("outputRoute", outputRoute)
        put("readyTrackId", readyTrackId)
    }

    companion object {
        fun fromJson(json: JSONObject): ParticipantInfo = ParticipantInfo(
            deviceId = json.getString("deviceId"),
            deviceName = json.optString("deviceName", "Android Device"),
            role = Role.fromString(json.optString("role")),
            connected = json.optBoolean("connected", true),
            rttMs = json.optDouble("rttMs", 0.0),
            clockOffsetMs = json.optDouble("clockOffsetMs", 0.0),
            driftMs = json.optDouble("driftMs", 0.0),
            uncertaintyMs = json.optDouble("uncertaintyMs", 0.0),
            relayDepth = json.optInt("relayDepth", 0),
            parentDeviceId = json.optString("parentDeviceId", "").takeIf { it.isNotEmpty() },
            childCount = json.optInt("childCount", 0),
            relayCapable = json.optBoolean("relayCapable", false),
            volumeConsentMode = VolumeConsentMode.fromString(json.optString("volumeConsentMode")),
            maxPermittedVolume = json.optDouble("maxPermittedVolume", 1.0).toFloat(),
            outputRoute = json.optString("outputRoute", "Speaker"),
            readyTrackId = json.optString("readyTrackId", "").takeIf { it.isNotEmpty() }
        )
    }
}

data class PlaybackCommandEnvelope(
    val sessionId: String,
    val sessionEpoch: Long,
    val sequenceNumber: Long,
    val senderDeviceId: String,
    val commandType: String,
    val trackId: String?,
    val scheduledHostTimeNanos: Long,
    val trackPositionMs: Long,
    val playbackState: PlaybackState,
    val shuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("sessionId", sessionId)
        put("sessionEpoch", sessionEpoch)
        put("sequenceNumber", sequenceNumber)
        put("senderDeviceId", senderDeviceId)
        put("commandType", commandType)
        put("trackId", trackId)
        put("scheduledHostTimeNanos", scheduledHostTimeNanos)
        put("trackPositionMs", trackPositionMs)
        put("playbackState", playbackState.name)
        put("shuffle", shuffle)
        put("repeatMode", repeatMode.name)
    }

    companion object {
        fun fromJson(json: JSONObject): PlaybackCommandEnvelope = PlaybackCommandEnvelope(
            sessionId = json.getString("sessionId"),
            sessionEpoch = json.getLong("sessionEpoch"),
            sequenceNumber = json.getLong("sequenceNumber"),
            senderDeviceId = json.getString("senderDeviceId"),
            commandType = json.getString("commandType"),
            trackId = json.optString("trackId", "").takeIf { it.isNotEmpty() },
            scheduledHostTimeNanos = json.getLong("scheduledHostTimeNanos"),
            trackPositionMs = json.optLong("trackPositionMs", 0L),
            playbackState = PlaybackState.fromString(json.optString("playbackState")),
            shuffle = json.optBoolean("shuffle", false),
            repeatMode = RepeatMode.fromString(json.optString("repeatMode"))
        )
    }
}

data class SessionStateSnapshot(
    val sessionId: String,
    val sessionName: String,
    val sessionPin: String,
    val sessionEpoch: Long,
    val sequenceNumber: Long,
    val ownerDeviceId: String,
    val primaryHostDeviceId: String,
    val clockAuthorityDeviceId: String,
    val policy: SessionPolicy,
    val currentTrackId: String?,
    val nextTrackId: String?,
    val playbackState: PlaybackState,
    val anchorHostTimeNanos: Long,
    val anchorTrackPositionMs: Long,
    val shuffle: Boolean,
    val repeatMode: RepeatMode,
    val queue: List<TrackInfo>,
    val participants: List<ParticipantInfo>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("sessionId", sessionId)
        put("sessionName", sessionName)
        put("sessionPin", sessionPin)
        put("sessionEpoch", sessionEpoch)
        put("sequenceNumber", sequenceNumber)
        put("ownerDeviceId", ownerDeviceId)
        put("primaryHostDeviceId", primaryHostDeviceId)
        put("clockAuthorityDeviceId", clockAuthorityDeviceId)
        put("policy", policy.toJson())
        put("currentTrackId", currentTrackId)
        put("nextTrackId", nextTrackId)
        put("playbackState", playbackState.name)
        put("anchorHostTimeNanos", anchorHostTimeNanos)
        put("anchorTrackPositionMs", anchorTrackPositionMs)
        put("shuffle", shuffle)
        put("repeatMode", repeatMode.name)
        put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        put("participants", JSONArray().apply { participants.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(json: JSONObject): SessionStateSnapshot {
            val queueArr = json.optJSONArray("queue") ?: JSONArray()
            val queueList = buildList {
                for (i in 0 until queueArr.length()) {
                    add(TrackInfo.fromJson(queueArr.getJSONObject(i)))
                }
            }
            val partArr = json.optJSONArray("participants") ?: JSONArray()
            val partList = buildList {
                for (i in 0 until partArr.length()) {
                    add(ParticipantInfo.fromJson(partArr.getJSONObject(i)))
                }
            }
            return SessionStateSnapshot(
                sessionId = json.getString("sessionId"),
                sessionName = json.optString("sessionName", "SyncNada Session"),
                sessionPin = json.optString("sessionPin", ""),
                sessionEpoch = json.optLong("sessionEpoch", 1L),
                sequenceNumber = json.optLong("sequenceNumber", 0L),
                ownerDeviceId = json.optString("ownerDeviceId", ""),
                primaryHostDeviceId = json.optString("primaryHostDeviceId", ""),
                clockAuthorityDeviceId = json.optString("clockAuthorityDeviceId", ""),
                policy = SessionPolicy.fromJson(json.optJSONObject("policy")),
                currentTrackId = json.optString("currentTrackId", "").takeIf { it.isNotEmpty() },
                nextTrackId = json.optString("nextTrackId", "").takeIf { it.isNotEmpty() },
                playbackState = PlaybackState.fromString(json.optString("playbackState")),
                anchorHostTimeNanos = json.optLong("anchorHostTimeNanos", 0L),
                anchorTrackPositionMs = json.optLong("anchorTrackPositionMs", 0L),
                shuffle = json.optBoolean("shuffle", false),
                repeatMode = RepeatMode.fromString(json.optString("repeatMode")),
                queue = queueList,
                participants = partList
            )
        }
    }
}
