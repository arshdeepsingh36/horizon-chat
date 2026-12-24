package com.chatapp.horizon.utils

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class CallLogEntry(
    val id: Long,
    val partnerId: Int,
    val partnerName: String,
    val partnerAvatar: String?,
    val isVideo: Boolean,
    val direction: String, // "OUTGOING", "INCOMING", "MISSED", "DECLINED"
    val durationSec: Int,
    val timestampMs: Long
)

object CallLogHelper {
    private const val PREFS_NAME = "horizon_call_logs"
    private const val KEY_LOGS = "logs_json"
    private const val MAX_LOGS = 100

    fun addLog(
        context: Context,
        partnerId: Int,
        partnerName: String,
        partnerAvatar: String?,
        isVideo: Boolean,
        direction: String,
        durationSec: Int,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LOGS, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val entry = JSONObject().apply {
            put("id", timestampMs)
            put("partnerId", partnerId)
            put("partnerName", partnerName)
            put("partnerAvatar", partnerAvatar ?: "")
            put("isVideo", isVideo)
            put("direction", direction)
            put("durationSec", durationSec)
            put("timestampMs", timestampMs)
        }
        val next = JSONArray()
        next.put(entry)
        for (i in 0 until minOf(arr.length(), MAX_LOGS - 1)) {
            next.put(arr.get(i))
        }
        prefs.edit().putString(KEY_LOGS, next.toString()).apply()
    }

    fun getLogs(context: Context): List<CallLogEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LOGS, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val list = mutableListOf<CallLogEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(
                CallLogEntry(
                    id = obj.optLong("id", 0L),
                    partnerId = obj.optInt("partnerId", 0),
                    partnerName = obj.optString("partnerName", "User"),
                    partnerAvatar = obj.optString("partnerAvatar", "").takeIf { it.isNotEmpty() },
                    isVideo = obj.optBoolean("isVideo", false),
                    direction = obj.optString("direction", "OUTGOING"),
                    durationSec = obj.optInt("durationSec", 0),
                    timestampMs = obj.optLong("timestampMs", 0L)
                )
            )
        }
        return list
    }

    fun clearLogs(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOGS)
            .apply()
    }

    fun formatDuration(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun buildChatCallSummary(isVideo: Boolean, direction: String, durationSec: Int): String {
        val kind = if (isVideo) "Video call" else "Voice call"
        return when {
            direction == "MISSED" -> "Missed ${kind.lowercase()}"
            direction == "DECLINED" -> "Declined ${kind.lowercase()}"
            durationSec > 0 -> "$kind • ${formatDuration(durationSec)}"
            else -> "$kind • No answer"
        }
    }
}
