package com.example.ai

import org.json.JSONObject

/** Speaking structure frameworks rotated across sessions so no single one dominates. */
enum class SpeakingFramework(
    val code: String,
    val fullName: String,
    val steps: List<String>,
    val anchorPhrases: List<String>
) {
    PREP(
        code = "PREP",
        fullName = "Point • Reason • Example • Point",
        steps = listOf("Point", "Reason", "Example", "Point"),
        anchorPhrases = listOf("My point is…", "Because…", "For example…", "So…")
    ),
    STAR(
        code = "STAR",
        fullName = "Situation • Task • Action • Result",
        steps = listOf("Situation", "Task", "Action", "Result"),
        anchorPhrases = listOf("The situation was…", "My task was…", "What I did was…", "As a result…")
    ),
    PPF(
        code = "PPF",
        fullName = "Past • Present • Future",
        steps = listOf("Past", "Present", "Future"),
        anchorPhrases = listOf("In the past…", "Right now…", "Going forward…")
    ),
    SPS(
        code = "SPS",
        fullName = "Situation • Problem • Solution",
        steps = listOf("Situation", "Problem", "Solution"),
        anchorPhrases = listOf("The context is…", "The core problem is…", "The best solution is…")
    );

    companion object {
        fun fromCode(raw: String?): SpeakingFramework =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: PREP
    }
}

/** Strict 4-bucket topic rotation to avoid repetitive or generic prompts. */
enum class TopicBucket(val label: String) {
    WORKPLACE("workplace"),
    EVERYDAY_LIFE("everyday life"),
    TECH_PROBLEM_SOLVING("tech/problem-solving"),
    OPINION_DEBATE("opinion/debate");

    companion object {
        fun fromLabel(raw: String?): TopicBucket =
            entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) } ?: EVERYDAY_LIFE
    }
}

/** Single fast free-tier Gemini model used for both audio coaching and prompt generation. */
enum class GeminiModelMode(
    val modelId: String,
    val shortLabel: String,
    val description: String
) {
    FLASH_LITE_3_5(
        modelId = "gemini-3.5-flash-lite",
        shortLabel = "3.5 Flash-Lite",
        description = "Fast audio & prompt coaching"
    );

    companion object {
        fun fromName(raw: String?): GeminiModelMode = FLASH_LITE_3_5
    }
}

object ModelRouter {
    const val DEFAULT_MODEL_ID = "gemini-3.5-flash-lite"

    fun resolveModelChain(
        mode: GeminiModelMode = GeminiModelMode.FLASH_LITE_3_5,
        difficulty: Int = 2,
        isRedrill: Boolean = false,
        isTextOnlyPromptRefresh: Boolean = false
    ): List<String> = listOf(DEFAULT_MODEL_ID)
}

/** AI-written speaking prompt persisted on-device so the app opens directly on the next question. */
data class AdaptivePrompt(
    val id: String,
    val text: String,
    val framework: SpeakingFramework,
    val difficulty: Int,
    val whyYouGotThis: String,
    val topicBucket: TopicBucket,
    val isAiGenerated: Boolean = true
) {
    fun toJsonString(): String = JSONObject()
        .put("id", id)
        .put("text", text)
        .put("framework", framework.code)
        .put("difficulty", difficulty.coerceIn(1, 5))
        .put("whyYouGotThis", whyYouGotThis)
        .put("topicBucket", topicBucket.label)
        .put("isAiGenerated", isAiGenerated)
        .toString()

    companion object {
        fun fromJsonString(raw: String?): AdaptivePrompt? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val text = obj.optString("text", "").trim()
                if (text.isEmpty()) return null
                AdaptivePrompt(
                    id = obj.optString("id", "ai_${System.currentTimeMillis()}"),
                    text = text,
                    framework = SpeakingFramework.fromCode(obj.optString("framework")),
                    difficulty = obj.optInt("difficulty", 2).coerceIn(1, 5),
                    whyYouGotThis = obj.optString("whyYouGotThis", "Tailored to your recent speaking sessions."),
                    topicBucket = TopicBucket.fromLabel(obj.optString("topicBucket")),
                    isAiGenerated = obj.optBoolean("isAiGenerated", true)
                )
            }.getOrNull()
        }
    }
}

object AdaptiveEngine {

    fun difficultyDescription(level: Int): String = when (level.coerceIn(1, 5)) {
        1 -> "easy personal facts"
        2 -> "describing a routine or an event"
        3 -> "opinions with reasons"
        4 -> "analysis and trade-offs"
        else -> "debates and hypotheticals"
    }

    fun updateDifficulty(
        currentDifficulty: Int,
        strongStreak: Int,
        score: Int,
        accuracy: Int,
        fillers: Int,
        missedStepCount: Int
    ): Pair<Int, Int> {
        val level = currentDifficulty.coerceIn(1, 5)
        val isStrong = score >= 82 && accuracy >= 88 && fillers <= 2 && missedStepCount == 0
        val isRough = score < 68 || accuracy < 78 || fillers >= 6 || missedStepCount >= 2

        return when {
            isRough -> (level - 1).coerceAtLeast(1) to 0
            isStrong -> {
                val nextStreak = strongStreak + 1
                if (nextStreak >= 3) (level + 1).coerceAtMost(5) to 0 else level to nextStreak
            }
            else -> level to 0
        }
    }

    fun pickNextFramework(
        recentFrameworksNewestFirst: List<String>,
        missedCountByFramework: Map<SpeakingFramework, Int>
    ): SpeakingFramework {
        val lastCode = recentFrameworksNewestFirst.firstOrNull()
        val eligible = SpeakingFramework.entries.filter {
            !it.code.equals(lastCode, ignoreCase = true)
        }
        val maxMissed = eligible.maxOfOrNull { missedCountByFramework[it] ?: 0 } ?: 0
        if (maxMissed > 0) {
            val mostMissed = eligible.filter { (missedCountByFramework[it] ?: 0) == maxMissed }
            if (mostMissed.size == 1) return mostMissed.first()
            return leastRecentlyUsed(mostMissed, recentFrameworksNewestFirst)
        }
        return leastRecentlyUsed(eligible, recentFrameworksNewestFirst)
    }

    private fun leastRecentlyUsed(
        candidates: List<SpeakingFramework>,
        recentNewestFirst: List<String>
    ): SpeakingFramework {
        return candidates.maxByOrNull { fw ->
            val idx = recentNewestFirst.indexOfFirst { it.equals(fw.code, ignoreCase = true) }
            if (idx == -1) Int.MAX_VALUE else idx
        } ?: SpeakingFramework.PREP
    }

    fun nextTopicBucket(lastBucketIndex: Int): Pair<TopicBucket, Int> {
        val buckets = TopicBucket.entries
        val nextIndex = (lastBucketIndex + 1).mod(buckets.size)
        return buckets[nextIndex] to nextIndex
    }
}