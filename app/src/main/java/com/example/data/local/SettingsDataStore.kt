package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.RemoteCommand
import com.example.model.RoutineStep
import com.example.model.TvAppShortcut
import com.example.model.TvRoutine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "universal_remote_settings")

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val HAPTIC_ENABLED = booleanPreferencesKey("haptic_enabled")
        val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val NOTIFICATION_REMOTE = booleanPreferencesKey("notification_remote")
        val LANGUAGE = stringPreferencesKey("language")
        val CUSTOM_ROUTINES = stringPreferencesKey("custom_routines")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val theme = prefs[Keys.THEME_MODE]?.let { name ->
            AppThemeMode.entries.firstOrNull { it.name == name }
        } ?: AppThemeMode.DARK

        val lang = prefs[Keys.LANGUAGE]?.let { code ->
            AppLanguage.entries.firstOrNull { it.code == code }
        } ?: AppLanguage.PT

        AppSettings(
            themeMode = theme,
            hapticEnabled = prefs[Keys.HAPTIC_ENABLED] ?: true,
            soundEnabled = prefs[Keys.SOUND_ENABLED] ?: true,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            notificationRemoteEnabled = prefs[Keys.NOTIFICATION_REMOTE] ?: false,
            language = lang,
        )
    }

    val customRoutinesFlow: Flow<List<TvRoutine>> = context.settingsDataStore.data.map { prefs ->
        decodeRoutines(prefs[Keys.CUSTOM_ROUTINES].orEmpty())
    }

    suspend fun saveCustomRoutines(routines: List<TvRoutine>) {
        val customOnly = routines.filter { it.isCustom }
        context.settingsDataStore.edit {
            it[Keys.CUSTOM_ROUTINES] = encodeRoutines(customOnly)
        }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setHapticEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.HAPTIC_ENABLED] = enabled }
    }

    suspend fun setSoundEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SOUND_ENABLED] = enabled }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun setNotificationRemoteEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.NOTIFICATION_REMOTE] = enabled }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    companion object {
        fun encodeRoutines(routines: List<TvRoutine>): String {
            val arr = JSONArray()
            for (r in routines) {
                val stepsArr = JSONArray()
                for (step in r.steps) {
                    val sObj = JSONObject()
                    when (step) {
                        is RoutineStep.SendCommand -> {
                            sObj.put("type", "cmd")
                            sObj.put("cmd", step.command.name)
                            sObj.put("repeat", step.repeat)
                        }
                        is RoutineStep.LaunchApp -> {
                            sObj.put("type", "app")
                            sObj.put("appId", step.shortcut.id)
                            sObj.put("appName", step.shortcut.name)
                            sObj.put("pkg", step.shortcut.packageOrAppId)
                        }
                        is RoutineStep.StartSleepTimer -> {
                            sObj.put("type", "timer")
                            sObj.put("minutes", step.minutes)
                        }
                    }
                    stepsArr.put(sObj)
                }
                val rObj = JSONObject().apply {
                    put("id", r.id)
                    put("name", r.name)
                    put("subtitle", r.subtitle)
                    put("iconKey", r.iconKey)
                    put("steps", stepsArr)
                }
                arr.put(rObj)
            }
            return arr.toString()
        }

        fun decodeRoutines(raw: String): List<TvRoutine> {
            if (raw.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = mutableListOf<TvRoutine>()
                for (i in 0 until arr.length()) {
                    val rObj = arr.optJSONObject(i) ?: continue
                    val stepsArr = rObj.optJSONArray("steps") ?: JSONArray()
                    val steps = mutableListOf<RoutineStep>()
                    for (j in 0 until stepsArr.length()) {
                        val sObj = stepsArr.optJSONObject(j) ?: continue
                        when (sObj.optString("type")) {
                            "cmd" -> {
                                val cmd = runCatching { RemoteCommand.valueOf(sObj.optString("cmd")) }.getOrNull()
                                if (cmd != null) steps.add(RoutineStep.SendCommand(cmd, sObj.optInt("repeat", 1)))
                            }
                            "app" -> {
                                val id = sObj.optString("appId")
                                val name = sObj.optString("appName")
                                val pkg = sObj.optString("pkg")
                                if (id.isNotBlank() && name.isNotBlank()) {
                                    steps.add(RoutineStep.LaunchApp(TvAppShortcut(id, name, pkg)))
                                }
                            }
                            "timer" -> {
                                val mins = sObj.optInt("minutes", 0)
                                if (mins > 0) steps.add(RoutineStep.StartSleepTimer(mins))
                            }
                        }
                    }
                    if (steps.isNotEmpty()) {
                        out.add(
                            TvRoutine(
                                id = rObj.optString("id"),
                                name = rObj.optString("name"),
                                subtitle = rObj.optString("subtitle"),
                                iconKey = rObj.optString("iconKey", "star"),
                                steps = steps,
                                isCustom = true,
                            )
                        )
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
}
