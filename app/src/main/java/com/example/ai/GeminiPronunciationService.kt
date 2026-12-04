package com.example.ai

import android.util.Base64
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class PhoneticTip(
    val word: String,
    val phonetic: String,
    val issue: String,
    val tip: String
)

/**
 * Feature 19 ("Say it again" re-drill loop, Lyster & Saito 2010): one spoken
 * grammar/word-choice error as an eliciting prompt — the learner's own sentence,
 * the minimal correction, and the one-line rule behind it.
 */
data class SentenceCorrection(
    val ownSentence: String,
    val correctedSentence: String,
    val rule: String
)

/** Layer 1 of the "How to improve" card: direct side-by-side phrasing upgrade. */
data class DirectFix(
    val youSaid: String,
    val sayInstead: String
)

/** Layer 2 of the "How to improve" card: two-tier rewrites of the learner's real answer. */
data class BetterVersions(
    val natural: String = "",
    val polished: String = ""
)

/** Structure adherence check against the active speaking framework (STAR/PREP/PPF/SPS). */
data class FrameworkCheck(
    val framework: String = "PREP",
    val coveredSteps: List<String> = emptyList(),
    val missedSteps: List<String> = emptyList()
)

/** Four high-impact delivery metrics beyond raw WPM/filler counts. */
data class ExtraSpeechMetrics(
    val answerFirstDirect: Boolean = true,
    val answerFirstNote: String = "",
    val signpostingUsed: Boolean = true,
    val signpostingNote: String = "",
    val fillerToPauseNote: String = "",
    val concisenessFlag: Boolean = false,
    val concisenessNote: String = ""
)

/** Single primary weakness spotlighted right after a live speech, mapped 1-to-1 to a drill. */
enum class FocusIssueType(val code: String, val defaultDrillTitle: String) {
    FILLERS("fillers", "Silent Pause Drill"),
    VOCAB_PHRASING("vocab_phrasing", "Shadowing + 1-Word Carryover"),
    FRAMEWORK("framework", "Template Anchoring"),
    PACE("pace", "Chunking"),
    GRAMMAR("grammar", "The One-Metric Rule"),
    NONE("none", "Keep Building Momentum");

    fun defaultDrillAction(framework: SpeakingFramework = SpeakingFramework.PREP): String = when (this) {
        FILLERS -> "Tap Practice Again and focus ONLY on closing your mouth for 1 full second whenever you think. Ignore grammar on that run."
        VOCAB_PHRASING -> "Read the Natural Better Version aloud 2 times to build rhythm, then re-answer from memory. Pick only 1 bracketed word and force yourself to use it in the next prompt."
        FRAMEWORK -> "Before recording the retry, say only the bridge phrases out loud (${framework.anchorPhrases.joinToString(" ")}), then fill in your answer."
        PACE -> "Pause deliberately after every complete idea rather than trying to slow down every individual word. Aim for 130–150 words per minute."
        GRAMMAR -> "Never try to fix 4 mistakes at once. Pick the single top fix from \"What you should have said\" and make that your only target for the next 3 sessions."
        NONE -> "Solid all-around run. Retry once to lock in the rhythm or move on to the next prompt."
    }

    companion object {
        fun fromCode(raw: String?): FocusIssueType =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: NONE
    }
}

/** Performance-triggered post-speech spotlight: confirms strengths and isolates #1 weakness + drill. */
data class SpotlightFeedback(
    val whatHeldUp: String = "",
    val primaryIssue: FocusIssueType = FocusIssueType.NONE,
    val issueHeadline: String = "",
    val issueEvidence: String = "",
    val matchedDrillTitle: String = "",
    val matchedDrillAction: String = "",
    val nextGoal: String = ""
)

/** Context passed into [GeminiPronunciationService.analyzeSpeech] for single-call adaptive coaching. */
data class AdaptiveAnalysisContext(
    val activeFramework: SpeakingFramework = SpeakingFramework.PREP,
    val currentDifficulty: Int = 2,
    val strongStreak: Int = 0,
    val recentSessionsSummary: String = "",
    val recentPromptTexts: List<String> = emptyList(),
    val nextFramework: SpeakingFramework = SpeakingFramework.STAR,
    val nextTopicBucket: TopicBucket = TopicBucket.WORKPLACE,
    val isRedrill: Boolean = false
)

data class PronunciationAccentFeedback(
    val transcription: String,
    val pronunciationScore: Int,
    val accentClarityScore: Int,
    val detectedAccentProfile: String,
    val pronunciationFeedback: String,
    val accentFeedback: String,
    val phoneticTips: List<PhoneticTip>,
    val wpm: Int,
    val pauses: Int,
    val fillers: Int,
    val accuracy: Int,
    val recommendations: List<String>,
    val isRealAiGenerated: Boolean = true,
    val cefr: String? = null,
    val cefrJustification: String = "",
    val sentenceCorrections: List<SentenceCorrection> = emptyList(),
    val improvedVersion: String = "",
    val wordUpgrades: List<WordUpgrade> = emptyList(),
    val fillerBreakdown: String = "",
    val directFixes: List<DirectFix> = emptyList(),
    val betterVersions: BetterVersions = BetterVersions(),
    val frameworkCheck: FrameworkCheck = FrameworkCheck(),
    val extraMetrics: ExtraSpeechMetrics = ExtraSpeechMetrics(),
    val spotlight: SpotlightFeedback = SpotlightFeedback(),
    val nextQuestion: AdaptivePrompt? = null,
    val modelUsed: String = ""
)

