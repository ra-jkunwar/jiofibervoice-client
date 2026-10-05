package com.example.jiofibervoice

enum class ProviderType {
    JIO_FIBER,
    GENERIC_SIP
}

interface VoiceProviderListener {
    fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String)
    fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String)
    fun onIncomingCall(callerNumber: String)
    fun onLog(log: String)
}

/**
 * Universal interface for telephony/voice providers in Voice Dialer.
 * Decouples telephony logic from specific gateway implementations while
 * preserving the underlying engine completely intact.
 */
interface VoiceProvider {
    val id: String
    val displayName: String
    val type: ProviderType

    var listener: VoiceProviderListener?

    fun initialize()
    fun start()
    fun stop()
    fun register()
    fun unregister()
    fun makeCall(targetNumber: String)
    fun answerCall()
    fun declineCall()
    fun endCall()
    fun sendDtmf(digit: Char)
    fun setMute(muted: Boolean)
    fun isMuted(): Boolean
    fun setSpeaker(speaker: Boolean)
    fun isSpeakerOn(): Boolean
    fun setHold(hold: Boolean)
    fun isHeld(): Boolean
    fun getDiagnostics(): RtpDiagnostics
}
