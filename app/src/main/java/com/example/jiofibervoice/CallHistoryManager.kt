package com.example.jiofibervoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class CallType {
    OUTGOING,
    INCOMING,
    MISSED,
    REJECTED
}

data class CallRecord(
    val id: String = UUID.randomUUID().toString(),
    val number: String,
    val name: String? = null,
    val type: CallType,
    val timestamp: Long = System.currentTimeMillis(),
    val durationSec: Long = 0L
)

/**
 * Local persistent storage for recent calls (Recents screen).
 */
class CallHistoryManager(private val context: Context) {
    companion object {
        private const val PREFS_NAME = "voice_dialer_call_history"
        private const val KEY_RECORDS = "records_json"
        private const val MAX_RECORDS = 200
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun getRecords(): List<CallRecord> {
        val jsonStr = prefs.getString(KEY_RECORDS, null) ?: return emptyList()
        val list = mutableListOf<CallRecord>()
        try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val typeStr = obj.optString("type", CallType.OUTGOING.name)
                val type = try {
                    CallType.valueOf(typeStr)
                } catch (_: Exception) {
                    CallType.OUTGOING
                }
                list.add(
                    CallRecord(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        number = obj.optString("number", ""),
                        name = if (obj.has("name") && !obj.isNull("name")) obj.getString("name") else null,
                        type = type,
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        durationSec = obj.optLong("durationSec", 0L)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    @Synchronized
    fun addRecord(record: CallRecord) {
        val current = getRecords().toMutableList()
        current.add(0, record)
        val trimmed = if (current.size > MAX_RECORDS) current.subList(0, MAX_RECORDS) else current

        val arr = JSONArray()
        for (rec in trimmed) {
            val obj = JSONObject()
            obj.put("id", rec.id)
            obj.put("number", rec.number)
            if (rec.name != null) obj.put("name", rec.name)
            obj.put("type", rec.type.name)
            obj.put("timestamp", rec.timestamp)
            obj.put("durationSec", rec.durationSec)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    @Synchronized
    fun clearHistory() {
        prefs.edit().remove(KEY_RECORDS).apply()
    }

    @Synchronized
    fun deleteRecord(id: String) {
        val current = getRecords().filter { it.id != id }
        val arr = JSONArray()
        for (rec in current) {
            val obj = JSONObject()
            obj.put("id", rec.id)
            obj.put("number", rec.number)
            if (rec.name != null) obj.put("name", rec.name)
            obj.put("type", rec.type.name)
            obj.put("timestamp", rec.timestamp)
            obj.put("durationSec", rec.durationSec)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }
}
