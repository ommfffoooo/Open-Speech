package com.example

import com.example.ai.AdaptiveEngine
import com.example.ai.FocusIssueType
import com.example.ai.GeminiModelMode
import com.example.ai.GeminiPronunciationService
import com.example.ai.ModelRouter
import com.example.ai.SpeakingFramework
import com.example.ai.TopicBucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdaptiveCoachingTest {

    @Test
    fun difficulty_levelsUpAfterThreeStrongSessions_andDropsAfterRoughOne() {
        val (d1, s1) = AdaptiveEngine.updateDifficulty(2, 0, score = 88, accuracy = 92, fillers = 1, missedStepCount = 0)
        assertEquals(2 to 1, d1 to s1)

        val (d2, s2) = AdaptiveEngine.updateDifficulty(d1, s1, score = 85, accuracy = 90, fillers = 0, missedStepCount = 0)
        assertEquals(2 to 2, d2 to s2)

        val (d3, s3) = AdaptiveEngine.updateDifficulty(d2, s2, score = 90, accuracy = 95, fillers = 1, missedStepCount = 0)
        assertEquals(3 to 0, d3 to s3)

        // One rough session steps difficulty down by 1 and resets streak.
        val (d4, s4) = AdaptiveEngine.updateDifficulty(d3, 2, score = 62, accuracy = 80, fillers = 3, missedStepCount = 1)
        assertEquals(2 to 0, d4 to s4)
    }

    @Test
    fun frameworkRotation_neverRepeatsLast_andLeansTowardMissedSteps() {
        val next = AdaptiveEngine.pickNextFramework(
            recentFrameworksNewestFirst = listOf("PREP", "STAR"),
            missedCountByFramework = mapOf(SpeakingFramework.PPF to 2)
        )
        assertEquals(SpeakingFramework.PPF, next)
        assertNotEquals(SpeakingFramework.PREP, next)
    }

    @Test
    fun topicBucket_cyclesStrictlyAcrossAllFour() {
        val seen = mutableListOf<TopicBucket>()
        var idx = -1
        repeat(4) {
            val (bucket, nextIdx) = AdaptiveEngine.nextTopicBucket(idx)
            seen.add(bucket)
            idx = nextIdx
        }
        assertEquals(TopicBucket.entries, seen)
    }

    @Test
    fun modelRouter_autoSelectsByDifficulty_andFallsBackBetweenTwoModels() {
        val standard = ModelRouter.resolveModelChain(GeminiModelMode.AUTO, difficulty = 2)
        assertEquals(listOf("gemini-3.8-flash", "gemini-4-hydrogen"), standard)

        val hard = ModelRouter.resolveModelChain(GeminiModelMode.AUTO, difficulty = 5)
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.8-flash"), hard)

        val manual = ModelRouter.resolveModelChain(GeminiModelMode.HYDROGEN, difficulty = 1)
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.8-flash"), manual)

        val lite = ModelRouter.resolveModelChain(GeminiModelMode.FLASH_LITE_3_5, difficulty = 1)
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), lite)

        val refresh = ModelRouter.resolveModelChain(
            GeminiModelMode.AUTO, difficulty = 2, isTextOnlyPromptRefresh = true
        )
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), refresh)
    }

    @Test
    fun parser_readsSpotlightDirectFixesBetterVersionsAndNextQuestion() {
        val service = GeminiPronunciationService()
        val json = """
            {
              "transcription": "Um I was like doing many tasks together actually.",
              "pronunciationScore": 84,
              "accentClarityScore": 82,
              "detectedAccentProfile": "Clear neutral cadence",
              "pronunciationFeedback": "Good consonant endings.",
              "accentFeedback": "Steady rhythm.",
              "phoneticTips": [],
              "wpm": 136,
              "pauses": 1,
              "fillers": 3,
              "fillerBreakdown": "\"um\" 1x, \"like\" 1x, \"actually\" 1x",
              "accuracy": 91,
              "cefr": "B2 Upper Intermediate",
              "cefrJustification": "Strong pace and grammar with minor fillers.",
              "sentenceCorrections": [],
              "directFixes": [
                {
                  "youSaid": "I was doing many tasks together so it became very hard to finish on time.",
                  "sayInstead": "I was juggling (handling several things at once) multiple deadlines, which delayed delivery."
                }
              ],
              "betterVersions": {
                "natural": "I had too many tasks at once, so finishing on time was tough.",
                "polished": "Juggling (handling several things at once) competing deadlines delayed our final delivery."
              },
              "wordUpgrades": [{"original": "very hard", "better": "challenging"}],
              "frameworkCheck": {
                "framework": "PREP",
                "coveredSteps": ["Point", "Reason"],
                "missedSteps": ["Example", "Point"]
              },
              "extraMetrics": {
                "answerFirstDirect": true,
                "answerFirstNote": "Opened directly with the main point.",
                "signpostingUsed": false,
                "signpostingNote": "Add bridge phrases like 'For example...'",
                "fillerToPauseNote": "Replace 'um' and 'actually' with silent 1s pauses.",
                "concisenessFlag": false,
                "concisenessNote": "No unnecessary repetition."
              },
              "spotlight": {
                "whatHeldUp": "Pace (136 WPM) and grammar (91%) were strong.",
                "primaryIssue": "fillers",
                "issueHeadline": "Filler words broke your flow",
                "issueEvidence": "You used \"um\" 1x, \"like\" 1x, and \"actually\" 1x.",
                "matchedDrillTitle": "Silent Pause Drill",
                "matchedDrillAction": "Close your mouth for 1 full second whenever you think.",
                "nextGoal": "Finish the retry with zero 'like' or 'actually' fillers."
              },
              "recommendations": ["Pause cleanly between clauses."],
              "nextQuestion": {
                "text": "Tell me about a time you solved an unexpected problem at work.",
                "framework": "STAR",
                "difficulty": 2,
                "whyYouGotThis": "Fillers were high, so here's a familiar story question.",
                "topicBucket": "workplace"
              }
            }
        """.trimIndent()

        val result = service.parseFeedbackJson(json, 45, true, modelUsed = "gemini-3.8-flash")
        assertEquals(FocusIssueType.FILLERS, result.spotlight.primaryIssue)
        assertEquals("Silent Pause Drill", result.spotlight.matchedDrillTitle)
        assertEquals(1, result.directFixes.size)
        assertTrue(result.betterVersions.polished.contains("(handling several things at once)"))
        assertEquals(listOf("Example", "Point"), result.frameworkCheck.missedSteps)
        assertNotNull(result.nextQuestion)
        assertEquals(SpeakingFramework.STAR, result.nextQuestion?.framework)
        assertEquals(TopicBucket.WORKPLACE, result.nextQuestion?.topicBucket)
    }
}