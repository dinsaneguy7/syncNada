package com.syncnada.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.syncnada.app.MainActivity
import com.syncnada.app.SyncNadaEngine

class SyncNadaService : Service() {

    companion object {
        const val CHANNEL_PLAYBACK = "syncnada_playback"
        const val CHANNEL_VOTING = "syncnada_voting"
        const val NOTIFICATION_ID_PLAYBACK = 1001
        const val NOTIFICATION_ID_VOTING = 1002

        const val ACTION_START_SESSION = "com.syncnada.app.ACTION_START_SESSION"
        const val ACTION_STOP_SESSION = "com.syncnada.app.ACTION_STOP_SESSION"
        const val ACTION_TOGGLE_PLAY = "com.syncnada.app.ACTION_TOGGLE_PLAY"
        const val ACTION_NEXT = "com.syncnada.app.ACTION_NEXT"
        const val ACTION_PREV = "com.syncnada.app.ACTION_PREV"
        const val ACTION_VOTE_ACCEPT = "com.syncnada.app.ACTION_VOTE_ACCEPT"
        const val ACTION_VOTE_REJECT = "com.syncnada.app.ACTION_VOTE_REJECT"
        const val ACTION_UPDATE_METADATA = "com.syncnada.app.ACTION_UPDATE_METADATA"
        const val ACTION_SHOW_VOTE_NOTIFICATION = "com.syncnada.app.ACTION_SHOW_VOTE_NOTIFICATION"
        const val ACTION_CLEAR_VOTE_NOTIFICATION = "com.syncnada.app.ACTION_CLEAR_VOTE_NOTIFICATION"

        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_IS_PLAYING = "isPlaying"
        const val EXTRA_REQUESTER_NAME = "requesterName"
        const val EXTRA_VOTE_PROGRESS = "voteProgress"
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager

    private var wasPlayingBeforeFocusLoss = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val engine = SyncNadaEngine.getInstanceOrNull() ?: return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                wasPlayingBeforeFocusLoss = engine.isLocallyPlaying()
                engine.onAudioFocusLost(permanent = false)
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                wasPlayingBeforeFocusLoss = false
                engine.onAudioFocusLost(permanent = true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                engine.onAudioFocusDuck(duck = true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                engine.onAudioFocusDuck(duck = false)
                if (wasPlayingBeforeFocusLoss) {
                    wasPlayingBeforeFocusLoss = false
                    engine.onAudioFocusRegained()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_SESSION
        when (action) {
            ACTION_START_SESSION -> {
                acquireLocks()
                requestAudioFocus()
                val notification = buildPlaybackNotification("SyncNada Session Active", "Ready to play", false)
                startForegroundCompat(notification)
            }
            ACTION_UPDATE_METADATA -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "SyncNada"
                val sub = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "Synchronized Audio"
                val playing = intent?.getBooleanExtra(EXTRA_IS_PLAYING, false) ?: false
                notificationManager.notify(NOTIFICATION_ID_PLAYBACK, buildPlaybackNotification(title, sub, playing))
            }
            ACTION_TOGGLE_PLAY -> SyncNadaEngine.getInstanceOrNull()?.togglePlayPauseFromNotification()
            ACTION_NEXT -> SyncNadaEngine.getInstanceOrNull()?.nextTrackFromNotification()
            ACTION_PREV -> SyncNadaEngine.getInstanceOrNull()?.previousTrackFromNotification()
            ACTION_VOTE_ACCEPT -> {
                SyncNadaEngine.getInstanceOrNull()?.castHostVote(accept = true)
                notificationManager.cancel(NOTIFICATION_ID_VOTING)
            }
            ACTION_VOTE_REJECT -> {
                SyncNadaEngine.getInstanceOrNull()?.castHostVote(accept = false)
                notificationManager.cancel(NOTIFICATION_ID_VOTING)
            }
            ACTION_SHOW_VOTE_NOTIFICATION -> {
                val requester = intent?.getStringExtra(EXTRA_REQUESTER_NAME) ?: "Participant"
                val progress = intent?.getStringExtra(EXTRA_VOTE_PROGRESS) ?: "Vote to accept or reject"
                notificationManager.notify(
                    NOTIFICATION_ID_VOTING,
                    buildVoteNotification(requester, progress)
                )
            }
            ACTION_CLEAR_VOTE_NOTIFICATION -> {
                notificationManager.cancel(NOTIFICATION_ID_VOTING)
            }
            ACTION_STOP_SESSION -> {
                releaseLocks()
                abandonAudioFocus()
                notificationManager.cancel(NOTIFICATION_ID_VOTING)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        abandonAudioFocus()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID_PLAYBACK,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_PLAYBACK,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID_PLAYBACK, notification)
        }
    }

    private fun createChannels() {
        val playbackChannel = NotificationChannel(
            CHANNEL_PLAYBACK,
            "SyncNada Playback",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Active synchronized music session playback"
            setShowBadge(false)
        }
        val voteChannel = NotificationChannel(
            CHANNEL_VOTING,
            "Host Privilege Requests",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "In-session voting prompts when a participant requests Host privileges"
        }
        notificationManager.createNotificationChannel(playbackChannel)
        notificationManager.createNotificationChannel(voteChannel)
    }

    private fun buildPlaybackNotification(title: String, subtitle: String, isPlaying: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun actionPending(action: String, reqCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                this,
                reqCode,
                Intent(this, SyncNadaNotificationReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        return NotificationCompat.Builder(this, CHANNEL_PLAYBACK)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_previous, "Previous", actionPending(ACTION_PREV, 1))
            .addAction(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (isPlaying) "Pause" else "Play",
                actionPending(ACTION_TOGGLE_PLAY, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Next", actionPending(ACTION_NEXT, 3))
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun buildVoteNotification(requester: String, progress: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun voteAction(action: String, reqCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                this,
                reqCode,
                Intent(this, SyncNadaNotificationReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        return NotificationCompat.Builder(this, CHANNEL_VOTING)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("$requester wants to become Host")
            .setContentText(progress)
            .setContentIntent(openAppIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(android.R.drawable.checkbox_on_background, "Accept", voteAction(ACTION_VOTE_ACCEPT, 21))
            .addAction(android.R.drawable.ic_delete, "Reject", voteAction(ACTION_VOTE_REJECT, 22))
            .build()
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SyncNada::PlaybackWakeLock").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "SyncNada::WifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun requestAudioFocus() {
        if (audioFocusRequest != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .setAcceptsDelayedFocusGain(true)
            .build()
        audioFocusRequest = req
        audioManager.requestAudioFocus(req)
    }

    private fun abandonAudioFocus() {
        audioFocusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        audioFocusRequest = null
    }
}
