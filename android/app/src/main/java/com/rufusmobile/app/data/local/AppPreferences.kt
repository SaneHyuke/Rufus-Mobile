package com.rufusmobile.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rufusmobile.app.domain.model.VerificationResult
import com.rufusmobile.app.domain.model.WriteHistoryEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore(name = "rufus_mobile_prefs")

class AppPreferences(private val context: Context) {

    private object Keys {
        val SAVE_HISTORY = booleanPreferencesKey("save_history")
        val VERIFY_AFTER_WRITE = booleanPreferencesKey("verify_after_write")
        val HISTORY_JSON = stringPreferencesKey("history_json")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            saveHistory = prefs[Keys.SAVE_HISTORY] ?: false,
            verifyAfterWrite = prefs[Keys.VERIFY_AFTER_WRITE] ?: true
        )
    }

    val historyFlow: Flow<List<WriteHistoryEntry>> = context.dataStore.data.map { prefs ->
        parseHistory(prefs[Keys.HISTORY_JSON])
    }

    suspend fun setSaveHistory(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SAVE_HISTORY] = enabled }
    }

    suspend fun setVerifyAfterWrite(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VERIFY_AFTER_WRITE] = enabled }
    }

    suspend fun addHistoryEntry(entry: WriteHistoryEntry, saveEnabled: Boolean) {
        if (!saveEnabled) return
        context.dataStore.edit { prefs ->
            val current = parseHistory(prefs[Keys.HISTORY_JSON]).toMutableList()
            current.add(0, entry)
            val trimmed = current.take(50)
            prefs[Keys.HISTORY_JSON] = serializeHistory(trimmed)
        }
    }

    suspend fun clearHistory() {
        context.dataStore.edit { it[Keys.HISTORY_JSON] = "[]" }
    }

    private fun parseHistory(json: String?): List<WriteHistoryEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                WriteHistoryEntry(
                    id = o.optString("id"),
                    timestampMs = o.optLong("ts"),
                    imageName = o.optString("imageName"),
                    imageSizeBytes = o.optLong("imageSize"),
                    imageSha256 = o.optString("sha256").ifBlank { null },
                    deviceName = o.optString("deviceName"),
                    deviceCapacityBytes = if (o.has("deviceCap") && !o.isNull("deviceCap")) o.optLong("deviceCap") else null,
                    success = o.optBoolean("success"),
                    verification = runCatching { VerificationResult.valueOf(o.optString("verification")) }.getOrDefault(VerificationResult.NOT_REQUESTED),
                    message = o.optString("message")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeHistory(entries: List<WriteHistoryEntry>): String {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("ts", e.timestampMs)
                put("imageName", e.imageName)
                put("imageSize", e.imageSizeBytes)
                put("sha256", e.imageSha256)
                put("deviceName", e.deviceName)
                put("deviceCap", e.deviceCapacityBytes)
                put("success", e.success)
                put("verification", e.verification.name)
                put("message", e.message)
            })
        }
        return arr.toString()
    }
}

data class AppSettings(
    val saveHistory: Boolean = false,
    val verifyAfterWrite: Boolean = true
)
