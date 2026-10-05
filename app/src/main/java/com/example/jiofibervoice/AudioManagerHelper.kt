package com.example.jiofibervoice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log

enum class AudioRoute {
    EARPIECE,
    SPEAKER,
    BLUETOOTH,
    WIRED_HEADSET
}

/**
 * Manages Android AudioFocus, voice communication mode, and dynamic audio routing.
 */
class AudioManagerHelper(private val context: Context) {

    companion object {
        private const val TAG = "AudioManagerHelper"
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var originalMode: Int = AudioManager.MODE_NORMAL
    private var originalSpeakerphoneOn: Boolean = false
    private var isCallActive = false

    var isFocusGranted: Boolean = false
        private set

    var currentRoute: AudioRoute = AudioRoute.EARPIECE
        private set

    /**
     * Call when a call starts (outgoing or answered). Requests audio focus and sets MODE_IN_COMMUNICATION.
     */
    fun startCallAudio(useSpeaker: Boolean = false) {
        if (isCallActive) return
        isCallActive = true

        originalMode = audioManager.mode
        originalSpeakerphoneOn = audioManager.isSpeakerphoneOn

        requestAudioFocus()

        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            setSpeakerphone(useSpeaker)
        } catch (e: Exception) {
            Log.w(TAG, "Error setting audio mode: ${e.message}")
        }
    }

    /**
     * Call when a call ends. Restores original mode and abandons audio focus.
     */
    fun stopCallAudio() {
        if (!isCallActive) return
        isCallActive = false

        try {
            stopBluetoothSco()
            audioManager.isSpeakerphoneOn = originalSpeakerphoneOn
            audioManager.mode = originalMode
        } catch (e: Exception) {
            Log.w(TAG, "Error resetting audio mode: ${e.message}")
        }

        abandonAudioFocus()
        currentRoute = AudioRoute.EARPIECE
    }

    fun setSpeakerphone(on: Boolean) {
        try {
            if (on) {
                stopBluetoothSco()
                audioManager.isSpeakerphoneOn = true
                currentRoute = AudioRoute.SPEAKER
            } else {
                audioManager.isSpeakerphoneOn = false
                currentRoute = if (audioManager.isBluetoothScoOn) AudioRoute.BLUETOOTH else AudioRoute.EARPIECE
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error setting speakerphone: ${e.message}")
        }
    }

    fun setBluetooth(on: Boolean) {
        try {
            if (on) {
                audioManager.isSpeakerphoneOn = false
                startBluetoothSco()
                currentRoute = AudioRoute.BLUETOOTH
            } else {
                stopBluetoothSco()
                currentRoute = if (audioManager.isSpeakerphoneOn) AudioRoute.SPEAKER else AudioRoute.EARPIECE
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error setting bluetooth: ${e.message}")
        }
    }

    private fun startBluetoothSco() {
        try {
            audioManager.startBluetoothSco()
            audioManager.isBluetoothScoOn = true
        } catch (e: Exception) {
            Log.w(TAG, "Error starting Bluetooth SCO: ${e.message}")
        }
    }

    private fun stopBluetoothSco() {
        try {
            if (audioManager.isBluetoothScoOn) {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping Bluetooth SCO: ${e.message}")
        }
    }

    private fun requestAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val playbackAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(playbackAttributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { focusChange ->
                        Log.d(TAG, "Audio focus changed: $focusChange")
                    }
                    .build()

                val res = audioManager.requestAudioFocus(audioFocusRequest!!)
                isFocusGranted = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            } else {
                @Suppress("DEPRECATION")
                val res = audioManager.requestAudioFocus(
                    { focusChange -> Log.d(TAG, "Audio focus changed: $focusChange") },
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
                isFocusGranted = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            }
        } catch (e: Exception) {
            isFocusGranted = false
            Log.w(TAG, "Error requesting audio focus: ${e.message}")
        }
    }

    private fun abandonAudioFocus() {
        try {
            isFocusGranted = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error abandoning audio focus: ${e.message}")
        }
    }
}
