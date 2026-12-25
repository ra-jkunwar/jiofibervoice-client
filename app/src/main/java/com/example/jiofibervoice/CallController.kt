package com.example.jiofibervoice

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.DisconnectCause
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections

data class MicrophoneDiagnostics(
    val permissionGranted: Boolean,
    val serviceState: String,
    val audioRecordState: String,
    val audioFocusState: String,
    val audioRoute: String,
    val encoderState: String,
    val encoderFrames: Long,
    val rtpTxPackets: Long,
    val rtpRxPackets: Long
)

/**
 * Central Call Controller decoupling call logic, audio management, and telephony session
 * from MainActivity lifecycle. Survives Activity destruction, screen lock, and app switching.
 * Integrates ProviderManager while keeping existing Jio voice handling completely intact.
 */
class CallController private constructor(private val appContext: Context) : VoiceProviderListener, ConferenceStateListener {

    companion object {
        @Volatile
        private var instance: CallController? = null

        fun getInstance(context: Context): CallController {
            return instance ?: synchronized(this) {
                instance ?: CallController(context.applicationContext).also { instance = it }
            }
        }
    }

    // Telephony Providers
    val jioProvider = JioVoiceProvider(appContext, SipEngine(appContext))
    val providerManager = ProviderManager(appContext, jioProvider)

    // Legacy direct accessor for backward compatibility
    val sipEngine: SipEngine
        get() = jioProvider.sipEngine

    val activeProvider: VoiceProvider
        get() = providerManager.activeProvider

    val callHistory = CallHistoryManager(appContext)
    val contacts = ContactsManager(appContext)
    val audioManagerHelper = AudioManagerHelper(appContext)
    val wakeLockHelper = CallWakeLockHelper(appContext)

    private val mainHandler = Handler(Looper.getMainLooper())
    private var callStartTimeMs = 0L

    // Observable StateFlows
    private val _callState = MutableStateFlow(SipEngine.CallState.IDLE)
    val callState: StateFlow<SipEngine.CallState> = _callState.asStateFlow()

    private val _registrationState = MutableStateFlow(SipEngine.RegistrationState.UNREGISTERED)
    val registrationState: StateFlow<SipEngine.RegistrationState> = _registrationState.asStateFlow()

    private val _activeRemoteNumber = MutableStateFlow("")
    val activeRemoteNumber: StateFlow<String> = _activeRemoteNumber.asStateFlow()

    private val _activeCallerName = MutableStateFlow<String?>(null)
    val activeCallerName: StateFlow<String?> = _activeCallerName.asStateFlow()

    private val _callDurationSec = MutableStateFlow(0L)
    val callDurationSec: StateFlow<Long> = _callDurationSec.asStateFlow()

    private val _audioRoute = MutableStateFlow(AudioRoute.EARPIECE)
    val audioRoute: StateFlow<AudioRoute> = _audioRoute.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isSpeakerOn = MutableStateFlow(false)
    val isSpeakerOn: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

    private val _isHeld = MutableStateFlow(false)
    val isHeld: StateFlow<Boolean> = _isHeld.asStateFlow()

    // Multi-party / Conference StateFlows
    private val _hasSecondaryCall = MutableStateFlow(false)
    val hasSecondaryCall: StateFlow<Boolean> = _hasSecondaryCall.asStateFlow()

    private val _secondaryRemoteNumber = MutableStateFlow("")
    val secondaryRemoteNumber: StateFlow<String> = _secondaryRemoteNumber.asStateFlow()

    private val _secondaryCallerName = MutableStateFlow<String?>(null)
    val secondaryCallerName: StateFlow<String?> = _secondaryCallerName.asStateFlow()

    private val _secondaryCallState = MutableStateFlow(SipEngine.CallState.IDLE)
    val secondaryCallState: StateFlow<SipEngine.CallState> = _secondaryCallState.asStateFlow()

    private val _isConferenceActive = MutableStateFlow(false)
    val isConferenceActive: StateFlow<Boolean> = _isConferenceActive.asStateFlow()

    private val _activeLineIndex = MutableStateFlow(0)
    val activeLineIndex: StateFlow<Int> = _activeLineIndex.asStateFlow()

    private val _rtpDiagnostics = MutableStateFlow(activeProvider.getDiagnostics())
    val rtpDiagnostics: StateFlow<RtpDiagnostics> = _rtpDiagnostics.asStateFlow()

    private val logList = Collections.synchronizedList(mutableListOf<String>())
    private val _sipLogs = MutableStateFlow<List<String>>(emptyList())
    val sipLogs: StateFlow<List<String>> = _sipLogs.asStateFlow()

    var onCallStateListener: ((SipEngine.CallState, String, String) -> Unit)? = null
    var onIncomingCallListener: ((String) -> Unit)? = null

    private var currentCallDirection = CallType.OUTGOING

