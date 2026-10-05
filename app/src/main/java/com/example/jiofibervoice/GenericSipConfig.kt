package com.example.jiofibervoice

import android.content.Context
import org.json.JSONObject

/**
 * Configuration model for standard / generic SIP providers.
 */
data class GenericSipConfig(
    val server: String,
    val port: Int = 5060,
    val transport: String = "TLS", // "TLS", "TCP", "UDP"
    val username: String,
    val password: String,
    val realm: String = "",
    val outboundProxy: String = "",
    val displayName: String = ""
) {
    fun toJson(): String {
        val obj = JSONObject().apply {
            put("server", server)
            put("port", port)
            put("transport", transport)
            put("username", username)
            put("password", password)
            put("realm", realm)
            put("outboundProxy", outboundProxy)
            put("displayName", displayName)
        }
        return obj.toString()
    }

    companion object {
        private const val PREFS_NAME = "voice_dialer_generic_sip"
        private const val KEY_CONFIG = "generic_sip_config_json"

        fun fromJson(jsonStr: String): GenericSipConfig? {
            return try {
                val obj = JSONObject(jsonStr)
                GenericSipConfig(
                    server = obj.optString("server", ""),
                    port = obj.optInt("port", 5060),
                    transport = obj.optString("transport", "TLS"),
                    username = obj.optString("username", ""),
                    password = obj.optString("password", ""),
                    realm = obj.optString("realm", ""),
                    outboundProxy = obj.optString("outboundProxy", ""),
                    displayName = obj.optString("displayName", "")
                )
            } catch (_: Exception) {
                null
            }
        }

        fun loadFromPrefs(context: Context): GenericSipConfig? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val jsonStr = prefs.getString(KEY_CONFIG, null) ?: return null
            return fromJson(jsonStr)
        }

        fun saveToPrefs(context: Context, config: GenericSipConfig) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_CONFIG, config.toJson()).apply()
        }

        fun clearPrefs(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().remove(KEY_CONFIG).apply()
        }
    }
}
