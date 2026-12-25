package com.example.jiofibervoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/**
 * Foreground Android Service maintaining SIP connectivity and active call audio
 * independently of Activity lifecycle. Survives screen off and app switching.
 */
class SipService : Service() {

    companion object {
        private const val TAG = "SipService"
        const val CHANNEL_ID_STATUS = "voice_dialer_status"
        const val CHANNEL_ID_CALL = "voice_dialer_call"
        const val NOTIFICATION_ID_STATUS = 1001
        const val NOTIFICATION_ID_CALL = 1002

        const val ACTION_START = "com.example.jiofibervoice.ACTION_START"
        const val ACTION_STOP = "com.example.jiofibervoice.ACTION_STOP"
        const val ACTION_ANSWER = "com.example.jiofibervoice.ACTION_ANSWER"
        const val ACTION_DECLINE = "com.example.jiofibervoice.ACTION_DECLINE"
        const val ACTION_HANGUP = "com.example.jiofibervoice.ACTION_HANGUP"
        const val ACTION_MUTE = "com.example.jiofibervoice.ACTION_MUTE"
        const val ACTION_SPEAKER = "com.example.jiofibervoice.ACTION_SPEAKER"
        const val ACTION_PROMOTE_CALL = "com.example.jiofibervoice.ACTION_PROMOTE_CALL"

        var isServiceRunning = false
            private set
        var isMicrophoneFgsActive = false
            private set
    }

    inner class LocalBinder : Binder() {
        val service: SipService get() = this@SipService
        val callController: CallController get() = this@SipService.callController
    }

    private val binder = LocalBinder()
    lateinit var callController: CallController
        private set

    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkIp: String = ""

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        callController = CallController.getInstance(applicationContext)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        createNotificationChannels()
        registerNetworkRecoveryCallback()

        // Wire listener callbacks
        callController.onCallStateListener = { state, remoteNum, _ ->
            onCallStateChanged(state, remoteNum)
        }

