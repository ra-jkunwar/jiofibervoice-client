package com.example.jiofibervoice

import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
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
 * Unified call history manager reading system call logs (Jio, SIM, all phone dialers)
 * merged with app-specific call records.
 */
class CallHistoryManager(private val context: Context) {
    companion object {
        private const val PREFS_NAME = "voice_dialer_call_history"
        private const val KEY_RECORDS = "records_json"
        private const val MAX_RECORDS = 200
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasCallLogPermission(): Boolean {
        return context.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Reads system call log records from android.provider.CallLog.Calls.
     */
    private fun getSystemCallRecords(): List<CallRecord> {
        if (!hasCallLogPermission()) return emptyList()

        val list = mutableListOf<CallRecord>()
        val uri = CallLog.Calls.CONTENT_URI
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )
        val sortOrder = "${CallLog.Calls.DATE} DESC"

        try {
            val cursor = context.contentResolver.query(uri, projection, null, null, sortOrder)
            cursor?.use {
                val idIdx = it.getColumnIndex(CallLog.Calls._ID)
                val numIdx = it.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = it.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = it.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = it.getColumnIndex(CallLog.Calls.DATE)
                val durIdx = it.getColumnIndex(CallLog.Calls.DURATION)

                var count = 0
                while (it.moveToNext() && count < MAX_RECORDS) {
                    val id = if (idIdx >= 0) it.getString(idIdx) ?: "" else ""
                    val number = if (numIdx >= 0) it.getString(numIdx) ?: "" else ""
                    val name = if (nameIdx >= 0) it.getString(nameIdx) else null
                    val rawType = if (typeIdx >= 0) it.getInt(typeIdx) else CallLog.Calls.OUTGOING_TYPE
                    val date = if (dateIdx >= 0) it.getLong(dateIdx) else System.currentTimeMillis()
                    val duration = if (durIdx >= 0) it.getLong(durIdx) else 0L

                    val callType = when (rawType) {
                        CallLog.Calls.INCOMING_TYPE -> CallType.INCOMING
                        CallLog.Calls.OUTGOING_TYPE -> CallType.OUTGOING
                        CallLog.Calls.MISSED_TYPE -> CallType.MISSED
                        CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> CallType.REJECTED
                        else -> CallType.OUTGOING
                    }

                    if (number.isNotBlank()) {
                        list.add(
                            CallRecord(
                                id = "sys_$id",
                                number = number,
                                name = name,
                                type = callType,
                                timestamp = date,
                                durationSec = duration
                            )
                        )
                        count++
                    }
                }
            }
        } catch (_: Exception) {}
        return list
    }

    /**
     * Reads locally cached app records.
     */
    private fun getInternalRecords(): List<CallRecord> {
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

    /**
     * Returns unified call records: merges system call history with app-internal records,
     * sorted by timestamp descending.
     */
    @Synchronized
    fun getRecords(): List<CallRecord> {
        val systemRecords = getSystemCallRecords()
        val internalRecords = getInternalRecords()

        if (systemRecords.isEmpty()) {
            return internalRecords
        }

        val combined = mutableListOf<CallRecord>()
        combined.addAll(internalRecords)
        combined.addAll(systemRecords)

        val unique = mutableListOf<CallRecord>()
        val seen = HashSet<String>()
        combined.sortedByDescending { it.timestamp }.forEach { record ->
            val cleanNum = record.number.replace(Regex("""[^\d]"""), "").takeLast(10)
            val timeBucket = record.timestamp / 10000L
            val key = "$cleanNum-$timeBucket"
            if (cleanNum.isEmpty() || seen.add(key)) {
                unique.add(record)
            }
        }

        return if (unique.size > MAX_RECORDS) unique.subList(0, MAX_RECORDS) else unique
    }

    @Synchronized
    fun addRecord(record: CallRecord) {
        val current = getInternalRecords().toMutableList()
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
        val current = getInternalRecords().filter { it.id != id }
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
