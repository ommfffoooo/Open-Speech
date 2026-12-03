package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ai.AdaptivePrompt
import com.example.ai.CefrLevel
import com.example.ai.GeminiModelMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.dataStore by preferencesDataStore("openspeech_prefs")

/** Small user settings & adaptive prompt state persisted across process death (F2, F10). */
class UserPrefs(private val context: Context) {
    private object Keys {
        val DAILY_GOAL_MINUTES = intPreferencesKey("daily_goal_minutes")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val USER_LEVEL = stringPreferencesKey("user_level")
        val SAVED_NEXT_PROMPT = stringPreferencesKey("saved_next_prompt_json")
        val CURRENT_DIFFICULTY = intPreferencesKey("current_difficulty")
        val STRONG_STREAK = intPreferencesKey("strong_streak")
        val RECENT_PROMPT_TEXTS = stringPreferencesKey("recent_prompt_texts_json")
        val LAST_TOPIC_BUCKET_INDEX = intPreferencesKey("last_topic_bucket_index")
        val MODEL_MODE = stringPreferencesKey("gemini_model_mode")
    }

    val dailyGoalMinutes: Flow<Int> =
        context.dataStore.data.map { it[Keys.DAILY_GOAL_MINUTES] ?: 15 }

    val onboardingDone: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.ONBOARDING_DONE] ?: false }

    val userLevel: Flow<CefrLevel> =
        context.dataStore.data.map { prefs ->
            runCatching { CefrLevel.valueOf(prefs[Keys.USER_LEVEL] ?: CefrLevel.B1.name) }
                .getOrDefault(CefrLevel.B1)
        }

    /** The pre-generated next prompt saved on the phone so app launch starts directly on it. */
    val savedNextPrompt: Flow<AdaptivePrompt?> =
        context.dataStore.data.map { prefs ->
            AdaptivePrompt.fromJsonString(prefs[Keys.SAVED_NEXT_PROMPT])
        }

    /** Current adaptive difficulty level (1..5). Defaults to 2 (describing a routine or event). */
    val currentDifficulty: Flow<Int> =
        context.dataStore.data.map { (it[Keys.CURRENT_DIFFICULTY] ?: 2).coerceIn(1, 5) }

    /** Count of consecutive strong sessions toward the next difficulty level-up (3 to level up). */
    val strongStreak: Flow<Int> =
        context.dataStore.data.map { (it[Keys.STRONG_STREAK] ?: 0).coerceIn(0, 3) }

    /** Last 15 asked question texts (newest first) passed to Gemini to avoid repeats. */
    val recentPromptTexts: Flow<List<String>> =
        context.dataStore.data.map { prefs ->
            parseStringList(prefs[Keys.RECENT_PROMPT_TEXTS])
        }

    val lastTopicBucketIndex: Flow<Int> =
        context.dataStore.data.map { it[Keys.LAST_TOPIC_BUCKET_INDEX] ?: -1 }

    /** Selected Gemini model strategy (defaults to Auto). */
    val modelMode: Flow<GeminiModelMode> =
        context.dataStore.data.map { prefs ->
            GeminiModelMode.fromName(prefs[Keys.MODEL_MODE])
        }

    suspend fun setDailyGoalMinutes(minutes: Int) {
        context.dataStore.edit { it[Keys.DAILY_GOAL_MINUTES] = minutes.coerceIn(1, 120) }
    }

    suspend fun setOnboardingDone() {
        context.dataStore.edit { it[Keys.ONBOARDING_DONE] = true }
    }

    suspend fun setUserLevel(level: CefrLevel) {
        context.dataStore.edit { it[Keys.USER_LEVEL] = level.name }
    }

    suspend fun saveNextPrompt(prompt: AdaptivePrompt) {
        context.dataStore.edit { it[Keys.SAVED_NEXT_PROMPT] = prompt.toJsonString() }
    }

    suspend fun saveDifficultyState(difficulty: Int, strongStreak: Int) {
        context.dataStore.edit {
            it[Keys.CURRENT_DIFFICULTY] = difficulty.coerceIn(1, 5)
            it[Keys.STRONG_STREAK] = strongStreak.coerceIn(0, 3)
        }
    }

    suspend fun appendRecentPromptText(text: String, maxHistory: Int = 15) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = parseStringList(prefs[Keys.RECENT_PROMPT_TEXTS]).toMutableList()
            current.removeAll { it.equals(cleaned, ignoreCase = true) }
            current.add(0, cleaned)
            val trimmed = current.take(maxHistory)
            val arr = JSONArray()
            trimmed.forEach { arr.put(it) }
            prefs[Keys.RECENT_PROMPT_TEXTS] = arr.toString()
        }
    }

    suspend fun setLastTopicBucketIndex(index: Int) {
        context.dataStore.edit { it[Keys.LAST_TOPIC_BUCKET_INDEX] = index }
    }

    suspend fun setModelMode(mode: GeminiModelMode) {
        context.dataStore.edit { it[Keys.MODEL_MODE] = mode.name }
    }

    private fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }
}