package com.example.jiofibervoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceProviderContractTest {

    private class FakeVoiceProvider(
        override val id: String = "test_provider",
        override val displayName: String = "Test Provider",
        override val type: ProviderType = ProviderType.GENERIC_SIP
    ) : VoiceProvider {
        override var listener: VoiceProviderListener? = null
        var isStarted = false
        var lastCalledNumber: String? = null
        var isAnswered = false
        var isEnded = false
        var lastDtmf: Char? = null
        var muted = false
        var speaker = false
        var held = false

        override fun initialize() {}
        override fun start() { isStarted = true }
        override fun stop() { isStarted = false }
        override fun register() {}
        override fun unregister() {}
        override fun makeCall(targetNumber: String) { lastCalledNumber = targetNumber }
        override fun answerCall() { isAnswered = true }
        override fun declineCall() { isEnded = true }
        override fun endCall() { isEnded = true }
        override fun sendDtmf(digit: Char) { lastDtmf = digit }
        override fun setMute(muted: Boolean) { this.muted = muted }
        override fun isMuted(): Boolean = muted
        override fun setSpeaker(speaker: Boolean) { this.speaker = speaker }
        override fun isSpeakerOn(): Boolean = speaker
        override fun setHold(hold: Boolean) { this.held = hold }
        override fun isHeld(): Boolean = held
        override fun getDiagnostics(): RtpDiagnostics = RtpDiagnostics()
    }

    @Test
    fun testProviderLifecycleAndControls() {
        val provider = FakeVoiceProvider()
        assertFalse(provider.isStarted)

        provider.start()
        assertTrue(provider.isStarted)

        provider.makeCall("07974167979")
        assertEquals("07974167979", provider.lastCalledNumber)

        assertFalse(provider.isMuted())
        provider.setMute(true)
        assertTrue(provider.isMuted())

        assertFalse(provider.isSpeakerOn())
        provider.setSpeaker(true)
        assertTrue(provider.isSpeakerOn())

        assertFalse(provider.isHeld())
        provider.setHold(true)
        assertTrue(provider.isHeld())

        provider.sendDtmf('5')
        assertEquals('5', provider.lastDtmf)

        provider.endCall()
        assertTrue(provider.isEnded)

        provider.stop()
        assertFalse(provider.isStarted)
    }

    @Test
    fun testListenerCallbacks() {
        val provider = FakeVoiceProvider()
        var receivedRegState: SipEngine.RegistrationState? = null
        var receivedCallState: SipEngine.CallState? = null
        var receivedIncoming: String? = null
        var receivedLog: String? = null

        provider.listener = object : VoiceProviderListener {
            override fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String) {
                receivedRegState = state
            }

            override fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String) {
                receivedCallState = state
            }

            override fun onIncomingCall(callerNumber: String) {
                receivedIncoming = callerNumber
            }

            override fun onLog(log: String) {
                receivedLog = log
            }
        }

        provider.listener?.onRegistrationStateChanged(SipEngine.RegistrationState.REGISTERED, "OK")
        assertEquals(SipEngine.RegistrationState.REGISTERED, receivedRegState)

        provider.listener?.onCallStateChanged(SipEngine.CallState.CONNECTED, "07974167979", "Connected")
        assertEquals(SipEngine.CallState.CONNECTED, receivedCallState)

        provider.listener?.onIncomingCall("09876543210")
        assertEquals("09876543210", receivedIncoming)

        provider.listener?.onLog("Test Log")
        assertEquals("Test Log", receivedLog)
    }
}
