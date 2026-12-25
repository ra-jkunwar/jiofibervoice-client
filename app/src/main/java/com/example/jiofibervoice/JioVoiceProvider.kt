package com.example.jiofibervoice

import android.content.Context

/**
 * JioVoiceProvider wraps the existing, working Jio SipEngine.
 * Implements VoiceProvider by strictly delegating to SipEngine without modifying
 * any underlying protocol, TLS, SIP, or RTP behavior.
 */
class JioVoiceProvider(
    private val context: Context,
    val sipEngine: SipEngine
) : VoiceProvider, SipEngine.SipEventListener {

    override val id: String = "jio_fiber"
    override val displayName: String = "Jio Fiber Voice"
    override val type: ProviderType = ProviderType.JIO_FIBER

    override var listener: VoiceProviderListener? = null

    init {
        sipEngine.listener = this
    }

    override fun initialize() {
        val cfg = SipConfig.loadFromPrefs(context)
        if (cfg != null) {
            sipEngine.start(cfg)
        }
    }

    override fun start() {
        val cfg = SipConfig.loadFromPrefs(context)
        if (cfg != null) {
            sipEngine.start(cfg)
        }
    }

    override fun stop() {
        sipEngine.stop()
    }

    override fun register() {
        val cfg = SipConfig.loadFromPrefs(context)
        if (cfg != null) {
            sipEngine.start(cfg)
        }
    }

    override fun unregister() {
        sipEngine.stop()
    }

    override fun makeCall(targetNumber: String) {
        val cfg = SipConfig.loadFromPrefs(context)
        if (cfg != null) {
            sipEngine.ensureConnectedAndCall(cfg, targetNumber)
        } else {
            sipEngine.makeCall(targetNumber)
        }
    }

    fun ensureConnected() {
        val cfg = SipConfig.loadFromPrefs(context) ?: return
        sipEngine.ensureConnected(cfg)
    }

    fun forceReconnect(reason: String = "User/app resume") {
        sipEngine.forceReconnect(reason)
    }

    fun addCall(targetNumber: String) {
        sipEngine.addCall(targetNumber)
    }

    fun swapCalls() {
        sipEngine.swapCalls()
    }

    fun mergeConference() {
        sipEngine.mergeConference()
    }

    fun endSecondaryCall() {
        sipEngine.endSecondaryCall()
    }

    override fun answerCall() {
        sipEngine.answerCall()
    }

    override fun declineCall() {
        sipEngine.declineCall()
    }

    override fun endCall() {
        sipEngine.endCall()
    }

    override fun sendDtmf(digit: Char) {
        sipEngine.sendDtmf(digit)
    }

    override fun setMute(muted: Boolean) {
        sipEngine.rtpEngine.isMuted = muted
    }

    override fun isMuted(): Boolean = sipEngine.rtpEngine.isMuted

    override fun setSpeaker(speaker: Boolean) {
        sipEngine.rtpEngine.isSpeakerOn = speaker
    }

    override fun isSpeakerOn(): Boolean = sipEngine.rtpEngine.isSpeakerOn

    override fun setHold(hold: Boolean) {
        sipEngine.setHold(hold)
    }

    override fun isHeld(): Boolean = sipEngine.isCallHeld

    override fun getDiagnostics(): RtpDiagnostics = sipEngine.rtpEngine.getDiagnostics()

    // SipEventListener Implementation - forwards to VoiceProviderListener
    override fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String) {
        listener?.onRegistrationStateChanged(state, message)
    }

    override fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String) {
        listener?.onCallStateChanged(state, remoteNumber, message)
    }

    override fun onIncomingCall(callerNumber: String) {
        listener?.onIncomingCall(callerNumber)
    }

    override fun onSipLog(log: String) {
        listener?.onLog(log)
    }

    override fun onConferenceStateChanged(
        hasSecondary: Boolean,
        secondaryNumber: String,
        secondaryState: SipEngine.CallState,
        isConference: Boolean,
        activeLine: Int
    ) {
        (listener as? ConferenceStateListener)?.onConferenceStateChanged(
            hasSecondary, secondaryNumber, secondaryState, isConference, activeLine
        )
    }
}

interface ConferenceStateListener {
    fun onConferenceStateChanged(
        hasSecondary: Boolean,
        secondaryNumber: String,
        secondaryState: SipEngine.CallState,
        isConference: Boolean,
        activeLine: Int
    )
}