data class WordUpgrade(val original: String, val better: String)

/** Thrown when a real (API-key) analysis fails: network, HTTP error, or bad payload (F8). */
class AnalysisException(message: String) : Exception(message)

/**
 * Service that connects to Google Gemini AI to analyze recorded speech audio
 * and return structured post-speech coaching + the next adaptive prompt in one call.
 */
class GeminiPronunciationService {

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Sends the recorded audio file to Gemini AI for deep pronunciation, fluency,
     * spotlight coaching, and next-question generation in a single structured JSON call.
     *
     * Returns a deterministic demo result only when no API key is configured (F3).
     * With a key configured, failures throw [AnalysisException] so the UI can show
     * an error + retry instead of silent fake scores (F8).
     */
    suspend fun analyzeSpeech(
        audioFile: File?,
        referencePrompt: String,
        elapsedSeconds: Int,
        modelMode: GeminiModelMode = GeminiModelMode.AUTO,
        adaptiveContext: AdaptiveAnalysisContext = AdaptiveAnalysisContext()
    ): PronunciationAccentFeedback = withContext(Dispatchers.IO) {
        if (!isApiKeyConfigured()) {
            Log.d("GeminiAI", "Using demo analysis: GEMINI_API_KEY is placeholder or empty")
            return@withContext generateDiagnosticFallback(referencePrompt, elapsedSeconds)
        }

        val audioBytes = if (audioFile != null && audioFile.exists() && audioFile.length() > 0) {
            audioFile.readBytes()
        } else {
            null
        }
        val base64Audio = if (audioBytes != null && audioBytes.isNotEmpty()) {
            Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        } else {
            null
        }

        val systemPrompt = buildAnalysisPrompt(referencePrompt, elapsedSeconds, adaptiveContext)
        val partsArray = JSONArray().put(JSONObject().put("text", systemPrompt))
        if (base64Audio != null) {
            partsArray.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "audio/mp4")
                        .put("data", base64Audio)
                )
            )
        }

        val generationConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("responseSchema", buildAnalysisResponseSchema())
            .put("temperature", 0.4)
            .put("maxOutputTokens", 12288)
            .put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))

        val rootRequest = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", partsArray)))
            .put("generationConfig", generationConfig)

        val modelChain = ModelRouter.resolveModelChain(
            mode = modelMode,
            difficulty = adaptiveContext.currentDifficulty,
            isRedrill = adaptiveContext.isRedrill,
            isTextOnlyPromptRefresh = false
        )

        val (text, modelUsed) = executeWithModelFallback(
            requestJson = rootRequest.toString(),
            modelChain = modelChain,
            client = okHttpClient
        )

        parseFeedbackJson(
            jsonString = text,
            elapsedSeconds = elapsedSeconds,
            isRealAi = true,
            modelUsed = modelUsed,
            activeFramework = adaptiveContext.activeFramework
        )
    }

    /**
     * Generates a fresh AI speaking question when the user taps "New prompt" on the Dashboard.
     * Uses a lightweight model chain and returns null on offline/timeout so the caller falls
     * back seamlessly to the 54-question [PromptLibrary].
     */
    suspend fun generateNextQuestion(
        adaptiveContext: AdaptiveAnalysisContext,
        modelMode: GeminiModelMode = GeminiModelMode.AUTO
    ): AdaptivePrompt? = withContext(Dispatchers.IO) {
        if (!isApiKeyConfigured()) return@withContext null
        try {
            val recentQuestionsBlock = if (adaptiveContext.recentPromptTexts.isEmpty()) {
                "None yet."
            } else {
                adaptiveContext.recentPromptTexts.take(15).joinToString("\n") { "- $it" }
            }
            val recentStatsBlock = adaptiveContext.recentSessionsSummary.ifBlank {
                "No prior sessions yet."
            }

            val instruction = """
                You are an English speaking coach writing ONE fresh speaking prompt.

                Target framework: ${adaptiveContext.nextFramework.code} (${adaptiveContext.nextFramework.fullName})
                Target difficulty: ${adaptiveContext.currentDifficulty} out of 5 (${AdaptiveEngine.difficultyDescription(adaptiveContext.currentDifficulty)})
                Target topic bucket: ${adaptiveContext.nextTopicBucket.label}

                Difficulty guide:
                1 = easy personal facts
                2 = describing a routine or an event
                3 = opinions with reasons
                4 = analysis and trade-offs
                5 = debates and hypotheticals

                Learner's last 4-5 sessions:
                $recentStatsBlock

                Recent questions already asked (DO NOT repeat these topics or angles):
                $recentQuestionsBlock

                Write ONE specific, engaging, non-generic speaking prompt suited to the target framework, difficulty, and topic bucket.
                For "whyYouGotThis", write one short, concrete sentence linking to the learner's recent performance (e.g., "Fillers were high, so here's a familiar story question").
            """.trimIndent()

            val body = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", instruction))
                        )
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("responseSchema", buildNextQuestionSchema())
                        .put("temperature", 0.7)
                        .put("maxOutputTokens", 1024)
                        .put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
                )

            val modelChain = ModelRouter.resolveModelChain(
                mode = modelMode,
                difficulty = adaptiveContext.currentDifficulty,
                isRedrill = false,
                isTextOnlyPromptRefresh = true
            )
            val fastClient = okHttpClient.newBuilder()
                .callTimeout(18, TimeUnit.SECONDS)
                .build()

            val (text, _) = executeWithModelFallback(
                requestJson = body.toString(),
                modelChain = modelChain,
                client = fastClient,
                maxRounds = 1
            )

            val clean = stripCodeFences(text)
            parseNextQuestionObject(JSONObject(clean), adaptiveContext.nextTopicBucket)
        } catch (e: Exception) {
            Log.w("GeminiAI", "AI next-question refresh failed, using library fallback: ${e.message}")
            null
        }
    }

    /**
     * Kept for backward compatibility until Step 4 removes its call site in MainActivity.kt.
     */
    suspend fun pickNextPrompt(
        candidates: List<PracticePrompt>,
        recentSummary: String
    ): String? = withContext(Dispatchers.IO) {
        if (!isApiKeyConfigured() || candidates.isEmpty()) return@withContext null
        try {
            val list = candidates.joinToString("\n") { "${it.id}:${it.text}" }
            val instruction = """
                You are an English speaking coach choosing the next practice topic.
                The learner's most recent sessions (newest first):
                $recentSummary

                Choose ONE topic from the list below that best targets the learner's weaknesses.
                Topics:
                $list

                Reply strictly as JSON: {"id": "<one id from the list>"}
            """.trimIndent()
            val body = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruction)))
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("temperature", 0.7)
                )
            val client = okHttpClient.newBuilder().callTimeout(18, TimeUnit.SECONDS).build()
            val (text, _) = executeWithModelFallback(
                requestJson = body.toString(),
                modelChain = ModelRouter.resolveModelChain(
                    mode = GeminiModelMode.AUTO,
                    difficulty = 2,
                    isTextOnlyPromptRefresh = true
                ),
                client = client
            )
            val id = JSONObject(stripCodeFences(text)).optString("id", "")
            if (candidates.any { it.id == id }) id else null
        } catch (e: Exception) {
            Log.e("GeminiAI", "Prompt suggestion failed", e)
            null
        }
    }

    fun isApiKeyConfigured(): Boolean {
        val apiKey = BuildConfig.GEMINI_API_KEY
        return apiKey.isNotBlank() && apiKey != "MY_GEMINI_API_KEY"
    }

    /**
     * Tries each model in [modelChain] in order. Automatically falls through to the next
     * model on rate limits (429), model unavailability (404), or server hiccups (5xx).
     */
    
    private suspend fun executeWithModelFallback(
        requestJson: String,
        modelChain: List<String>,
        client: OkHttpClient,
        maxRounds: Int = 2
    ): Pair<String, String> {
        val apiKey = BuildConfig.GEMINI_API_KEY
        val errors = mutableListOf<String>()

        for (round in 0 until maxRounds) {
            for ((index, modelId) in modelChain.withIndex()) {
                val isLastAttemptOverall = (round == maxRounds - 1) && (index == modelChain.lastIndex)
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$apiKey"
                val request = Request.Builder()
                    .url(url)
                    .post(requestJson.toRequestBody(jsonMediaType))
                    .build()

                try {
                    client.newCall(request).execute().use { response ->
                        val responseString = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            val code = response.code
                            Log.w("GeminiAI", "Round ${round + 1} model $modelId returned HTTP $code: ${response.message}")
                            errors.add("$modelId: HTTP $code")
                            val retryable = code == 429 || code == 404 || code in 500..599
                            if (!retryable) {
                                throw AnalysisException("Gemini request failed on $modelId (HTTP $code).")
                            }
                            if (isLastAttemptOverall) {
                                throw AnalysisException(
                                    "Gemini servers were busy after retries (${errors.takeLast(2).joinToString(" | ")}). Tap Retry."
                                )
                            }
                            return@use
                        }

                        if (responseString.isBlank()) {
                            errors.add("$modelId: empty body")
                            if (isLastAttemptOverall) {
                                throw AnalysisException("Empty response from Gemini ($modelId). Tap Retry.")
                            }
                            return@use
                        }

                        val jsonResponse = JSONObject(responseString)
                        val text = jsonResponse
                            .optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts")
                            ?.optJSONObject(0)?.optString("text")
                            .orEmpty()

                        if (text.isNotBlank()) {
                            return text to modelId
                        }

                        errors.add("$modelId: no feedback text")
                        if (isLastAttemptOverall) {
                            throw AnalysisException("Gemini ($modelId) returned no feedback text. Tap Retry.")
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AnalysisException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("GeminiAI", "Round ${round + 1} error invoking $modelId", e)
                    errors.add("$modelId: ${e.javaClass.simpleName}")
                    if (isLastAttemptOverall) {
                        throw AnalysisException("Could not reach Gemini (${e.message}). Tap Retry.")
                    }
                }
                // No delay here: if one model fails, try the next one immediately.
            }
            // Short pause only between full rounds.
            if (round < maxRounds - 1) delay(1500L)
        }

        throw AnalysisException(
            "Could not complete Gemini analysis (${errors.takeLast(2).joinToString(" | ")}). Tap Retry."
        )
    }

    private fun buildAnalysisPrompt(
        referencePrompt: String,
        elapsedSeconds: Int,
        ctx: AdaptiveAnalysisContext
    ): String {
        val recentQuestionsBlock = if (ctx.recentPromptTexts.isEmpty()) {
            "None yet."
        } else {
            ctx.recentPromptTexts.take(15).joinToString("\n") { "- $it" }
        }
        val recentStatsBlock = ctx.recentSessionsSummary.ifBlank {
            "This is the learner's first scored session."
        }

        return """
            You are an expert English speaking, fluency, and pronunciation coach.
            Listen carefully to the user's live audio recording ($elapsedSeconds seconds) answering this prompt:
            "$referencePrompt"

            Active framework expected for this answer: ${ctx.activeFramework.code} (${ctx.activeFramework.fullName}).
            Framework steps: ${ctx.activeFramework.steps.joinToString(" -> ")}.
            Current difficulty level: ${ctx.currentDifficulty}/5 (${AdaptiveEngine.difficultyDescription(ctx.currentDifficulty)}).
            Consecutive strong sessions so far: ${ctx.strongStreak}/3.

            CRITICAL AUDIO LISTENING RULES:
            - Transcribe faithfully from the actual audio, INCLUDING real spoken fillers like "um", "uh", "like", "actually", "basically", "you know".
            - Count every real spoken filler in "fillers" and list the exact breakdown in "fillerBreakdown" (e.g. "\"um\" 4x, \"like\" 3x, \"actually\" 2x"; use "None detected" if 0).
            - Count silent pauses > 1 second in "pauses" and note whether pauses occur cleanly between ideas or awkwardly mid-phrase.

            FEEDBACK CARD RULES (3 DISTINCT LAYERS — NEVER MERGE INTO A WALL OF TEXT):
            1. "directFixes" ("What you should have said"):
               Pick 2-3 awkward, wordy, or grammatically broken sentences actually spoken by the learner.
               Give side-by-side upgrades ("youSaid" -> "sayInstead"). If "sayInstead" introduces an advanced or uncommon word, put its simple English meaning in brackets right beside it.
               Example:
               youSaid: "I was doing many tasks together so it became very hard to finish on time."
               sayInstead: "I was juggling (handling several things at once) multiple deadlines, which delayed delivery."

            2. "betterVersions" (Two Full Rewrites of the learner's ACTUAL story/opinion, filling any missed ${ctx.activeFramework.code} steps):
               - "natural": Clean, simple everyday English the learner can realistically speak right now without sounding scripted.
               - "polished": Higher-impact phrasing suited for interviews, IELTS, or formal discussions.
               SIMPLE-ENGLISH BRACKET RULE (strict):
               In EACH rewrite, put a short (simple meaning) in brackets right beside ONLY 2 to 4 genuinely advanced or uncommon words. NEVER define basic everyday words.
               Example (PREP):
               "Remote work boosts output because it cuts out daily commute fatigue (extreme tiredness). For instance, saving two hours a day lets me tackle (deal with) complex tasks while my energy is high. That is why a flexible schedule is more sustainable (able to continue long-term) than a rigid office mandate (official rule)."

            3. "sentenceCorrections" (for the 30s "Fix & re-say" minimal diff drill):
               Pick 2-4 exact spoken grammar errors with minimal clean corrections (NO bracketed definitions here) and a 1-line rule (max 15 words). Empty array if none.

            4. "frameworkCheck" & "extraMetrics":
               - "frameworkCheck": list which steps of ${ctx.activeFramework.code} were covered vs missed.
               - "answerFirstDirect" & "answerFirstNote": Did the opening sentence directly answer the prompt, or was there a warm-up ramble (> ~15 seconds)?
               - "signpostingUsed" & "signpostingNote": Did they use clear bridge phrases between steps (e.g., "The turning point was...", "For example...", "The takeaway here is...")?
               - "fillerToPauseNote": Evaluate filler-to-pause ratio (clean silent pauses between sentences vs fillers or mid-phrase stalls).
               - "concisenessFlag" & "concisenessNote": Set concisenessFlag=true if they repeated the same idea in different words just to fill time; explain briefly.

            5. "spotlight" (LIVE PERFORMANCE-TRIGGERED COACHING):
               - "whatHeldUp": 1-2 encouraging sentences confirming what held up well in THIS live speech (e.g., pace, structure, grammar).
               - "primaryIssue": Pick ONLY the SINGLE biggest weakness from THIS live run from: "fillers", "vocab_phrasing", "framework", "pace", "grammar", "none".
                 (For example, if everything else was good except saying "um", "like", and "actually", set primaryIssue="fillers".)
               - "issueHeadline": Short punchy title of that #1 flaw.
               - "issueEvidence": Concrete quote/counts from this speech proving why (e.g., "You used \"um\" 4x, \"like\" 3x, and \"actually\" 2x.").
               - "matchedDrillTitle" & "matchedDrillAction": Match strictly to primaryIssue:
                 * fillers -> "Silent Pause Drill": Tap Practice Again and focus only on closing your mouth for 1 full second whenever you think. Ignore grammar on that run.
                 * vocab_phrasing -> "Shadowing + 1-Word Carryover": Read the Natural Better Version aloud 2 times to build rhythm, then re-answer from memory. Pick only 1 bracketed word and force yourself to use it in the next prompt.
                 * framework -> "Template Anchoring": Before recording the retry, say only the bridge phrases out loud (e.g., "${ctx.activeFramework.anchorPhrases.joinToString(" ")}"), then fill in your answer.
                 * pace -> "Chunking": Pause deliberately after every complete idea rather than trying to slow down every individual word. Aim for 130-150 WPM.
                 * grammar -> "The One-Metric Rule": Never try to fix 4 mistakes at once. Pick the single top fix from "What you should have said" and make that your only target for the next 3 sessions.
                 * none -> "Keep Building Momentum": Solid run — try raising complexity on the next prompt.
               - "nextGoal": One crisp sentence stating the single goal for the next attempt.

            6. "nextQuestion" (PRE-GENERATE THE NEXT ADAPTIVE QUESTION IN THIS SAME RESPONSE):
               - Recent 4-5 sessions:
                 $recentStatsBlock
               - Required next framework: ${ctx.nextFramework.code} (${ctx.nextFramework.fullName})
               - Required next topic bucket: ${ctx.nextTopicBucket.label}
               - Difficulty adjustment rule:
                 * Strong session (score>=82, accuracy>=88, fillers<=2, 0 missed steps): if strongStreak+1 >= 3, increase difficulty by +1 (max 5); else keep ${ctx.currentDifficulty}.
                 * Rough session (score<68 or accuracy<78 or fillers>=6 or >=2 missed steps): decrease difficulty by -1 (min 1).
                 * Otherwise keep ${ctx.currentDifficulty}.
               - Difficulty guide: 1=easy personal facts, 2=describing a routine or an event, 3=opinions with reasons, 4=analysis and trade-offs, 5=debates and hypotheticals.
               - Recent 10-15 questions already asked (DO NOT repeat these topics):
                 $recentQuestionsBlock
               - Write a specific, non-generic question and a one-line "whyYouGotThis" linking to this run (e.g., "Fillers were high, so here's a familiar story question").

            Return ONLY valid JSON matching the enforced schema.
        """.trimIndent()
    }

    private fun buildAnalysisResponseSchema(): JSONObject {
        fun str(desc: String? = null) = JSONObject().put("type", "STRING").apply {
            if (desc != null) put("description", desc)
        }
        fun intType() = JSONObject().put("type", "INTEGER")
        fun boolType() = JSONObject().put("type", "BOOLEAN")
        fun strEnum(values: List<String>) = JSONObject()
            .put("type", "STRING")
            .put("enum", JSONArray(values))
        fun strArray() = JSONObject().put("type", "ARRAY").put("items", str())
        fun obj(props: Map<String, JSONObject>, required: List<String> = props.keys.toList()): JSONObject {
            val propsJson = JSONObject()
            props.forEach { (k, v) -> propsJson.put(k, v) }
            return JSONObject()
                .put("type", "OBJECT")
                .put("properties", propsJson)
                .put("required", JSONArray(required))
        }

        val phoneticTipObj = obj(
            mapOf(
                "word" to str(),
                "phonetic" to str(),
                "issue" to str(),
                "tip" to str()
            )
        )
        val sentenceCorrectionObj = obj(
            mapOf(
                "ownSentence" to str(),
                "correctedSentence" to str(),
                "rule" to str()
            )
        )
        val directFixObj = obj(
            mapOf(
                "youSaid" to str(),
                "sayInstead" to str()
            )
        )
        val wordUpgradeObj = obj(
            mapOf(
                "original" to str(),
                "better" to str()
            )
        )
        val betterVersionsObj = obj(
            mapOf(
                "natural" to str(),
                "polished" to str()
            )
        )
        val frameworkCheckObj = obj(
            mapOf(
                "framework" to strEnum(SpeakingFramework.entries.map { it.code }),
                "coveredSteps" to strArray(),
                "missedSteps" to strArray()
            )
        )
        val extraMetricsObj = obj(
            mapOf(
                "answerFirstDirect" to boolType(),
                "answerFirstNote" to str(),
                "signpostingUsed" to boolType(),
                "signpostingNote" to str(),
                "fillerToPauseNote" to str(),
                "concisenessFlag" to boolType(),
                "concisenessNote" to str()
            )
        )
        val spotlightObj = obj(
            mapOf(
                "whatHeldUp" to str(),
                "primaryIssue" to strEnum(FocusIssueType.entries.map { it.code }),
                "issueHeadline" to str(),
                "issueEvidence" to str(),
                "matchedDrillTitle" to str(),
                "matchedDrillAction" to str(),
                "nextGoal" to str()
            )
        )

        return obj(
            mapOf(
                "transcription" to str(),
                "pronunciationScore" to intType(),
                "accentClarityScore" to intType(),
                "detectedAccentProfile" to str(),
                "pronunciationFeedback" to str(),
                "accentFeedback" to str(),
                "phoneticTips" to JSONObject().put("type", "ARRAY").put("items", phoneticTipObj),
                "wpm" to intType(),
                "pauses" to intType(),
                "fillers" to intType(),
                "fillerBreakdown" to str(),
                "accuracy" to intType(),
                "cefr" to strEnum(CefrLevel.entries.map { it.label }),
                "cefrJustification" to str(),
                "sentenceCorrections" to JSONObject().put("type", "ARRAY").put("items", sentenceCorrectionObj),
                "directFixes" to JSONObject().put("type", "ARRAY").put("items", directFixObj),
                "betterVersions" to betterVersionsObj,
                "wordUpgrades" to JSONObject().put("type", "ARRAY").put("items", wordUpgradeObj),
                "frameworkCheck" to frameworkCheckObj,
                "extraMetrics" to extraMetricsObj,
                "spotlight" to spotlightObj,
                "recommendations" to strArray(),
                "nextQuestion" to buildNextQuestionSchema()
            )
        )
    }

    private fun buildNextQuestionSchema(): JSONObject {
        val props = JSONObject()
            .put("text", JSONObject().put("type", "STRING"))
            .put("framework", JSONObject().put("type", "STRING").put("enum", JSONArray(SpeakingFramework.entries.map { it.code })))
            .put("difficulty", JSONObject().put("type", "INTEGER"))
            .put("whyYouGotThis", JSONObject().put("type", "STRING"))
            .put("topicBucket", JSONObject().put("type", "STRING").put("enum", JSONArray(TopicBucket.entries.map { it.label })))

        return JSONObject()
            .put("type", "OBJECT")
            .put("properties", props)
            .put("required", JSONArray(listOf("text", "framework", "difficulty", "whyYouGotThis", "topicBucket")))
    }

    private fun stripCodeFences(raw: String): String = raw
        .trim()
        .removePrefix("```json")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()

    private fun parseNextQuestionObject(
        obj: JSONObject?,
        fallbackBucket: TopicBucket = TopicBucket.EVERYDAY_LIFE
    ): AdaptivePrompt? {
        if (obj == null) return null
        val text = obj.optString("text", "").trim()
        if (text.isEmpty()) return null
        return AdaptivePrompt(
            id = "ai_${System.currentTimeMillis()}",
            text = text,
            framework = SpeakingFramework.fromCode(obj.optString("framework")),
            difficulty = obj.optInt("difficulty", 2).coerceIn(1, 5),
            whyYouGotThis = obj.optString("whyYouGotThis", "Tailored to your recent speaking session.").trim(),
            topicBucket = TopicBucket.fromLabel(obj.optString("topicBucket", fallbackBucket.label)),
            isAiGenerated = true
        )
    }

    @VisibleForTesting
    internal fun parseFeedbackJson(
        jsonString: String,
        elapsedSeconds: Int,
        isRealAi: Boolean,
        modelUsed: String = "",
        activeFramework: SpeakingFramework = SpeakingFramework.PREP
    ): PronunciationAccentFeedback {
        return try {
            val obj = JSONObject(stripCodeFences(jsonString))
            val transcription = obj.optString("transcription", "Speech recording analyzed successfully.")
            val pronunciationScore = obj.optInt("pronunciationScore", 88).coerceIn(0, 100)
            val accentClarityScore = obj.optInt("accentClarityScore", 84).coerceIn(0, 100)
            val detectedAccentProfile = obj.optString(
                "detectedAccentProfile",
                "General American cadence with clear consonant articulation"
            )
            val pronunciationFeedback = obj.optString(
                "pronunciationFeedback",
                "Clear syllable stress on main vocabulary words. Final consonants were articulated crisply."
            )
            val accentFeedback = obj.optString(
                "accentFeedback",
                "Natural intonation contour with expressive pitch shifts on emphasis words."
            )

            val tipsList = mutableListOf<PhoneticTip>()
            val tipsArray = obj.optJSONArray("phoneticTips")
            if (tipsArray != null) {
                for (i in 0 until tipsArray.length()) {
                    val tipObj = tipsArray.optJSONObject(i) ?: continue
                    tipsList.add(
                        PhoneticTip(
                            word = tipObj.optString("word", "word"),
                            phonetic = tipObj.optString("phonetic", "/wɜːrd/"),
                            issue = tipObj.optString("issue", "Slight vowel shift"),
                            tip = tipObj.optString("tip", "Open jaw slightly wider on central vowel sound.")
                        )
                    )
                }
            }

            val recList = mutableListOf<String>()
            val recArray = obj.optJSONArray("recommendations")
            if (recArray != null) {
                for (i in 0 until recArray.length()) {
                    val rec = recArray.optString(i, "").trim()
                    if (rec.isNotEmpty()) recList.add(rec)
                }
            }
            if (recList.isEmpty()) {
                recList.add("Maintain steady diaphragmatic breath support across long sentences.")
                recList.add("Practice connecting terminal consonants to opening vowels.")
            }

            val wpm = obj.optInt("wpm", 132)
            val pauses = obj.optInt("pauses", 2)
            val fillers = obj.optInt("fillers", 1)
            val fillerBreakdown = obj.optString("fillerBreakdown", "").trim()
            val accuracy = obj.optInt("accuracy", 94)
            val cefr = obj.optString("cefr", "").ifBlank { null }
            val cefrJustification = obj.optString("cefrJustification", "")

            val upgradesList = mutableListOf<WordUpgrade>()
            val upgradesArray = obj.optJSONArray("wordUpgrades")
            if (upgradesArray != null) {
                for (i in 0 until upgradesArray.length()) {
                    val u = upgradesArray.optJSONObject(i) ?: continue
                    val original = u.optString("original", "").trim()
                    val better = u.optString("better", "").trim()
                    if (original.isNotEmpty() && better.isNotEmpty()) {
                        upgradesList.add(WordUpgrade(original, better))
                    }
                }
            }

            // Feature 19: sentence corrections for the "Say it again" re-drill loop.
            val correctionsList = mutableListOf<SentenceCorrection>()
            val correctionsArray = obj.optJSONArray("sentenceCorrections")
            if (correctionsArray != null) {
                for (i in 0 until correctionsArray.length()) {
                    val correctionObj = correctionsArray.optJSONObject(i) ?: continue
                    val own = correctionObj.optString("ownSentence", "").trim()
                    val fixed = correctionObj.optString("correctedSentence", "").trim()
                    if (own.isNotEmpty() && fixed.isNotEmpty()) {
                        correctionsList.add(
                            SentenceCorrection(
                                ownSentence = own,
                                correctedSentence = fixed,
                                rule = correctionObj.optString("rule", "").trim()
                            )
                        )
                    }
                }
            }

            // Layer 1: Direct Fixes ("What you should have said")
            val directFixesList = mutableListOf<DirectFix>()
            val directFixesArray = obj.optJSONArray("directFixes")
            if (directFixesArray != null) {
                for (i in 0 until directFixesArray.length()) {
                    val df = directFixesArray.optJSONObject(i) ?: continue
                    val said = df.optString("youSaid", "").trim()
                    val instead = df.optString("sayInstead", "").trim()
                    if (said.isNotEmpty() && instead.isNotEmpty()) {
                        directFixesList.add(DirectFix(youSaid = said, sayInstead = instead))
                    }
                }
            }

            // Layer 2: Better Versions (Natural + Polished)
            val bvObj = obj.optJSONObject("betterVersions")
            val legacyImproved = obj.optString("improvedVersion", "").trim()
            val betterVersions = BetterVersions(
                natural = bvObj?.optString("natural", "")?.trim().orEmpty().ifBlank { legacyImproved },
                polished = bvObj?.optString("polished", "")?.trim().orEmpty()
            )

            // Framework Structure Check
            val fwObj = obj.optJSONObject("frameworkCheck")
            val fwCode = fwObj?.optString("framework", activeFramework.code)?.ifBlank { activeFramework.code }
                ?: activeFramework.code
            val parsedFramework = SpeakingFramework.fromCode(fwCode)
            val frameworkCheck = FrameworkCheck(
                framework = parsedFramework.code,
                coveredSteps = jsonArrayToList(fwObj?.optJSONArray("coveredSteps")),
                missedSteps = jsonArrayToList(fwObj?.optJSONArray("missedSteps"))
            )

            // 4 Extra Speech Metrics
            val emObj = obj.optJSONObject("extraMetrics")
            val extraMetrics = ExtraSpeechMetrics(
                answerFirstDirect = emObj?.optBoolean("answerFirstDirect", true) ?: true,
                answerFirstNote = emObj?.optString("answerFirstNote", "")?.trim().orEmpty(),
                signpostingUsed = emObj?.optBoolean("signpostingUsed", true) ?: true,
                signpostingNote = emObj?.optString("signpostingNote", "")?.trim().orEmpty(),
                fillerToPauseNote = emObj?.optString("fillerToPauseNote", "")?.trim().orEmpty(),
                concisenessFlag = emObj?.optBoolean("concisenessFlag", false) ?: false,
                concisenessNote = emObj?.optString("concisenessNote", "")?.trim().orEmpty()
            )

            // Spotlight Live Feedback + Matched Single Drill
            val spObj = obj.optJSONObject("spotlight")
            val spotlight = if (spObj != null) {
                val issue = FocusIssueType.fromCode(spObj.optString("primaryIssue"))
                SpotlightFeedback(
                    whatHeldUp = spObj.optString("whatHeldUp", "").trim(),
                    primaryIssue = issue,
                    issueHeadline = spObj.optString("issueHeadline", "").trim(),
                    issueEvidence = spObj.optString("issueEvidence", "").trim(),
                    matchedDrillTitle = spObj.optString("matchedDrillTitle", "").trim()
                        .ifBlank { issue.defaultDrillTitle },
                    matchedDrillAction = spObj.optString("matchedDrillAction", "").trim()
                        .ifBlank { issue.defaultDrillAction(parsedFramework) },
                    nextGoal = spObj.optString("nextGoal", "").trim()
                )
            } else {
                SpotlightFeedback()
            }

            val nextQuestion = parseNextQuestionObject(obj.optJSONObject("nextQuestion"))

            PronunciationAccentFeedback(
                transcription = transcription,
                pronunciationScore = pronunciationScore,
                accentClarityScore = accentClarityScore,
                detectedAccentProfile = detectedAccentProfile,
                pronunciationFeedback = pronunciationFeedback,
                accentFeedback = accentFeedback,
                phoneticTips = tipsList.ifEmpty { defaultPhoneticTips() },
                wpm = wpm,
                pauses = pauses,
                fillers = fillers,
                accuracy = accuracy,
                recommendations = recList,
                isRealAiGenerated = isRealAi,
                cefr = cefr,
                cefrJustification = cefrJustification,
                sentenceCorrections = correctionsList.take(4),
                improvedVersion = legacyImproved.ifBlank { betterVersions.natural },
                wordUpgrades = upgradesList.take(4),
                fillerBreakdown = fillerBreakdown,
                directFixes = directFixesList.take(3),
                betterVersions = betterVersions,
                frameworkCheck = frameworkCheck,
                extraMetrics = extraMetrics,
                spotlight = spotlight,
                nextQuestion = nextQuestion,
                modelUsed = modelUsed
            )
        } catch (e: Exception) {
            Log.e("GeminiAI", "Failed to parse Gemini feedback JSON", e)
            throw AnalysisException("Gemini returned an unreadable response. Retry the analysis.")
        }
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val value = arr.optString(i, "").trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }

    /**
     * Deterministic demo result for runs without an API key (F3).
     * All scores are zero so demo data is never mistaken for a real evaluation;
     * the UI must label it "Demo mode" (see ResultScreen demo banner).
     */
    fun generateDiagnosticFallback(
        prompt: String,
        elapsedSeconds: Int
    ): PronunciationAccentFeedback {
        return PronunciationAccentFeedback(
            transcription = "Demo transcript — connect a GEMINI_API_KEY in .env to transcribe and score your real speech.",
            pronunciationScore = 0,
            accentClarityScore = 0,
            detectedAccentProfile = "Demo mode — no audio was analyzed",
            pronunciationFeedback = "Demo mode: record with a configured API key to receive articulation feedback.",
            accentFeedback = "Demo mode: record with a configured API key to receive rhythm and intonation feedback.",
            phoneticTips = defaultPhoneticTips(),
            wpm = 0,
            pauses = 0,
            fillers = 0,
            accuracy = 0,
            recommendations = listOf(
                "Add your GEMINI_API_KEY to the .env file (see .env.example) to unlock real AI scoring.",
                "Until then, use the timer drills to build a daily speaking habit.",
                "Each scored session will appear here with pronunciation, accent, and pacing feedback."
            ),
            isRealAiGenerated = false,
            cefr = null,
            cefrJustification = "",
            modelUsed = "demo"
        )
    }

    private fun defaultPhoneticTips(): List<PhoneticTip> {
        return listOf(
            PhoneticTip(
                word = "consequently",
                phonetic = "/ˈkɒn.sɪ.kwənt.li/",
                issue = "Primary stress placed on 2nd syllable",
                tip = "Emphasize 'CON-', keeping '-se-quent-ly' light and relaxed."
            ),
            PhoneticTip(
                word = "bottleneck",
                phonetic = "/ˈbɒt.əl.nek/",
                issue = "Glottal stop softened on 'tt'",
                tip = "Articulate a crisp flap 't' for standard American clarity."
            ),
            PhoneticTip(
                word = "prioritized",
                phonetic = "/praɪˈɔːr.ɪ.taɪzd/",
                issue = "Vowel shortening on initial diphthong",
                tip = "Elongate the /aɪ/ diphthong in 'PRY' before transitioning."
            )
        )
    }
}