    private val callTimerRunnable = object : Runnable {
        override fun run() {
            if (_callState.value == SipEngine.CallState.CONNECTED && callStartTimeMs > 0L) {
                val elapsed = (System.currentTimeMillis() - callStartTimeMs) / 1000
                _callDurationSec.value = elapsed
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val telemetryPollRunnable = object : Runnable {
        override fun run() {
            _rtpDiagnostics.value = activeProvider.getDiagnostics()
            if (_callState.value in listOf(SipEngine.CallState.CALLING, SipEngine.CallState.RINGING, SipEngine.CallState.CONNECTED)) {
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    init {
        providerManager.listener = this
        jioProvider.sipEngine.listener = object : SipEngine.SipEventListener {
            override fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String) {
                jioProvider.onRegistrationStateChanged(state, message)
            }
            override fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String) {
                jioProvider.onCallStateChanged(state, remoteNumber, message)
            }
            override fun onIncomingCall(callerNumber: String) {
                jioProvider.onIncomingCall(callerNumber)
            }
            override fun onSipLog(log: String) {
                jioProvider.onSipLog(log)
            }
            override fun onConferenceStateChanged(
                hasSecondary: Boolean,
                secondaryNumber: String,
                secondaryState: SipEngine.CallState,
                isConference: Boolean,
                activeLine: Int
            ) {
                this@CallController.onConferenceStateChanged(
                    hasSecondary, secondaryNumber, secondaryState, isConference, activeLine
                )
            }
        }
    }

    fun ensureConnected(currentIp: String? = null) {
        if (activeProvider.type != ProviderType.JIO_FIBER) return
        val cfg = SipConfig.loadFromPrefs(appContext) ?: return
        sipEngine.ensureConnected(cfg, currentIp)
    }

    fun forceReconnect(reason: String = "Manual reconnect") {
        if (activeProvider.type != ProviderType.JIO_FIBER) {
            activeProvider.start()
            return
        }
        sipEngine.forceReconnect(reason)
    }

    fun addCall(targetNumber: String) {
        val clean = targetNumber.trim()
        if (clean.isEmpty()) return
        jioProvider.addCall(clean)
    }

    fun swapCalls() {
        jioProvider.swapCalls()
    }

    fun mergeConference() {
        jioProvider.mergeConference()
    }

    fun endSecondaryCall() {
        jioProvider.endSecondaryCall()
    }

    override fun onConferenceStateChanged(
        hasSecondary: Boolean,
        secondaryNumber: String,
        secondaryState: SipEngine.CallState,
        isConference: Boolean,
        activeLine: Int
    ) {
        mainHandler.post {
            _hasSecondaryCall.value = hasSecondary
            _secondaryRemoteNumber.value = secondaryNumber
            _secondaryCallerName.value = if (secondaryNumber.isNotBlank()) contacts.resolveContactName(secondaryNumber) else null
            _secondaryCallState.value = secondaryState
            _isConferenceActive.value = isConference
            _activeLineIndex.value = activeLine
        }
    }

    fun startCall(targetNumber: String) {
        val clean = targetNumber.trim()
        if (clean.isEmpty()) return

        currentCallDirection = CallType.OUTGOING
        _activeRemoteNumber.value = clean
        _activeCallerName.value = contacts.resolveContactName(clean)
        _callDurationSec.value = 0L
        callStartTimeMs = 0L

        wakeLockHelper.acquireLocks()
        audioManagerHelper.startCallAudio(useSpeaker = _isSpeakerOn.value)
        promoteServiceForCall(clean, SipEngine.CallState.CALLING)

        activeProvider.makeCall(clean)
        mainHandler.post(telemetryPollRunnable)
    }

    fun answerCall() {
        audioManagerHelper.startCallAudio(useSpeaker = _isSpeakerOn.value)
        wakeLockHelper.acquireLocks()
        promoteServiceForCall(_activeRemoteNumber.value, SipEngine.CallState.CONNECTED)
        activeProvider.answerCall()
        mainHandler.post(telemetryPollRunnable)
    }

    private fun promoteServiceForCall(remoteNum: String, state: SipEngine.CallState) {
        try {
            val intent = Intent(appContext, SipService::class.java).apply {
                action = SipService.ACTION_PROMOTE_CALL
                putExtra("EXTRA_REMOTE_NUMBER", remoteNum)
                putExtra("EXTRA_CALL_STATE", state.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    appContext.startForegroundService(intent)
                } catch (_: Exception) {
                    appContext.startService(intent)
                }
            } else {
                appContext.startService(intent)
            }
        } catch (e: Exception) {
            Log.w("CallController", "Failed to promote service for call: ${e.message}")
        }
    }

    fun declineCall() {
        recordCall(CallType.REJECTED, _activeRemoteNumber.value, _activeCallerName.value, 0L)
        activeProvider.declineCall()
        cleanupCall()
    }

    fun endCall() {
        val duration = _callDurationSec.value
        if (_hasSecondaryCall.value) {
            jioProvider.endSecondaryCall()
        }
        recordCall(currentCallDirection, _activeRemoteNumber.value, _activeCallerName.value, duration)
        activeProvider.endCall()
        cleanupCall()
    }

    fun toggleMute(): Boolean {
        val newMute = !activeProvider.isMuted()
        activeProvider.setMute(newMute)
        _isMuted.value = newMute
        return newMute
    }

    fun toggleSpeaker(): Boolean {
        val newSpeaker = !activeProvider.isSpeakerOn()
        activeProvider.setSpeaker(newSpeaker)
        audioManagerHelper.setSpeakerphone(newSpeaker)
        _isSpeakerOn.value = newSpeaker
        _audioRoute.value = audioManagerHelper.currentRoute
        return newSpeaker
    }

    fun toggleHold(): Boolean {
        val newHold = !activeProvider.isHeld()
        activeProvider.setHold(newHold)
        _isHeld.value = newHold
        return newHold
    }

    fun sendDtmf(digit: Char) {
        activeProvider.sendDtmf(digit)
    }

    private fun cleanupCall() {
        callStartTimeMs = 0L
        mainHandler.removeCallbacks(callTimerRunnable)
        wakeLockHelper.releaseLocks()
        audioManagerHelper.stopCallAudio()
        try {
            VoiceConnectionService.currentConnection?.let {
                it.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                it.destroy()
            }
        } catch (_: Exception) {}
        _isMuted.value = false
        _isHeld.value = false
        _callDurationSec.value = 0L
    }

    private fun recordCall(type: CallType, number: String, name: String?, durationSec: Long) {
        if (number.isNotBlank()) {
            callHistory.addRecord(
                CallRecord(
                    number = number,
                    name = name,
                    type = type,
                    timestamp = System.currentTimeMillis(),
                    durationSec = durationSec
                )
            )
        }
    }

    // VoiceProviderListener Implementation
    override fun onRegistrationStateChanged(state: SipEngine.RegistrationState, message: String) {
        mainHandler.post {
            _registrationState.value = state
        }
    }

    override fun onCallStateChanged(state: SipEngine.CallState, remoteNumber: String, message: String) {
        mainHandler.post {
            _callState.value = state
            if (remoteNumber.isNotBlank()) {
                _activeRemoteNumber.value = remoteNumber
                _activeCallerName.value = contacts.resolveContactName(remoteNumber)
            }

            when (state) {
                SipEngine.CallState.CONNECTED -> {
                    if (callStartTimeMs == 0L) {
                        callStartTimeMs = System.currentTimeMillis()
                        mainHandler.post(callTimerRunnable)
                    }
                    try {
                        VoiceConnectionService.currentConnection?.setActive()
                    } catch (_: Exception) {}
                }
                SipEngine.CallState.ENDED, SipEngine.CallState.IDLE -> {
                    cleanupCall()
                }
                else -> {}
            }

            onCallStateListener?.invoke(state, remoteNumber, message)
        }
    }

    fun getMicrophoneDiagnostics(): MicrophoneDiagnostics {
        val hasMicPermission = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val sState = if (SipService.isServiceRunning) {
            if (SipService.isMicrophoneFgsActive) "FOREGROUND (phoneCall|microphone)"
            else "FOREGROUND (phoneCall)"
        } else "STOPPED"

        val arState = when (_callState.value) {
            SipEngine.CallState.CONNECTED -> "ACTIVE"
            SipEngine.CallState.CALLING, SipEngine.CallState.RINGING -> "INITIALIZING"
            else -> "IDLE"
        }

        val encState = when (_callState.value) {
            SipEngine.CallState.CONNECTED -> "STREAMING"
            else -> "IDLE"
        }

        val diag = _rtpDiagnostics.value
        return MicrophoneDiagnostics(
            permissionGranted = hasMicPermission,
            serviceState = sState,
            audioRecordState = arState,
            audioFocusState = if (audioManagerHelper.isFocusGranted) "GAINED" else "NONE",
            audioRoute = audioManagerHelper.currentRoute.name,
            encoderState = encState,
            encoderFrames = diag.txPackets,
            rtpTxPackets = diag.txPackets,
            rtpRxPackets = diag.rxPackets
        )
    }

    override fun onIncomingCall(callerNumber: String) {
        mainHandler.post {
            currentCallDirection = CallType.INCOMING
            _activeRemoteNumber.value = callerNumber
            _activeCallerName.value = contacts.resolveContactName(callerNumber)
            _callState.value = SipEngine.CallState.RINGING
            wakeLockHelper.acquireLocks()
            onIncomingCallListener?.invoke(callerNumber)
        }
    }

    override fun onLog(log: String) {
        logList.add(log)
        while (logList.size > 500) {
            logList.removeAt(0)
        }
        mainHandler.post {
            _sipLogs.value = synchronized(logList) { logList.toList() }
        }
    }

    fun clearLogs() {
        logList.clear()
        _sipLogs.value = emptyList()
    }
}
