package com.example.jiofibervoice

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/**
 * Android Telecom ConnectionService bridge for self-managed VoIP calls.
 * Ensures the Android OS is formally aware of active call lifecycles,
 * preventing background microphone restrictions and lock-screen kills.
 * Does NOT modify or replace the underlying SIP/RTP engine.
 */
class VoiceConnectionService : ConnectionService() {

    companion object {
        private const val TAG = "VoiceConnectionService"
        const val PHONE_ACCOUNT_ID = "VoiceDialerPhoneAccount"

        @Volatile
        var currentConnection: VoiceConnection? = null
            private set

        fun registerPhoneAccount(context: Context) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return
                    val handle = PhoneAccountHandle(
                        ComponentName(context, VoiceConnectionService::class.java),
                        PHONE_ACCOUNT_ID
                    )
                    val account = PhoneAccount.builder(handle, "Voice Dialer")
                        .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                        .setIcon(Icon.createWithResource(context, R.drawable.ic_phone_call))
                        .setShortDescription("Voice Dialer Calling")
                        .build()
                    telecomManager.registerPhoneAccount(account)
                    Log.d(TAG, "Successfully registered Telecom PhoneAccount")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Telecom PhoneAccount registration skipped: ${e.message}")
            }
        }
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val conn = VoiceConnection(this)
        conn.setDialing()
        currentConnection = conn
        return conn
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val conn = VoiceConnection(this)
        conn.setRinging()
        currentConnection = conn
        return conn
    }

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        super.onCreateOutgoingConnectionFailed(connectionManagerPhoneAccount, request)
        currentConnection = null
    }

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        super.onCreateIncomingConnectionFailed(connectionManagerPhoneAccount, request)
        currentConnection = null
    }
}

class VoiceConnection(private val context: Context) : Connection() {

    init {
        connectionCapabilities = CAPABILITY_MUTE or CAPABILITY_SUPPORT_HOLD
        audioModeIsVoip = true
    }

    override fun onAnswer() {
        CallController.getInstance(context).answerCall()
        setActive()
    }

    override fun onReject() {
        CallController.getInstance(context).declineCall()
        setDisconnected(DisconnectCause(DisconnectCause.REJECTED))
        destroy()
        if (VoiceConnectionService.currentConnection == this) {
            // cleared
        }
    }

    override fun onDisconnect() {
        CallController.getInstance(context).endCall()
        setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
        destroy()
    }

    override fun onHold() {
        CallController.getInstance(context).toggleHold()
        setOnHold()
    }

    override fun onUnhold() {
        CallController.getInstance(context).toggleHold()
        setActive()
    }

    override fun onSilence() {
        // Silenced
    }
}
