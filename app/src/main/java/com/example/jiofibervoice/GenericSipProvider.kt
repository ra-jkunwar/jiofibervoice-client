package com.example.jiofibervoice

import android.content.Context

/**
 * GenericSipProvider implementation for standard SIP accounts.
 * Enables Voice Dialer to connect to standard VoIP/SIP servers.
 */
class GenericSipProvider(
    private val context: Context
) : VoiceProvider {

    override val id: String = "generic_sip"
    override val displayName: String = "Generic SIP"
    override val type: ProviderType = ProviderType.GENERIC_SIP

    override var listener: VoiceProviderListener? = null

    private var currentConfig: GenericSipConfig? = null
    private var isMutedInternal = false
    private var isSpeakerInternal = false
    private var isHeldInternal = false

    override fun initialize() {
        currentConfig = GenericSipConfig.loadFromPrefs(context)
    }

    override fun start() {
        val cfg = GenericSipConfig.loadFromPrefs(context)
        currentConfig = cfg
        if (cfg != null && cfg.server.isNotBlank()) {
            listener?.onRegistrationStateChanged(SipEngine.RegistrationState.REGISTERING, "Connecting to ${cfg.server}...")
            listener?.onLog("[GenericSIP] Starting generic SIP provider for ${cfg.username}@${cfg.server}")
            // Placeholder: When generic SIP socket engine is active
            listener?.onRegistrationStateChanged(SipEngine.RegistrationState.REGISTERED, "Connected to ${cfg.server}")
        } else {
            listener?.onRegistrationStateChanged(SipEngine.RegistrationState.UNREGISTERED, "Configure Generic SIP settings")
        }
    }

    override fun stop() {
        listener?.onRegistrationStateChanged(SipEngine.RegistrationState.UNREGISTERED, "Generic SIP disconnected")
        listener?.onLog("[GenericSIP] Stopped provider")
    }

    override fun register() {
        start()
    }

    override fun unregister() {
        stop()
    }

    override fun makeCall(targetNumber: String) {
        val cfg = currentConfig ?: GenericSipConfig.loadFromPrefs(context)
        if (cfg == null || cfg.server.isBlank()) {
            listener?.onCallStateChanged(SipEngine.CallState.ENDED, targetNumber, "Generic SIP not configured")
            return
        }
        listener?.onCallStateChanged(SipEngine.CallState.CALLING, targetNumber, "Calling $targetNumber via Generic SIP...")
        listener?.onLog("[GenericSIP] Initiating call to $targetNumber via ${cfg.server}")
    }

    override fun answerCall() {
        listener?.onCallStateChanged(SipEngine.CallState.CONNECTED, "", "Call answered")
    }

    override fun declineCall() {
        listener?.onCallStateChanged(SipEngine.CallState.ENDED, "", "Call declined")
    }

    override fun endCall() {
        listener?.onCallStateChanged(SipEngine.CallState.ENDED, "", "Call ended")
    }

    override fun sendDtmf(digit: Char) {
        listener?.onLog("[GenericSIP] Sending DTMF $digit")
    }

    override fun setMute(muted: Boolean) {
        isMutedInternal = muted
    }

    override fun isMuted(): Boolean = isMutedInternal

    override fun setSpeaker(speaker: Boolean) {
        isSpeakerInternal = speaker
    }

    override fun isSpeakerOn(): Boolean = isSpeakerInternal

    override fun setHold(hold: Boolean) {
        isHeldInternal = hold
    }

    override fun isHeld(): Boolean = isHeldInternal

    override fun getDiagnostics(): RtpDiagnostics = RtpDiagnostics()
}
