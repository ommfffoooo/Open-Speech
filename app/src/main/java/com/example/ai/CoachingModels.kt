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

/**
 * User-selectable Gemini model mode.
 * All three concrete models support native audio input on the Gemini API Free Tier.
 * - AUTO adjusts the model by task complexity and auto-steps down on HTTP 429 rate limits.
 * - Manual options pin a specific model first (with optional fallback handled in the service).
 */
enum class GeminiModelMode(
    val modelId: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        modelId = "auto",
        shortLabel = "Auto",
        description = "Adapts to task & free quota"
    ),
    HYDROGEN(
        modelId = "gemini-4-hydrogen",
        shortLabel = "4 Hydrogen",
        description = "Deepest coaching & rewrites"
    ),
    FLASH_3_8(
        modelId = "gemini-3.8-flash",
        shortLabel = "3.8 Flash",
        description = "Balanced audio & speed"
    ),
    FLASH_LITE_3_5(
        modelId = "gemini-3.5-flash-lite",
        shortLabel = "3.5 Lite",
        description = "Fastest • max free quota"
    );

    companion object {
        fun fromName(raw: String?): GeminiModelMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** Picks the ordered model chain to try based on user mode and task requirement. */
object ModelRouter {
    fun resolveModelChain(
        mode: GeminiModelMode,
        difficulty: Int,
        isRedrill: Boolean = false,
        isTextOnlyPromptRefresh: Boolean = false
    ): List<String> {
        return when (mode) {
            GeminiModelMode.AUTO -> when {
                // Lightweight tasks: protect free quota and keep latency instant.
                isTextOnlyPromptRefresh || isRedrill -> listOf(
                    GeminiModelMode.FLASH_LITE_3_5.modelId,
                    GeminiModelMode.FLASH_3_8.modelId
                )
                // Hard analysis / debate prompts (levels 4-5): prefer Hydrogen, step down if 429.
                difficulty >= 4 -> listOf(
                    GeminiModelMode.HYDROGEN.modelId,
                    GeminiModelMode.FLASH_3_8.modelId,
                    GeminiModelMode.FLASH_LITE_3_5.modelId
                )
                // Standard sessions (levels 1-3): start on 3.8 Flash, step down to Lite on 429.
                else -> listOf(
                    GeminiModelMode.FLASH_3_8.modelId,
                    GeminiModelMode.FLASH_LITE_3_5.modelId,
                    GeminiModelMode.HYDROGEN.modelId
                )
            }
            GeminiModelMode.HYDROGEN -> listOf(
                GeminiModelMode.HYDROGEN.modelId,
                GeminiModelMode.FLASH_3_8.modelId,
                GeminiModelMode.FLASH_LITE_3_5.modelId
            )
            GeminiModelMode.FLASH_3_8 -> listOf(
                GeminiModelMode.FLASH_3_8.modelId,
                GeminiModelMode.FLASH_LITE_3_5.modelId
            )
            GeminiModelMode.FLASH_LITE_3_5 -> listOf(
                GeminiModelMode.FLASH_LITE_3_5.modelId,
                GeminiModelMode.FLASH_3_8.modelId
            )
        }
    }
}

/**
 * One active speaking prompt—either AI-written by Gemini or wrapped from
 * [PromptLibrary] when offline/timed out. Persisted on-device so the app
 * opens directly on the next prepared question.
 */
data class AdaptivePrompt(
    val id: String,
    val text: String,
    val framework: SpeakingFramework,
    val difficulty: Int,
    val whyYouGotThis: String,
    val topicBucket: TopicBucket,
    val isAiGenerated: Boolean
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

        /** Wraps one of the 54 fixed prompts from [PromptLibrary] as offline/timeout fallback. */
        fun fromLibraryFallback(
            prompt: PracticePrompt,
            framework: SpeakingFramework,
            difficulty: Int,
            topicBucket: TopicBucket,
            why: String = "Offline fallback from your practice library."
        ): AdaptivePrompt = AdaptivePrompt(
            id = prompt.id,
            text = prompt.text,
            framework = framework,
            difficulty = difficulty.coerceIn(1, 5),
            whyYouGotThis = why,
            topicBucket = topicBucket,
            isAiGenerated = false
        )
    }
}

/**
 * Pure adaptive scheduling rules (unit-testable, zero Android dependencies):
 * - Difficulty (1..5): +1 after 3 consecutive strong sessions, -1 after 1 rough session.
 * - Frameworks: rotates across STAR/PREP/PPF/SPS, leaning toward missed steps while
 *   never repeating the immediately previous framework.
 * - Topic buckets: cycles strictly across the 4 buckets.
 */
object AdaptiveEngine {

    fun difficultyDescription(level: Int): String = when (level.coerceIn(1, 5)) {
        1 -> "easy personal facts"
        2 -> "describing a routine or an event"
        3 -> "opinions with reasons"
        4 -> "analysis and trade-offs"
        else -> "debates and hypotheticals"
    }

    /**
     * Computes updated `(newDifficulty, newStrongStreak)` after a completed real session.
     * - Strong session: score >= 82, accuracy >= 88, fillers <= 2, missedSteps == 0
     * - Rough session:  score < 68 or accuracy < 78 or fillers >= 6 or missedSteps >= 2
     */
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
                if (nextStreak >= 3) {
                    (level + 1).coerceAtMost(5) to 0
                } else {
                    level to nextStreak
                }
            }
            else -> level to 0
        }
    }

    /**
     * Picks the next framework so no single one dominates:
     * 1. Excludes the framework just practiced (prevents back-to-back repeats).
     * 2. Leans toward whichever remaining framework had the most missed steps recently.
     * 3. Ties break by least-recently-used order so all 4 frameworks rotate evenly.
     */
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

    /** Cycles strictly across the 4 topic buckets. Returns `(nextBucket, newIndex)`. */
    fun nextTopicBucket(lastBucketIndex: Int): Pair<TopicBucket, Int> {
        val buckets = TopicBucket.entries
        val nextIndex = (lastBucketIndex + 1).mod(buckets.size)
        return buckets[nextIndex] to nextIndex
    }
}