        callController.onIncomingCallListener = { callerNum ->
            onIncomingCall(callerNum)
        }
    }

    private fun registerNetworkRecoveryCallback() {
        try {
            connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val cm = connectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.i(TAG, "Network available — checking SIP session health")
                    val ip = cm.getLinkProperties(network)?.linkAddresses
                        ?.firstOrNull { !it.address.isLoopbackAddress && it.address is java.net.Inet4Address }
                        ?.address?.hostAddress
                    lastNetworkIp = ip ?: lastNetworkIp
                    callController.ensureConnected(ip)
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val ip = linkProperties.linkAddresses
                        .firstOrNull { !it.address.isLoopbackAddress && it.address is java.net.Inet4Address }
                        ?.address?.hostAddress ?: return
                    if (lastNetworkIp.isNotEmpty() && ip != lastNetworkIp) {
                        Log.i(TAG, "IP changed ($lastNetworkIp -> $ip) — forcing fresh SIP registration")
                        lastNetworkIp = ip
                        callController.ensureConnected(ip)
                    } else {
                        lastNetworkIp = ip
                    }
                }
            }
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        } catch (e: Exception) {
            Log.w(TAG, "Could not register NetworkCallback: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                callController.wakeLockHelper.acquireBackgroundServiceLocks()
                startForegroundStatusNotification("Vani Ready", "Connecting to JioFiber voice...")
                val cfg = SipConfig.loadFromPrefs(this)
                if (callController.activeProvider.type == ProviderType.JIO_FIBER && cfg != null) {
                    callController.sipEngine.ensureConnected(cfg)
                } else {
                    callController.activeProvider.start()
                }
            }
            ACTION_STOP -> {
                callController.wakeLockHelper.releaseBackgroundServiceLocks()
                callController.endCall()
                callController.activeProvider.stop()
                stopRinging()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_ANSWER -> {
                stopRinging()
                cancelCallNotification()
                callController.answerCall()
            }
            ACTION_DECLINE -> {
                stopRinging()
                cancelCallNotification()
                callController.declineCall()
            }
            ACTION_HANGUP -> {
                stopRinging()
                cancelCallNotification()
                callController.endCall()
            }
            ACTION_MUTE -> {
                callController.toggleMute()
                updateCallNotification(callController.activeRemoteNumber.value, callController.callState.value)
            }
            ACTION_SPEAKER -> {
                callController.toggleSpeaker()
                updateCallNotification(callController.activeRemoteNumber.value, callController.callState.value)
            }
            ACTION_PROMOTE_CALL -> {
                val remoteNum = intent?.getStringExtra("EXTRA_REMOTE_NUMBER") ?: callController.activeRemoteNumber.value
                updateCallNotification(remoteNum, callController.callState.value)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)

            // Status channel (Low priority, persistent background connection)
            val statusChannel = NotificationChannel(
                CHANNEL_ID_STATUS,
                "Voice Service Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows service readiness and background registration"
                setShowBadge(false)
            }

            // Call channel (High priority, ongoing call controls & alerts)
            val callChannel = NotificationChannel(
                CHANNEL_ID_CALL,
                "Active Voice Calls",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shows incoming call alerts and ongoing call controls"
                setShowBadge(true)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .build()
                )
            }

            nm.createNotificationChannel(statusChannel)
            nm.createNotificationChannel(callChannel)
        }
    }

    private fun startForegroundStatusNotification(title: String, content: String) {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notifBuilder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID_STATUS)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = notifBuilder
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_phone_call)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        isMicrophoneFgsActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
            try {
                startForeground(NOTIFICATION_ID_STATUS, notification, type)
            } catch (_: Exception) {
                try {
                    startForeground(NOTIFICATION_ID_STATUS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } catch (_: Exception) {
                    startForeground(NOTIFICATION_ID_STATUS, notification)
                }
            }
        } else {
            startForeground(NOTIFICATION_ID_STATUS, notification)
        }
    }

    private fun updateCallNotification(remoteNumber: String, state: SipEngine.CallState) {
        val nm = getSystemService(NotificationManager::class.java)

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 10, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hangupIntent = Intent(this, SipService::class.java).apply { action = ACTION_HANGUP }
        val hangupPending = PendingIntent.getService(
            this, 11, hangupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val muteIntent = Intent(this, SipService::class.java).apply { action = ACTION_MUTE }
        val mutePending = PendingIntent.getService(
            this, 12, muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val speakerIntent = Intent(this, SipService::class.java).apply { action = ACTION_SPEAKER }
        val speakerPending = PendingIntent.getService(
            this, 13, speakerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notifBuilder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID_CALL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val statusText = when (state) {
            SipEngine.CallState.CALLING -> "Calling..."
            SipEngine.CallState.RINGING -> "Ringing..."
            SipEngine.CallState.CONNECTED -> "In Call (${if (callController.isMuted.value) "Muted" else if (callController.isSpeakerOn.value) "Speaker" else "Active"})"
            else -> "Call Active"
        }

        val muteLabel = if (callController.isMuted.value) "Unmute" else "Mute"
        val speakerLabel = if (callController.isSpeakerOn.value) "Earpiece" else "Speaker"

        val notification = notifBuilder
            .setContentTitle("Vani Call · $remoteNumber")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_phone_call)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_mic, muteLabel, mutePending)
            .addAction(R.drawable.ic_volume_up, speakerLabel, speakerPending)
            .addAction(R.drawable.ic_phone_hangup, "End Call", hangupPending)
            .setOngoing(true)
            .build()

        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        } else 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIFICATION_ID_CALL, notification, types)
                isMicrophoneFgsActive = true
            } catch (_: Exception) {
                try {
                    startForeground(NOTIFICATION_ID_CALL, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
                    isMicrophoneFgsActive = false
                } catch (_: Exception) {
                    startForeground(NOTIFICATION_ID_CALL, notification)
                    isMicrophoneFgsActive = false
                }
            }
        } else {
            startForeground(NOTIFICATION_ID_CALL, notification)
            isMicrophoneFgsActive = true
        }
    }

    private fun showIncomingCallNotification(caller: String) {
        val nm = getSystemService(NotificationManager::class.java)

        val fullScreenIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val fullScreenPending = PendingIntent.getActivity(
            this, 20, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = Intent(this, SipService::class.java).apply { action = ACTION_ANSWER }
        val answerPending = PendingIntent.getService(
            this, 21, answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declineIntent = Intent(this, SipService::class.java).apply { action = ACTION_DECLINE }
        val declinePending = PendingIntent.getService(
            this, 22, declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notifBuilder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID_CALL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = notifBuilder
            .setContentTitle("Incoming Call")
            .setContentText("Incoming call from $caller")
            .setSmallIcon(R.drawable.ic_phone_call)
            .setContentIntent(fullScreenPending)
            .setFullScreenIntent(fullScreenPending, true)
            .addAction(R.drawable.ic_phone_call, "Answer", answerPending)
            .addAction(R.drawable.ic_phone_hangup, "Decline", declinePending)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()

        nm.notify(NOTIFICATION_ID_CALL, notification)
    }

    private fun cancelCallNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.cancel(NOTIFICATION_ID_CALL)
    }

    private fun startRinging() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(applicationContext, uri)
            ringtone?.play()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000, 1000), 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 1000, 1000), 0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error starting ringtone: ${e.message}")
        }
    }

    private fun stopRinging() {
        try {
            ringtone?.stop()
            vibrator?.cancel()
        } catch (_: Exception) {}
        ringtone = null
    }

    private fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String) {
        when (state) {
            SipEngine.CallState.CALLING, SipEngine.CallState.RINGING, SipEngine.CallState.CONNECTED -> {
                stopRinging()
                updateCallNotification(remoteNumber, state)
            }
            SipEngine.CallState.ENDED, SipEngine.CallState.IDLE -> {
                stopRinging()
                cancelCallNotification()
                startForegroundStatusNotification("Vani Ready", "Connected to JioFiber voice")
            }
        }
    }

    private fun onIncomingCall(callerNumber: String) {
        startRinging()
        showIncomingCallNotification(callerNumber)
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        isMicrophoneFgsActive = false
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        networkCallback = null
        callController.wakeLockHelper.releaseBackgroundServiceLocks()
        stopRinging()
        cancelCallNotification()
    }
}
