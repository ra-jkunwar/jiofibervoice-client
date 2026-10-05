package com.example.jiofibervoice

import android.content.Context

/**
 * ProviderManager manages available VoiceProviders (Jio Fiber Voice, Generic SIP),
 * handles provider switching, persists the selected provider, and delegates
 * telephony events to the central CallController.
 */
class ProviderManager(
    private val context: Context,
    val jioProvider: JioVoiceProvider
) : VoiceProviderListener {

    companion object {
        private const val PREFS_NAME = "voice_dialer_providers"
        private const val KEY_ACTIVE_PROVIDER = "active_provider_type"
    }

    val genericProvider = GenericSipProvider(context)

    val availableProviders: List<VoiceProvider> = listOf(jioProvider, genericProvider)

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var activeProvider: VoiceProvider = jioProvider
        private set

    var listener: VoiceProviderListener? = null

    init {
        jioProvider.listener = this
        genericProvider.listener = this

        val savedType = prefs.getString(KEY_ACTIVE_PROVIDER, ProviderType.JIO_FIBER.name)
        activeProvider = if (savedType == ProviderType.GENERIC_SIP.name) {
            genericProvider
        } else {
            jioProvider
        }
    }

    fun setActiveProvider(type: ProviderType) {
        if (activeProvider.type == type) return

        activeProvider.stop()

        activeProvider = when (type) {
            ProviderType.JIO_FIBER -> jioProvider
            ProviderType.GENERIC_SIP -> genericProvider
        }

        prefs.edit().putString(KEY_ACTIVE_PROVIDER, type.name).apply()
        activeProvider.start()
    }

    // VoiceProviderListener implementation: forwards from active provider
    override fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String) {
        listener?.onRegistrationStateChanged(state, message)
    }

    override fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String) {
        listener?.onCallStateChanged(state, remoteNumber, message)
    }

    override fun onIncomingCall(callerNumber: String) {
        listener?.onIncomingCall(callerNumber)
    }

    override fun onLog(log: String) {
        listener?.onLog(log)
    }
}
