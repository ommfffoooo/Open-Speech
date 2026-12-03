package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One completed speaking session (F2). Demo-mode sessions (no API key) are kept
 * for goal/streak tracking but flagged so score averages ignore them.
 *
 * Feature 19 ("Say it again" re-drill loop): a re-drill is a short follow-up
 * session linked to the session it corrects via [parentSessionId]; [drillIndex]
 * is the position of the drilled [com.example.ai.SentenceCorrection] in the
 * parent result (-1 for full sessions).
 *
 * Version 4 adds adaptive coaching metadata ([promptText], [framework],
 * [difficulty], [topicBucket], [missedSteps], [primaryIssue]) so Gemini can
 * review the last 4-5 sessions when crafting the next question.
 */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val timestamp: Long,
    val durationSec: Int,
    val score: Int,
    val wpm: Int,
    val pauses: Int,
    val fillers: Int,
    val accuracy: Int,
    val cefr: String,
    val promptId: String,
    val isDemo: Boolean,
    val audioPath: String? = null,
    val selfFluency: Int? = null,
    val selfPronunciation: Int? = null,
    val selfConfidence: Int? = null,
    val parentSessionId: Long? = null,
    val isRedrill: Boolean = false,
    val drillIndex: Int = -1,
    val promptText: String = "",
    val framework: String = "PREP",
    val difficulty: Int = 2,
    val topicBucket: String = "everyday life",
    val missedSteps: String = "",
    val primaryIssue: String = ""
)

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun count(): Int

    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM sessions")
    suspend fun totalDurationSec(): Long

    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM sessions WHERE epochDay = :day")
    suspend fun durationSecOn(day: Long): Long

    // NOTE: pacing/score aggregates exclude demo sessions, re-drill snippets, and
    // clips shorter than 30s — otherwise a 30-second one-sentence drill would
    // skew "Avg Pacing" and the Pacing Master badge.
    @Query("SELECT COALESCE(AVG(wpm), 0) FROM sessions WHERE isDemo = 0 AND isRedrill = 0 AND durationSec >= 30")
    suspend fun avgWpmReal(): Double

    @Query("SELECT COALESCE(AVG(score), 0) FROM sessions WHERE isDemo = 0 AND isRedrill = 0 AND durationSec >= 30")
    suspend fun avgScoreReal(): Double

    @Query("SELECT COALESCE(MAX(score), 0) FROM sessions WHERE isDemo = 0")
    suspend fun bestScoreReal(): Int

    @Query("SELECT COUNT(*) FROM sessions WHERE isDemo = 0 AND isRedrill = 0 AND durationSec >= 30 AND wpm BETWEEN 120 AND 150")
    suspend fun pacingSessionCount(): Int

    @Query("SELECT COALESCE(MAX(durationSec), 0) FROM sessions")
    suspend fun longestSessionSec(): Int

    @Query("SELECT DISTINCT epochDay FROM sessions ORDER BY epochDay DESC")
    suspend fun activeEpochDays(): List<Long>

    // Only full sessions count as a "previous attempt" — never a re-drill snippet.
    @Query("SELECT * FROM sessions WHERE promptId = :promptId AND isRedrill = 0 ORDER BY timestamp DESC LIMIT 1")
    suspend fun getPreviousSessionForPrompt(promptId: String): SessionEntity?

    @Query("UPDATE sessions SET selfFluency = :fluency, selfPronunciation = :pronunciation, selfConfidence = :confidence WHERE id = :sessionId")
    suspend fun updateSelfAssessment(sessionId: Long, fluency: Int, pronunciation: Int, confidence: Int)

    @Query("SELECT * FROM sessions ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentSessions(limit: Int): List<SessionEntity>

    /** Last N real, full speaking sessions (excludes demo & 30s re-drills) for adaptive question generation. */
    @Query("SELECT * FROM sessions WHERE isDemo = 0 AND isRedrill = 0 ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentRealSessions(limit: Int): List<SessionEntity>

    @Query("SELECT COUNT(*) FROM sessions WHERE parentSessionId = :parentId")
    suspend fun countRedrills(parentId: Long): Int

    @Query("SELECT * FROM sessions WHERE parentSessionId = :parentId ORDER BY timestamp DESC")
    suspend fun getRedrills(parentId: Long): List<SessionEntity>
}