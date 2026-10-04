package com.example.jiofibervoice

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log

/**
 * Manages CPU partial wake-lock and high-performance Wi-Fi lock during active voice calls.
 * Ensures RTP audio processing and SIP signaling continue uninterrupted when the user
 * presses Home, switches apps, or locks the screen.
 */
class CallWakeLockHelper(private val context: Context) {

    companion object {
        private const val TAG = "CallWakeLockHelper"
    }

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Synchronized
    fun acquireLocks() {
        try {
            if (wakeLock == null) {
                wakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "VoiceDialer:CallWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(2 * 60 * 60 * 1000L) // Safety timeout 2 hours max
                Log.d(TAG, "Acquired PARTIAL_WAKE_LOCK for active call")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error acquiring wake lock: ${e.message}")
        }

        try {
            if (wifiLock == null) {
                wifiLock = wifiManager?.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "VoiceDialer:CallWifiLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
                Log.d(TAG, "Acquired WIFI_MODE_FULL_HIGH_PERF for active call")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error acquiring wifi lock: ${e.message}")
        }
    }

    @Synchronized
    fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
                Log.d(TAG, "Released PARTIAL_WAKE_LOCK")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing wake lock: ${e.message}")
        }

        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
                Log.d(TAG, "Released wifi lock")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing wifi lock: ${e.message}")
        }
    }
}
