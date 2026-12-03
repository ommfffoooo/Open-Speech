package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.AdaptiveAnalysisContext
import com.example.ai.AdaptiveEngine
import com.example.ai.AdaptivePrompt
import com.example.ai.AnalysisException
import com.example.ai.BetterVersions
import com.example.ai.CefrLevel
import com.example.ai.CefrMapper
import com.example.ai.DirectFix
import com.example.ai.ExtraSpeechMetrics
import com.example.ai.FocusIssueType
import com.example.ai.FrameworkCheck
import com.example.ai.GeminiModelMode
import com.example.ai.GeminiPronunciationService
import com.example.ai.PhoneticTip
import com.example.ai.PromptLibrary
import com.example.ai.SentenceCorrection
import com.example.ai.SpeakingFramework
import com.example.ai.SpotlightFeedback
import com.example.ai.TopicBucket
import com.example.ai.WordUpgrade
import com.example.audio.AudioRecorderManager
import com.example.data.OpenSpeechDatabase
import com.example.data.SessionEntity
import com.example.data.StreakCalculator
import com.example.data.UserPrefs
import com.example.ui.components.*
import com.example.ui.effects.SimpleAudioVisualizer
import com.example.ui.effects.subtleClick
import com.example.ui.theme.*
import com.example.util.ShareProgressHelper
import com.example.util.rememberHapticHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.ArrayDeque

enum class AppState {
    Dashboard, Recording, Analyzing, Result
}

/** Analysis status for the Analyzing screen and error/retry UX (F8). */
sealed interface AnalysisUiState {
    data object Idle : AnalysisUiState
    data class Loading(val step: String) : AnalysisUiState
    data class Error(val message: String) : AnalysisUiState
}

data class SpeechMetrics(
    val score: Int = 86,
    val cefr: String = "B2 Upper Intermediate",
    val cefrJustification: String = "",
    val wpm: Int = 132,
    val pauses: Int = 2,
    val fillers: Int = 1,
    val accuracy: Int = 94,
    val durationSeconds: Int = 58,
    val targetDurationSeconds: Int = 60,
    val transcription: String = "In my previous project, we faced a tight deadline when delivering our mobile app. The primary bottleneck was unexpected performance lag on entry-level devices. I organized an emergency triage session with the engineering team, where we systematically profiled GPU render times and identified memory leaks in our list recycling. Consequently, we refactored the image loading pipeline and successfully launched on schedule with a 99.8% crash-free rate.",
    val feedback: List<String> = listOf(
        "Strong natural pacing (132 WPM) well within the target 120–150 range.",
        "Smooth transition using 'consequently' to connect cause and effect.",
        "Consider using 'under tight deadlines' instead of 'in a tight deadline' for idiomatic precision."
    ),
    val pronunciationScore: Int = 88,
    val accentClarityScore: Int = 84,
    val detectedAccentProfile: String = "General American cadence with clear consonant articulation",
    val pronunciationFeedback: String = "Clear syllable stress on main vocabulary words. Final plosive consonants were articulated crisply.",
    val accentFeedback: String = "Natural intonation contour with expressive pitch shifts on emphasis words.",
    val phoneticTips: List<PhoneticTip> = listOf(
        PhoneticTip(
            word = "consequently",
            phonetic = "/ˈkɒn.sɪ.kwənt.li/",
            issue = "Primary stress placed on 2nd syllable",
            tip = "Emphasize the first syllable 'CON-', keeping '-se-quent-ly' light."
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
    ),
    val isRealAiGenerated: Boolean = true,
    val sentenceCorrections: List<SentenceCorrection> = emptyList(),
    val improvedVersion: String = "",
    val wordUpgrades: List<WordUpgrade> = emptyList(),
    val fillerBreakdown: String = "",
    val directFixes: List<DirectFix> = emptyList(),
    val betterVersions: BetterVersions = BetterVersions(),
    val frameworkCheck: FrameworkCheck = FrameworkCheck(),
    val extraMetrics: ExtraSpeechMetrics = ExtraSpeechMetrics(),
    val spotlight: SpotlightFeedback = SpotlightFeedback(),
    val modelUsed: String = ""
)

class SpeechViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = UserPrefs(application.applicationContext)
    private val sessionDao = OpenSpeechDatabase.get(application.applicationContext).sessionDao()

    private val _appState = MutableStateFlow(AppState.Dashboard)
    val appState: StateFlow<AppState> = _appState.asStateFlow()

    // Timer states
    private val _selectedPreset = MutableStateFlow(TimerPreset.SIXTY_SEC)
    val selectedPreset: StateFlow<TimerPreset> = _selectedPreset.asStateFlow()

    private val _totalTargetSeconds = MutableStateFlow(60)
    val totalTargetSeconds: StateFlow<Int> = _totalTargetSeconds.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0)
    val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _metrics = MutableStateFlow(SpeechMetrics())
    val metrics: StateFlow<SpeechMetrics> = _metrics.asStateFlow()

    // Daily Goal State & Progress (F2: loaded from DataStore + Room, never hardcoded)
    private val _dailyGoalMinutes = MutableStateFlow(15)
    val dailyGoalMinutes: StateFlow<Int> = _dailyGoalMinutes.asStateFlow()

    // Audio & Gemini AI state
    var audioRecorderManager: AudioRecorderManager? = null
    private val geminiService = GeminiPronunciationService()

    private val _audioAmplitude = MutableStateFlow(0f)
    val audioAmplitude: StateFlow<Float> = _audioAmplitude.asStateFlow()

    // Model mode (Auto / 4 Hydrogen / 3.8 Flash)
    private val _modelMode = MutableStateFlow(GeminiModelMode.AUTO)
    val modelMode: StateFlow<GeminiModelMode> = _modelMode.asStateFlow()

    // F8: single source of truth for analysis status
    private val _analysisUiState = MutableStateFlow<AnalysisUiState>(AnalysisUiState.Idle)
    val analysisUiState: StateFlow<AnalysisUiState> = _analysisUiState.asStateFlow()

    private var analysisJob: Job? = null
    private var amplitudeCollectJob: Job? = null
    private var promptRefreshJob: Job? = null

    /** Permission request that resumes the action the user actually tapped (start/retry/drill). */
    var pendingAction: (() -> Unit)? = null

    var recordedAudioFile: File? = null
        private set

    // Feature 11: Task Repetition (Zhang 2023) — Previous attempt for the same prompt
    private val _previousAttempt = MutableStateFlow<SessionEntity?>(null)
    val previousAttempt: StateFlow<SessionEntity?> = _previousAttempt.asStateFlow()

    // Active micro-drill reminder carried into RecordingScreen when user taps "Practice Again"
    private val _activeDrillReminder = MutableStateFlow<Pair<String, String>?>(null)
    val activeDrillReminder: StateFlow<Pair<String, String>?> = _activeDrillReminder.asStateFlow()

    // Feature 19: "Say it again" re-drill loop (Lyster & Saito 2010)
    private val _redrillTarget = MutableStateFlow<RedrillTarget?>(null)
    val redrillTarget: StateFlow<RedrillTarget?> = _redrillTarget.asStateFlow()

    private val _redrillBaseline = MutableStateFlow<SpeechMetrics?>(null)
    val redrillBaseline: StateFlow<SpeechMetrics?> = _redrillBaseline.asStateFlow()

    private val _redrillAttempt = MutableStateFlow(0)
    val redrillAttempt: StateFlow<Int> = _redrillAttempt.asStateFlow()

    private val _redrillCounts = MutableStateFlow>(emptyMap())
    val redrillCounts: StateFlow> = _redrillCounts.asStateFlow()

    private var lastInsertedSessionId: Long? = null

    private val _todayPracticedMinutes = MutableStateFlow(0)
    val todayPracticedMinutes: StateFlow<Int> = _todayPracticedMinutes.asStateFlow()

    private val _showGoalDialog = MutableStateFlow(false)
    val showGoalDialog: StateFlow<Boolean> = _showGoalDialog.asStateFlow()

    // Milestone Badges & Rewards (F2: computed from the Room session log)
    private val _totalPracticeMinutes = MutableStateFlow(0)
    val totalPracticeMinutes: StateFlow<Int> = _totalPracticeMinutes.asStateFlow()

    private val _streakDays = MutableStateFlow(0)
    val streakDays: StateFlow<Int> = _streakDays.asStateFlow()

    private val _avgWpm = MutableStateFlow(0)
    val avgWpm: StateFlow<Int> = _avgWpm.asStateFlow()

    private val _selectedBadge = MutableStateFlow<MilestoneBadge?>(null)
    val selectedBadge: StateFlow<MilestoneBadge?> = _selectedBadge.asStateFlow()

    private val _recentUnlockedBadge = MutableStateFlow<MilestoneBadge?>(null)
    val recentUnlockedBadge: StateFlow<MilestoneBadge?> = _recentUnlockedBadge.asStateFlow()

    private val _badges = MutableStateFlow(baseBadges())
    val badges: StateFlow<List<MilestoneBadge>> = _badges.asStateFlow()

    // Adaptive prompt, difficulty (1..5), and rotation state
    private val _userLevel = MutableStateFlow(CefrLevel.B1)
    val userLevel: StateFlow<CefrLevel> = _userLevel.asStateFlow()

    private val _currentDifficulty = MutableStateFlow(2)
    val currentDifficulty: StateFlow<Int> = _currentDifficulty.asStateFlow()

    private var strongStreak: Int = 0
    private var lastTopicBucketIndex: Int = -1
    private val recentPromptTexts = mutableListOf<String>()
    private val recentFallbackIds = ArrayDeque<String>(6)
    private val practicedPromptIds = mutableSetOf<String>()

    /** Pre-generated AI question ready from the last session for zero-wait switching. */
    private var preloadedNextPrompt: AdaptivePrompt? = null

    private val _isLoadingNewPrompt = MutableStateFlow(false)
    val isLoadingNewPrompt: StateFlow<Boolean> = _isLoadingNewPrompt.asStateFlow()

    private val _currentPrompt = MutableStateFlow(
        AdaptivePrompt.fromLibraryFallback(
            prompt = PromptLibrary.prompts.random(),
            framework = SpeakingFramework.PREP,
            difficulty = 2,
            topicBucket = TopicBucket.EVERYDAY_LIFE,
            why = "Warm-up prompt to calibrate your baseline."
        )
    )
    val currentPrompt: StateFlow<AdaptivePrompt> = _currentPrompt.asStateFlow()

    private val _showOnboarding = MutableStateFlow(false)
    val showOnboarding: StateFlow<Boolean> = _showOnboarding.asStateFlow()

    init {
        viewModelScope.launch {
            _dailyGoalMinutes.value = prefs.dailyGoalMinutes.first()
            _userLevel.value = prefs.userLevel.first()
            _showOnboarding.value = !prefs.onboardingDone.first()
            _currentDifficulty.value = prefs.currentDifficulty.first()
            strongStreak = prefs.strongStreak.first()
            lastTopicBucketIndex = prefs.lastTopicBucketIndex.first()
            _modelMode.value = prefs.modelMode.first()
            recentPromptTexts.clear()
            recentPromptTexts.addAll(prefs.recentPromptTexts.first())

            // Start directly on the saved next question if one exists on-device.
            val savedPrompt = prefs.savedNextPrompt.first()
            practicedPromptIds.addAll(sessionDao.getRecentSessions(1000).map { it.promptId })
            if (savedPrompt != null) {
                _currentPrompt.value = savedPrompt
            } else if (_currentPrompt.value.id in practicedPromptIds) {
                _currentPrompt.value = buildFallbackPrompt(
                    framework = SpeakingFramework.PREP,
                    difficulty = _currentDifficulty.value,
                    bucket = TopicBucket.EVERYDAY_LIFE,
                    why = "Fresh starter prompt from your practice library."
                )
            }

            launch { prefs.dailyGoalMinutes.collect { _dailyGoalMinutes.value = it } }
            launch { prefs.userLevel.collect { _userLevel.value = it } }
            launch { prefs.modelMode.collect { _modelMode.value = it } }
            refreshProgress()
        }
    }

    private fun buildFallbackPrompt(
        framework: SpeakingFramework,
        difficulty: Int,
        bucket: TopicBucket,
        why: String
    ): AdaptivePrompt {
        val exclude = recentFallbackIds.toSet() + _currentPrompt.value.id
        val all = PromptLibrary.prompts
        val chosen = all.filter { it.id !in exclude && it.id !in practicedPromptIds }.randomOrNull()
            ?: all.filter { it.id !in exclude }.randomOrNull()
            ?: all.random()
        return AdaptivePrompt.fromLibraryFallback(
            prompt = chosen,
            framework = framework,
            difficulty = difficulty,
            topicBucket = bucket,
            why = why
        )
    }

    /** Recomputes all progress numbers from the Room session log (F2). */
    private suspend fun refreshProgress() {
        val today = currentEpochDay()
        _totalPracticeMinutes.value = (sessionDao.totalDurationSec() / 60).toInt()
        _todayPracticedMinutes.value = (sessionDao.durationSecOn(today) / 60).toInt()
        _streakDays.value = StreakCalculator.computeStreak(sessionDao.activeEpochDays(), today)
        _avgWpm.value = sessionDao.avgWpmReal().toInt()

        val sessionCount = sessionDao.count()
        val totalMinutes = _totalPracticeMinutes.value
        val bestScore = sessionDao.bestScoreReal()
        val pacingSessions = sessionDao.pacingSessionCount()
        val longestSec = sessionDao.longestSessionSec()
        val streak = _streakDays.value

        val previouslyUnlocked = _badges.value.filter { it.isUnlocked }.map { it.id }.toSet()
        _badges.value = _badges.value.map { badge ->
            when (badge.id) {
                "streak_7" -> badge.copy(current = streak, isUnlocked = streak >= 7)
                "practice_1hr" -> badge.copy(current = totalMinutes, isUnlocked = totalMinutes >= 60)
                "first_drill" -> badge.copy(current = minOf(sessionCount, 1), isUnlocked = sessionCount >= 1)
                "pacing_master" -> badge.copy(current = minOf(pacingSessions, 3), isUnlocked = pacingSessions >= 3)
                "fluency_ace" -> badge.copy(current = bestScore, isUnlocked = bestScore >= 90)
                "long_turn_pro" -> badge.copy(current = minOf(longestSec, 120), isUnlocked = longestSec >= 120)
                else -> badge
            }
        }
        _recentUnlockedBadge.value =
            _badges.value.firstOrNull { it.isUnlocked && it.id !in previouslyUnlocked }
    }

    private fun currentEpochDay(): Long {
        val now = System.currentTimeMillis()
        return (now + java.util.TimeZone.getDefault().getOffset(now)) / 86_400_000L
    }

    fun selectBadge(badge: MilestoneBadge?) {
        _selectedBadge.value = badge
    }

    fun setDailyGoalMinutes(minutes: Int) {
        val coerced = minutes.coerceIn(1, 120)
        _dailyGoalMinutes.value = coerced
        viewModelScope.launch { prefs.setDailyGoalMinutes(coerced) }
    }

    fun setModelMode(mode: GeminiModelMode) {
        _modelMode.value = mode
        viewModelScope.launch { prefs.setModelMode(mode) }
    }

    fun completeOnboarding() {
        _showOnboarding.value = false
        viewModelScope.launch { prefs.setOnboardingDone() }
    }

    fun openGoalDialog() {
        _showGoalDialog.value = true
    }

    fun closeGoalDialog() {
        _showGoalDialog.value = false
    }

    fun selectPreset(preset: TimerPreset) {
        _selectedPreset.value = preset
        _totalTargetSeconds.value = preset.durationSeconds
    }

    /**
     * Switches to the next prompt:
     * 1. If an AI-written prompt was preloaded by the last session, switches immediately (zero wait).
     * 2. Otherwise asks Gemini for a fresh AI question and falls back to the 54-question library if offline.
     */
    fun requestNewPrompt() {
        _previousAttempt.value = null
        _activeDrillReminder.value = null
        clearRedrillState()

        val prev = _currentPrompt.value
        recentFallbackIds.addLast(prev.id)
        while (recentFallbackIds.size > 5) recentFallbackIds.removeFirst()

        val ready = preloadedNextPrompt
        if (ready != null && !ready.text.equals(prev.text, ignoreCase = true)) {
            preloadedNextPrompt = null
            _currentPrompt.value = ready
            viewModelScope.launch {
                prefs.saveNextPrompt(ready)
            }
            return
        }

        promptRefreshJob?.cancel()
        promptRefreshJob = viewModelScope.launch {
            _isLoadingNewPrompt.value = true
            try {
                val ctx = buildAdaptiveContext(isRedrill = false)
                val aiPrompt = geminiService.generateNextQuestion(
                    adaptiveContext = ctx,
                    modelMode = _modelMode.value
                )
                val (nextBucket, nextIdx) = AdaptiveEngine.nextTopicBucket(lastTopicBucketIndex)
                lastTopicBucketIndex = nextIdx
                prefs.setLastTopicBucketIndex(nextIdx)

                val chosen = aiPrompt ?: buildFallbackPrompt(
                    framework = ctx.nextFramework,
                    difficulty = _currentDifficulty.value,
                    bucket = nextBucket,
                    why = "Offline fallback from your practice library."
                )
                _currentPrompt.value = chosen
                prefs.saveNextPrompt(chosen)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val (nextBucket, nextIdx) = AdaptiveEngine.nextTopicBucket(lastTopicBucketIndex)
                lastTopicBucketIndex = nextIdx
                val fallback = buildFallbackPrompt(
                    framework = AdaptiveEngine.pickNextFramework(
                        listOf(_currentPrompt.value.framework.code),
                        emptyMap()
                    ),
                    difficulty = _currentDifficulty.value,
                    bucket = nextBucket,
                    why = "Offline fallback from your practice library."
                )
                _currentPrompt.value = fallback
                prefs.saveNextPrompt(fallback)
            } finally {
                _isLoadingNewPrompt.value = false
            }
        }
    }

    /**
     * Builds the last 4–5 session summary, missed-step counts, rotating framework,
     * topic bucket, and recent 15 asked questions for Gemini.
     */
    private suspend fun buildAdaptiveContext(isRedrill: Boolean): AdaptiveAnalysisContext {
        val recentReal = sessionDao.getRecentRealSessions(5)
        val recentFrameworks = buildList {
            add(_currentPrompt.value.framework.code)
            recentReal.forEach { add(it.framework) }
        }
        val missedByFramework = mutableMapOf<SpeakingFramework, Int>()
        recentReal.forEach { session ->
            val fw = SpeakingFramework.fromCode(session.framework)
            val missedCount = session.missedSteps
                .split(",")
                .map { it.trim() }
                .count { it.isNotEmpty() }
            if (missedCount > 0) {
                missedByFramework[fw] = (missedByFramework[fw] ?: 0) + missedCount
            }
        }
        val nextFramework = AdaptiveEngine.pickNextFramework(recentFrameworks, missedByFramework)
        val (nextBucket, _) = AdaptiveEngine.nextTopicBucket(lastTopicBucketIndex)

        val summary = recentReal.joinToString("\n") { s ->
            val topic = s.promptText.ifBlank {
                PromptLibrary.prompts.firstOrNull { it.id == s.promptId }?.text ?: "custom prompt"
            }
            val missedLabel = s.missedSteps.ifBlank { "none" }
            "- [${s.framework} L${s.difficulty}] \"$topic\": score ${s.score}, grammar ${s.accuracy}%, " +
                "${s.wpm} WPM, ${s.pauses} pauses, ${s.fillers} fillers, missed steps: $missedLabel"
        }

        val combinedRecentQuestions = buildList {
            add(_currentPrompt.value.text)
            recentPromptTexts.forEach { q ->
                if (none { it.equals(q, ignoreCase = true) }) add(q)
            }
        }.take(15)

        return AdaptiveAnalysisContext(
            activeFramework = _currentPrompt.value.framework,
            currentDifficulty = _currentDifficulty.value,
            strongStreak = strongStreak,
            recentSessionsSummary = summary,
            recentPromptTexts = combinedRecentQuestions,
            nextFramework = nextFramework,
            nextTopicBucket = nextBucket,
            isRedrill = isRedrill
        )
    }

    /** Feature 11 + Live Spotlight: Retries the same prompt while carrying the matched micro-drill reminder. */
    fun retryCurrentPrompt(context: Context? = null) {
        val sp = _metrics.value.spotlight
        _activeDrillReminder.value = if (
            sp.primaryIssue != FocusIssueType.NONE &&
            sp.matchedDrillTitle.isNotBlank() &&
            sp.matchedDrillAction.isNotBlank()
        ) {
            sp.matchedDrillTitle to sp.matchedDrillAction
        } else {
            null
        }
        clearRedrillState()
        startRecording(context, preserveDrillReminder = true)
    }

    /**
     * Switches to the preloaded AI next question immediately (or falls back to library)
     * and launches a fresh recording right from the Result screen.
     */
    fun practiceNextPrompt(context: Context? = null) {
        _previousAttempt.value = null
        _activeDrillReminder.value = null
        clearRedrillState()
        val prev = _currentPrompt.value
        val ready = preloadedNextPrompt
        if (ready != null && !ready.text.equals(prev.text, ignoreCase = true)) {
            preloadedNextPrompt = null
            _currentPrompt.value = ready
            viewModelScope.launch { prefs.saveNextPrompt(ready) }
        } else {
            val (nextBucket, nextIdx) = AdaptiveEngine.nextTopicBucket(lastTopicBucketIndex)
            lastTopicBucketIndex = nextIdx
            val fallback = buildFallbackPrompt(
                framework = AdaptiveEngine.pickNextFramework(listOf(prev.framework.code), emptyMap()),
                difficulty = _currentDifficulty.value,
                bucket = nextBucket,
                why = "Next prompt from your practice library."
            )
            _currentPrompt.value = fallback
            viewModelScope.launch {
                prefs.setLastTopicBucketIndex(nextIdx)
                prefs.saveNextPrompt(fallback)
            }
        }
        startRecording(context)
    }

    /**
     * Feature 19: starts a focused 30-second re-drill of one sentence correction
     * from the current result.
     */
    fun startRedrill(index: Int, context: Context? = null) {
        val corrections = _metrics.value.sentenceCorrections
        if (index !in corrections.indices) return
        if (_appState.value == AppState.Analyzing) return
        analysisJob?.cancel()
        val correction = corrections[index]
        _redrillBaseline.value = _metrics.value
        _redrillTarget.value = RedrillTarget(
            index = index,
            ownSentence = correction.ownSentence,
            correctedSentence = correction.correctedSentence,
            rule = correction.rule
        )
        _previousAttempt.value = null
        _activeDrillReminder.value = null
        _analysisUiState.value = AnalysisUiState.Idle
        _selectedPreset.value = TimerPreset.THIRTY_SEC
        _totalTargetSeconds.value = TimerPreset.THIRTY_SEC.durationSeconds
        _elapsedSeconds.value = 0
        _isPaused.value = false
        _appState.value = AppState.Recording
        beginCapture(context)
    }

    /** Test-only: seeds result metrics so flows can be exercised without Gemini. */
    @VisibleForTesting
    fun setMetricsForTest(metrics: SpeechMetrics) {
        _metrics.value = metrics
    }

    /** Feature 19: abandons the active re-drill and returns to the parent result. */
    fun cancelRedrill() {
        _redrillTarget.value = null
        audioRecorderManager?.stopRecording()
        amplitudeCollectJob?.cancel()
        amplitudeCollectJob = null
        _audioAmplitude.value = 0f
        if (_appState.value == AppState.Recording) {
            _appState.value = AppState.Result
        }
    }

    private fun clearRedrillState() {
        _redrillTarget.value = null
        _redrillBaseline.value = null
        _redrillAttempt.value = 0
        _redrillCounts.value = emptyMap()
    }

    fun startRecording(context: Context? = null, preserveDrillReminder: Boolean = false) {
        if (_appState.value == AppState.Analyzing) return
        analysisJob?.cancel()
        clearRedrillState()
        if (!preserveDrillReminder) _activeDrillReminder.value = null
        _analysisUiState.value = AnalysisUiState.Idle
        _totalTargetSeconds.value = _selectedPreset.value.durationSeconds
        _elapsedSeconds.value = 0
        _isPaused.value = false
        _appState.value = AppState.Recording
        beginCapture(context)
    }

    private fun beginCapture(context: Context?) {
        if (context != null) {
            val manager = audioRecorderManager ?: AudioRecorderManager(context.applicationContext, viewModelScope).also {
                audioRecorderManager = it
            }
            if (manager.hasRecordPermission()) {
                if (manager.startRecording().isSuccess) {
                    amplitudeCollectJob?.cancel()
                    amplitudeCollectJob = viewModelScope.launch {
                        manager.amplitude.collect { amp ->
                            _audioAmplitude.value = amp
                        }
                    }
                }
            }
        }
    }

    fun togglePause() {
        val manager = audioRecorderManager ?: return
        if (_isPaused.value) {
            if (manager.resume()) _isPaused.value = false
        } else {
            if (manager.pause()) _isPaused.value = true
        }
    }

    fun addSeconds(extraSeconds: Int) {
        _totalTargetSeconds.value += extraSeconds
    }

    fun tickTimer() {
        if (_appState.value != AppState.Recording || _isPaused.value) return
        _elapsedSeconds.value += 1
        val target = _totalTargetSeconds.value
        if (target > 0 && _elapsedSeconds.value >= target) {
            stopRecording()
        }
    }

    fun stopRecording() {
        if (_appState.value != AppState.Recording) return
        _appState.value = AppState.Analyzing
        recordedAudioFile = audioRecorderManager?.stopRecording()
        amplitudeCollectJob?.cancel()
        amplitudeCollectJob = null
        _audioAmplitude.value = 0f
        launchAnalysis()
    }

    fun retryAnalysis() {
        if (_appState.value == AppState.Analyzing || recordedAudioFile == null) return
        _appState.value = AppState.Analyzing
        launchAnalysis()
    }

    fun clearAnalysisError() {
        if (_analysisUiState.value is AnalysisUiState.Error) {
            _analysisUiState.value = AnalysisUiState.Idle
        }
    }

    private fun setLoadingStep(step: String) {
        _analysisUiState.value = AnalysisUiState.Loading(step)
    }

    /**
     * Single-call Gemini analysis: evaluates live audio, builds Spotlight + 3-layer feedback,
     * updates adaptive difficulty, and stores the pre-generated next AI question on-device.
     * Jumps straight to ResultScreen with no Self-Assessment pop-up.
     */
    private fun launchAnalysis() {
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            val audio = recordedAudioFile
            if (audio == null || !audio.exists() || audio.length() < 2_000) {
                _analysisUiState.value = AnalysisUiState.Error(
                    "No microphone audio was captured. Check mic permission and try again."
                )
                _appState.value = AppState.Dashboard
                return@launch
            }
            setLoadingStep("Sending live audio to Gemini AI...")
            delay(350)
            setLoadingStep("Analyzing fillers, structure, phrasing & preparing your next prompt...")

            val elapsed = _elapsedSeconds.value.coerceAtLeast(10)
            val target = _totalTargetSeconds.value
            val prompt = _currentPrompt.value
            val redrill = _redrillTarget.value

            try {
                val adaptiveContext = buildAdaptiveContext(isRedrill = redrill != null)
                val feedbackResult = geminiService.analyzeSpeech(
                    audioFile = recordedAudioFile,
                    referencePrompt = prompt.text,
                    elapsedSeconds = elapsed,
                    modelMode = _modelMode.value,
                    adaptiveContext = adaptiveContext
                )

                setLoadingStep("Building your live feedback card...")
                delay(200)

                val cefrLabel: String
                val cefrJustification: String
                if (feedbackResult.isRealAiGenerated && feedbackResult.cefr != null) {
                    cefrLabel = feedbackResult.cefr
                    cefrJustification = feedbackResult.cefrJustification
                } else {
                    val level = CefrMapper.mapToCefr(
                        score = feedbackResult.pronunciationScore,
                        accuracy = feedbackResult.accuracy,
                        wpm = feedbackResult.wpm,
                        pauses = feedbackResult.pauses
                    )
                    cefrLabel = level.label
                    cefrJustification = ""
                }

                _metrics.value = SpeechMetrics(
                    score = feedbackResult.pronunciationScore,
                    cefr = cefrLabel,
                    cefrJustification = cefrJustification,
                    wpm = feedbackResult.wpm,
                    pauses = feedbackResult.pauses,
                    fillers = feedbackResult.fillers,
                    accuracy = feedbackResult.accuracy,
                    durationSeconds = elapsed,
                    targetDurationSeconds = target,
                    transcription = feedbackResult.transcription,
                    feedback = feedbackResult.recommendations,
                    pronunciationScore = feedbackResult.pronunciationScore,
                    accentClarityScore = feedbackResult.accentClarityScore,
                    detectedAccentProfile = feedbackResult.detectedAccentProfile,
                    pronunciationFeedback = feedbackResult.pronunciationFeedback,
                    accentFeedback = feedbackResult.accentFeedback,
                    phoneticTips = feedbackResult.phoneticTips,
                    isRealAiGenerated = feedbackResult.isRealAiGenerated,
                    sentenceCorrections = feedbackResult.sentenceCorrections,
                    improvedVersion = feedbackResult.improvedVersion,
                    wordUpgrades = feedbackResult.wordUpgrades,
                    fillerBreakdown = feedbackResult.fillerBreakdown,
                    directFixes = feedbackResult.directFixes,
                    betterVersions = feedbackResult.betterVersions,
                    frameworkCheck = feedbackResult.frameworkCheck,
                    extraMetrics = feedbackResult.extraMetrics,
                    spotlight = feedbackResult.spotlight,
                    modelUsed = feedbackResult.modelUsed
                )

                val prev = sessionDao.getPreviousSessionForPrompt(prompt.id)
                _previousAttempt.value = prev

                val parentId = if (redrill != null) lastInsertedSessionId else null
                val priorRedrills = if (parentId != null) sessionDao.countRedrills(parentId) else 0
                val missedStepsCsv = feedbackResult.frameworkCheck.missedSteps.joinToString(",")

                val insertedId = sessionDao.insert(
                    SessionEntity(
                        epochDay = currentEpochDay(),
                        timestamp = System.currentTimeMillis(),
                        durationSec = elapsed,
                        score = feedbackResult.pronunciationScore,
                        wpm = feedbackResult.wpm,
                        pauses = feedbackResult.pauses,
                        fillers = feedbackResult.fillers,
                        accuracy = feedbackResult.accuracy,
                        cefr = cefrLabel,
                        promptId = prompt.id,
                        isDemo = !feedbackResult.isRealAiGenerated,
                        audioPath = recordedAudioFile?.absolutePath,
                        parentSessionId = parentId,
                        isRedrill = redrill != null,
                        drillIndex = redrill?.index ?: -1,
                        promptText = prompt.text,
                        framework = prompt.framework.code,
                        difficulty = prompt.difficulty,
                        topicBucket = prompt.topicBucket.label,
                        missedSteps = missedStepsCsv,
                        primaryIssue = feedbackResult.spotlight.primaryIssue.code
                    )
                )
                lastInsertedSessionId = insertedId
                practicedPromptIds.add(prompt.id)

                if (redrill != null) {
                    _redrillAttempt.value = priorRedrills + 1
                    _redrillCounts.value = _redrillCounts.value +
                        (redrill.index to ((_redrillCounts.value[redrill.index] ?: 0) + 1))
                    _redrillTarget.value = null
                } else if (feedbackResult.isRealAiGenerated) {
                    // Record asked prompt to prevent repeats in future AI questions.
                    recentPromptTexts.removeAll { it.equals(prompt.text, ignoreCase = true) }
                    recentPromptTexts.add(0, prompt.text)
                    while (recentPromptTexts.size > 15) recentPromptTexts.removeAt(recentPromptTexts.lastIndex)
                    prefs.appendRecentPromptText(prompt.text)

                    // Update difficulty deterministically (+1 after 3 strong sessions, -1 after 1 rough one).
                    val (nextDiff, nextStreak) = AdaptiveEngine.updateDifficulty(
                        currentDifficulty = _currentDifficulty.value,
                        strongStreak = strongStreak,
                        score = feedbackResult.pronunciationScore,
                        accuracy = feedbackResult.accuracy,
                        fillers = feedbackResult.fillers,
                        missedStepCount = feedbackResult.frameworkCheck.missedSteps.size
                    )
                    _currentDifficulty.value = nextDiff
                    strongStreak = nextStreak
                    prefs.saveDifficultyState(nextDiff, nextStreak)

                    // Advance topic bucket and save the AI-written next question on-device (zero wait on New prompt / next launch).
                    val (nextBucket, nextIdx) = AdaptiveEngine.nextTopicBucket(lastTopicBucketIndex)
                    lastTopicBucketIndex = nextIdx
                    prefs.setLastTopicBucketIndex(nextIdx)

                    val preparedNext = feedbackResult.nextQuestion?.copy(
                        difficulty = nextDiff,
                        framework = adaptiveContext.nextFramework,
                        topicBucket = nextBucket
                    ) ?: buildFallbackPrompt(
                        framework = adaptiveContext.nextFramework,
                        difficulty = nextDiff,
                        bucket = nextBucket,
                        why = "Next prompt ready based on your recent session."
                    )
                    preloadedNextPrompt = preparedNext
                    prefs.saveNextPrompt(preparedNext)
                }

                refreshProgress()
                _analysisUiState.value = AnalysisUiState.Idle
                _activeDrillReminder.value = null
                // Jump straight to live results (no Self-Assessment pop-up).
                _appState.value = AppState.Result
            } catch (e: CancellationException) {
                throw e
            } catch (e: AnalysisException) {
                _analysisUiState.value =
                    AnalysisUiState.Error(e.message ?: "Analysis failed. Retry when online.")
                _appState.value = AppState.Dashboard
            } catch (e: Exception) {
                _analysisUiState.value =
                    AnalysisUiState.Error("Something went wrong (${e.message}). Retry the analysis.")
                _appState.value = AppState.Dashboard
            }
        }
    }

    fun backToDashboard() {
        clearRedrillState()
        _activeDrillReminder.value = null
        // Surface the newly generated AI question when returning home so it's ready right away.
        preloadedNextPrompt?.let { ready ->
            preloadedNextPrompt = null
            _currentPrompt.value = ready
        }
        _appState.value = AppState.Dashboard
    }

    override fun onCleared() {
        analysisJob?.cancel()
        amplitudeCollectJob?.cancel()
        promptRefreshJob?.cancel()
        audioRecorderManager?.release()
        super.onCleared()
    }

    companion object {
        fun baseBadges(): List<MilestoneBadge> = listOf(
            MilestoneBadge(
                id = "streak_7",
                title = "7-Day Streak",
                description = "Practiced speaking consistently for 7 consecutive days without skipping.",
                category = "Consistency",
                current = 0,
                target = 7,
                unit = "days",
                icon = Icons.Default.Whatshot,
                accentColor = Color(0xFFEA580C),
                isUnlocked = false
            ),
            MilestoneBadge(
                id = "practice_1hr",
                title = "1 Hour Practiced",
                description = "Reached 60 minutes of cumulative active speaking practice time.",
                category = "Endurance",
                current = 0,
                target = 60,
                unit = "min",
                icon = Icons.Default.HourglassBottom,
                accentColor = BluePrimary,
                isUnlocked = false
            ),
            MilestoneBadge(
                id = "first_drill",
                title = "First Drill",
                description = "Completed your initial timed fluency practice drill.",
                category = "Foundation",
                current = 0,
                target = 1,
                unit = "drill",
                icon = Icons.Default.WorkspacePremium,
                accentColor = SuccessGreen,
                isUnlocked = false
            ),
            MilestoneBadge(
                id = "pacing_master",
                title = "Pacing Master",
                description = "Maintain speech rate within target 120–150 WPM for 3 sessions.",
                category = "Fluency",
                current = 0,
                target = 3,
                unit = "sessions",
                icon = Icons.Default.Speed,
                accentColor = Color(0xFF7C3AED),
                isUnlocked = false
            ),
            MilestoneBadge(
                id = "fluency_ace",
                title = "Fluency Ace",
                description = "Score 90+ overall fluency rating with high grammar accuracy.",
                category = "Excellence",
                current = 0,
                target = 90,
                unit = "score",
                icon = Icons.Default.EmojiEvents,
                accentColor = WarningAmber,
                isUnlocked = false
            ),
            MilestoneBadge(
                id = "long_turn_pro",
                title = "Long-Turn Pro",
                description = "Complete a demanding 2-minute IELTS long-turn speaking drill.",
                category = "Challenge",
                current = 0,
                target = 120,
                unit = "sec",
                icon = Icons.Default.Mic,
                accentColor = Color(0xFF4F46E5),
                isUnlocked = false
            )
        )
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val themePrefs = getSharedPreferences("openspeech_theme", Context.MODE_PRIVATE)
        ThemeState.isDark = if (themePrefs.contains("dark")) {
            themePrefs.getBoolean("dark", false)
        } else {
            (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        setContent {
            val dark = ThemeState.isDark
            SideEffect {
                val bars = if (dark) {
                    androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    androidx.activity.SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            OpenSpeechTheme(darkTheme = dark, dynamicColor = !dark) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = BackgroundLight,
                    contentWindowInsets = WindowInsets.safeDrawing
                ) { innerPadding ->
                    OpenSpeechApp(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

@Composable
fun OpenSpeechApp(modifier: Modifier = Modifier, viewModel: SpeechViewModel = viewModel()) {
    val context = LocalContext.current
    val state by viewModel.appState.collectAsState()
    val badges by viewModel.badges.collectAsState()
    val selectedBadge by viewModel.selectedBadge.collectAsState()
    val streakDays by viewModel.streakDays.collectAsState()
    val totalPracticeMinutes by viewModel.totalPracticeMinutes.collectAsState()
    val recentUnlockedBadge by viewModel.recentUnlockedBadge.collectAsState()
    val dailyGoalMinutes by viewModel.dailyGoalMinutes.collectAsState()
    val todayPracticedMinutes by viewModel.todayPracticedMinutes.collectAsState()
    val showGoalDialog by viewModel.showGoalDialog.collectAsState()
    val audioAmplitude by viewModel.audioAmplitude.collectAsState()
    val analysisUiState by viewModel.analysisUiState.collectAsState()
    val currentPrompt by viewModel.currentPrompt.collectAsState()
    val isLoadingNewPrompt by viewModel.isLoadingNewPrompt.collectAsState()
    val modelMode by viewModel.modelMode.collectAsState()
    val avgWpm by viewModel.avgWpm.collectAsState()
    val showOnboarding by viewModel.showOnboarding.collectAsState()
    val previousAttempt by viewModel.previousAttempt.collectAsState()
    val activeDrillReminder by viewModel.activeDrillReminder.collectAsState()
    val analysisStepMessage = (analysisUiState as? AnalysisUiState.Loading)?.step
        ?: "Analyzing your speech with Gemini AI..."
    val analysisError = (analysisUiState as? AnalysisUiState.Error)?.message

    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            hasAudioPermission = granted
            if (granted) viewModel.pendingAction?.invoke()
            viewModel.pendingAction = null
        }
    )

    fun withMicPermission(action: () -> Unit) {
        if (hasAudioPermission) {
            action()
        } else {
            viewModel.pendingAction = action
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Crossfade(
        targetState = state,
        label = "AppStateCrossfade",
        animationSpec = tween(250),
        modifier = modifier.fillMaxSize()
    ) { currentState ->
        when (currentState) {
            AppState.Dashboard -> DashboardScreen(
                prompt = currentPrompt,
                isLoadingNewPrompt = isLoadingNewPrompt,
                selectedModelMode = modelMode,
                selectedPreset = viewModel.selectedPreset.collectAsState().value,
                badges = badges,
                streakDays = streakDays,
                totalPracticeMinutes = totalPracticeMinutes,
                dailyGoalMinutes = dailyGoalMinutes,
                todayPracticedMinutes = todayPracticedMinutes,
                avgWpm = avgWpm,
                hasRecordPermission = hasAudioPermission,
                analysisError = analysisError,
                onRetryAnalysis = { viewModel.retryAnalysis() },
                onDismissError = { viewModel.clearAnalysisError() },
                onNewPrompt = { viewModel.requestNewPrompt() },
                onSelectModelMode = { viewModel.setModelMode(it) },
                onOpenGoalDialog = { viewModel.openGoalDialog() },
                onBadgeClick = { viewModel.selectBadge(it) },
                onSelectPreset = { viewModel.selectPreset(it) },
                onStartPractice = {
                    withMicPermission { viewModel.startRecording(context) }
                }
            )
            AppState.Recording -> RecordingScreen(
                prompt = currentPrompt.text,
                totalDuration = viewModel.totalTargetSeconds.collectAsState().value,
                elapsedSeconds = viewModel.elapsedSeconds.collectAsState().value,
                isPaused = viewModel.isPaused.collectAsState().value,
                amplitude = audioAmplitude,
                hasRecordPermission = hasAudioPermission,
                redrillTarget = viewModel.redrillTarget.collectAsState().value,
                activeFramework = currentPrompt.framework,
                activeDrillReminder = activeDrillReminder,
                onRequestPermission = {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onTogglePause = { viewModel.togglePause() },
                onAddSeconds = { viewModel.addSeconds(it) },
                onTick = { viewModel.tickTimer() },
                onCancelRedrill = { viewModel.cancelRedrill() },
                onStop = { viewModel.stopRecording() }
            )
            AppState.Analyzing -> AnalyzingScreen(
                stepMessage = analysisStepMessage
            )
            AppState.Result -> ResultScreen(
                metrics = viewModel.metrics.collectAsState().value,
                dailyGoalMinutes = dailyGoalMinutes,
                todayPracticedMinutes = todayPracticedMinutes,
                streakDays = streakDays,
                recentBadge = recentUnlockedBadge,
                audioFile = viewModel.recordedAudioFile,
                previousAttempt = previousAttempt,
                redrillBaseline = viewModel.redrillBaseline.collectAsState().value,
                redrillAttempt = viewModel.redrillAttempt.collectAsState().value,
                redrillCounts = viewModel.redrillCounts.collectAsState().value,
                onBadgeClick = { viewModel.selectBadge(it) },
                onRetryPrompt = {
                    withMicPermission { viewModel.retryCurrentPrompt(context) }
                },
                onStartRedrill = { index ->
                    withMicPermission { viewModel.startRedrill(index, context) }
                },
                onPracticeAgain = {
                    withMicPermission { viewModel.practiceNextPrompt(context) }
                },
                onShare = {
                    ShareProgressHelper.launchShareSheet(
                        context = context,
                        metrics = viewModel.metrics.value,
                        streakDays = streakDays
                    )
                },
                onBack = { viewModel.backToDashboard() }
            )
        }
    }

    if (showGoalDialog) {
        DailyGoalDialog(
            currentGoalMinutes = dailyGoalMinutes,
            onSaveGoal = { newGoal ->
                viewModel.setDailyGoalMinutes(newGoal)
                viewModel.closeGoalDialog()
            },
            onDismiss = { viewModel.closeGoalDialog() }
        )
    }

    if (selectedBadge != null) {
        MilestoneDetailDialog(
            badge = selectedBadge,
            onDismiss = { viewModel.selectBadge(null) }
        )
    }

    if (showOnboarding) {
        OnboardingDialog(
            onContinue = { viewModel.completeOnboarding() }
        )
    }
}

/**
 * Clean, distraction-free Dashboard with Adaptive Prompt, Model Selector & Timer Selector.
 */
@Composable
fun DashboardScreen(
    prompt: AdaptivePrompt,
    isLoadingNewPrompt: Boolean = false,
    selectedModelMode: GeminiModelMode = GeminiModelMode.AUTO,
    selectedPreset: TimerPreset,
    badges: List<MilestoneBadge>,
    streakDays: Int,
    totalPracticeMinutes: Int,
    dailyGoalMinutes: Int,
    todayPracticedMinutes: Int,
    avgWpm: Int = 0,
    hasRecordPermission: Boolean = true,
    analysisError: String? = null,
    onRetryAnalysis: () -> Unit = {},
    onDismissError: () -> Unit = {},
    onNewPrompt: () -> Unit = {},
    onSelectModelMode: (GeminiModelMode) -> Unit = {},
    onOpenGoalDialog: () -> Unit,
    onBadgeClick: (MilestoneBadge) -> Unit,
    onSelectPreset: (TimerPreset) -> Unit,
    onStartPractice: () -> Unit
) {
    val hapticHelper = rememberHapticHelper()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(top = 24.dp, bottom = 36.dp)
    ) {
        item {
            if (analysisError != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analysis_error_card"),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = WarningRedSurface),
                    border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Analysis failed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = analysisError,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onRetryAnalysis,
                                modifier = Modifier.testTag("analysis_retry_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = BluePrimary)
                            ) {
                                Text("Retry")
                            }
                            OutlinedButton(onClick = onDismissError) {
                                Text("Dismiss", color = TextSecondary)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            val themeContext = LocalContext.current
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Open Speech",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    ),
                    modifier = Modifier.align(Alignment.Center)
                )
                IconButton(
                    onClick = {
                        ThemeState.isDark = !ThemeState.isDark
                        themeContext.getSharedPreferences("openspeech_theme", Context.MODE_PRIVATE)
                            .edit().putBoolean("dark", ThemeState.isDark).apply()
                    },
                    modifier = Modifier.align(Alignment.CenterEnd)
                ) {
                    Icon(
                        imageVector = if (ThemeState.isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "Toggle dark mode",
                        tint = TextPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Timed speaking sessions with adaptive AI coaching",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Progress Summary Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp, horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    MetricColumn("Streak", "$streakDays days 🔥")
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(34.dp)
                            .background(BorderLight)
                    )
                    MetricColumn("Today's Goal", "$todayPracticedMinutes / ${dailyGoalMinutes}m")
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(34.dp)
                            .background(BorderLight)
                    )
                    MetricColumn("Avg Pacing", if (avgWpm > 0) "$avgWpm WPM" else "—")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            DailyGoalCard(
                practicedMinutes = todayPracticedMinutes,
                goalMinutes = dailyGoalMinutes,
                onEditGoal = onOpenGoalDialog
            )

            Spacer(modifier = Modifier.height(20.dp))

            MilestoneRewardsSection(
                badges = badges,
                onBadgeClick = onBadgeClick
            )

            Spacer(modifier = Modifier.height(20.dp))

            TimerPresetSelector(
                selectedPreset = selectedPreset,
                onSelectPreset = onSelectPreset
            )

            Spacer(modifier = Modifier.height(16.dp))

            // AI Model Mode Selector (Auto / 4 Hydrogen / 3.8 Flash)
            ModelModeSelector(
                selectedMode = selectedModelMode,
                onSelectMode = onSelectModelMode
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Adaptive Speaking Prompt Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("adaptive_prompt_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (prompt.isAiGenerated) "AI SPEAKING DRILL" else "SPEAKING DRILL",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = BluePrimary,
                            letterSpacing = 1.sp
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Timer,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = TextSecondary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = selectedPreset.formatDuration(),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Framework + Difficulty 1..5 chips + New Prompt button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = BluePrimary.copy(alpha = 0.12f)
                            ) {
                                Text(
                                    text = prompt.framework.code,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BluePrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("prompt_framework_chip")
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = BackgroundLight,
                                border = BorderStroke(1.dp, BorderLight)
                            ) {
                                Text(
                                    text = "Lvl ${prompt.difficulty}/5",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("prompt_difficulty_chip")
                                )
                            }
                        }
                        TextButton(
                            onClick = onNewPrompt,
                            enabled = !isLoadingNewPrompt,
                            modifier = Modifier.testTag("new_prompt_button")
                        ) {
                            if (isLoadingNewPrompt) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = BluePrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "New prompt",
                                    tint = BluePrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isLoadingNewPrompt) "Writing…" else "New prompt",
                                color = BluePrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "\"${prompt.text}\"",
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.Medium,
                            lineHeight = 24.sp
                        ),
                        color = TextPrimary
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Structure: ${prompt.framework.fullName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        fontWeight = FontWeight.Medium
                    )

                    if (prompt.whyYouGotThis.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = BackgroundLight,
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prompt_why_line")
                        ) {
                            Text(
                                text = "Why you got this: ${prompt.whyYouGotThis}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontStyle = FontStyle.Italic
                                ),
                                color = TextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(36.dp))

            // Record Button
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(BluePrimary)
                    .subtleClick {
                        hapticHelper.onStartSession()
                        onStartPractice()
                    }
                    .testTag("start_practice_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = "Start Speaking",
                    modifier = Modifier.size(38.dp),
                    tint = Color.White
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Tap to begin ${selectedPreset.formatDuration()} session",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.RecordVoiceOver,
                    contentDescription = null,
                    tint = BluePrimary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (hasRecordPermission) {
                        "Mic enabled • ${selectedModelMode.shortLabel} Live Audio Coach"
                    } else {
                        "Tap to grant mic permission for Gemini AI"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = BluePrimary,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun MetricColumn(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = TextPrimary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )
    }
}

/**
 * Focused Recording Screen with Framework Guide, Active Drill Reminder & Speaking Timer.
 */
@Composable
fun RecordingScreen(
    prompt: String,
    totalDuration: Int,
    elapsedSeconds: Int,
    isPaused: Boolean,
    amplitude: Float = 0f,
    hasRecordPermission: Boolean = true,
    redrillTarget: RedrillTarget? = null,
    activeFramework: SpeakingFramework? = null,
    activeDrillReminder: Pair<String, String>? = null,
    onRequestPermission: () -> Unit = {},
    onTogglePause: () -> Unit,
    onAddSeconds: (Int) -> Unit,
    onTick: () -> Unit,
    onCancelRedrill: () -> Unit = {},
    onStop: () -> Unit
) {
    LaunchedEffect(isPaused) {
        while (!isPaused) {
            delay(1000)
            onTick()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Prompt Header Card + Framework Steps Cue
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceLight),
            border = BorderStroke(1.dp, BorderLight)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (activeFramework != null && redrillTarget == null) {
                    Text(
                        text = "${activeFramework.code}: ${activeFramework.fullName}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = BluePrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium,
                        lineHeight = 22.sp
                    ),
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Single matched drill reminder when retrying from the Spotlight card
        if (activeDrillReminder != null && redrillTarget == null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("active_drill_reminder_banner"),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = WarningAmberSurface),
                border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "FOCUS DRILL: ${activeDrillReminder.first}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = WarningAmber
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = activeDrillReminder.second,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        lineHeight = 17.sp
                    )
                }
            }
        }

        // Feature 19: re-drill target banner — the one corrected sentence to say.
        if (redrillTarget != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("redrill_target_banner"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = SuccessGreen.copy(alpha = 0.10f)
                ),
                border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Say it again — fix #${redrillTarget.index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = SuccessGreen
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "\"${redrillTarget.correctedSentence}\"",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "instead of: \"${redrillTarget.ownSentence}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                    TextButton(
                        onClick = onCancelRedrill,
                        modifier = Modifier.testTag("cancel_redrill_button")
                    ) {
                        Text("Cancel drill", color = TextSecondary)
                    }
                }
            }
        }

        if (!hasRecordPermission) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = WarningAmberSurface),
                border = BorderStroke(1.dp, Color(0xFFFCD34D))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.MicOff, contentDescription = null, tint = WarningAmber)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Microphone Access Needed",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Grant mic access to send speech audio to Gemini AI.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    TextButton(onClick = onRequestPermission) {
                        Text("Allow", color = BluePrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        SpeakingTimerComponent(
            totalDuration = totalDuration,
            elapsedSeconds = elapsedSeconds,
            isPaused = isPaused,
            onTogglePause = onTogglePause,
            onAddSeconds = onAddSeconds,
            onStop = onStop
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SimpleAudioVisualizer(
                modifier = Modifier
                    .fillMaxWidth(0.65f)
                    .height(28.dp),
                isRecording = !isPaused,
                barColor = if (isPaused) WarningAmber else BluePrimary,
                amplitude = amplitude
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isPaused) WarningAmber else Color(0xFFEF4444))
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isPaused) "Recording paused • Tap resume" else "Microphone Live • Gemini Audio Analysis",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
fun AnalyzingScreen(
    stepMessage: String = "Analyzing your speech with Gemini AI..."
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(50.dp),
            color = BluePrimary,
            strokeWidth = 4.dp
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Analyzing your speech...",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stepMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = BluePrimary,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Evaluating fillers, pauses, framework steps, rewrites & preparing your next question",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Live Results Screen displaying immediate Spotlight feedback, How to Improve card,
 * Pronunciation diagnostics, Transcript, and Fix & Re-Say micro-drills.
 */
@Composable
fun ResultScreen(
    metrics: SpeechMetrics,
    dailyGoalMinutes: Int = 15,
    todayPracticedMinutes: Int = 0,
    streakDays: Int = 0,
    recentBadge: MilestoneBadge? = null,
    audioFile: File? = null,
    previousAttempt: SessionEntity? = null,
    redrillBaseline: SpeechMetrics? = null,
    redrillAttempt: Int = 0,
    redrillCounts: Map<Int, Int> = emptyMap(),
    onBadgeClick: (MilestoneBadge) -> Unit = {},
    onRetryPrompt: () -> Unit = {},
    onStartRedrill: (Int) -> Unit = {},
    onPracticeAgain: () -> Unit,
    onShare: () -> Unit = {},
    onBack: () -> Unit
) {
    val hapticHelper = rememberHapticHelper()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(top = 24.dp, bottom = 36.dp)
    ) {
        item {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(50.dp),
                tint = SuccessGreen
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Session Complete",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )

            Spacer(modifier = Modifier.height(18.dp))

            if (!metrics.isRealAiGenerated) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("demo_mode_banner"),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = WarningAmberSurface),
                    border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Demo mode — connect API key",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Add GEMINI_API_KEY to your .env file (see .env.example) to get real AI transcription and scoring. Scores below are placeholders, not an evaluation.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Duration Tracking Summary Banner
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Timer,
                            contentDescription = null,
                            tint = BluePrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Duration Tracked:",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary
                        )
                    }
                    val targetStr = if (metrics.targetDurationSeconds > 0) "${metrics.targetDurationSeconds}s target" else "open drill"
                    Text(
                        text = "${metrics.durationSeconds}s ($targetStr)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = BluePrimary
                    )
                }
            }

            if (audioFile != null && audioFile.exists()) {
                Spacer(modifier = Modifier.height(10.dp))
                AudioPlaybackCard(audioFile = audioFile)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Daily Goal Progress Snippet
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("result_daily_goal_card"),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.TrackChanges,
                            contentDescription = null,
                            tint = if (todayPracticedMinutes >= dailyGoalMinutes) SuccessGreen else BluePrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Daily Goal:",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary
                        )
                    }
                    val pct = if (dailyGoalMinutes > 0) ((todayPracticedMinutes.toFloat() / dailyGoalMinutes.toFloat()) * 100).toInt() else 0
                    Text(
                        text = "$todayPracticedMinutes / ${dailyGoalMinutes} min ($pct%)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (todayPracticedMinutes >= dailyGoalMinutes) SuccessGreen else BluePrimary
                    )
                }
            }

            if (recentBadge != null) {
                Spacer(modifier = Modifier.height(14.dp))
                MilestoneRewardBanner(
                    badge = recentBadge,
                    onClick = { onBadgeClick(recentBadge) }
                )
            }

            if (previousAttempt != null) {
                Spacer(modifier = Modifier.height(14.dp))
                ImprovementComparisonCard(
                    currentScore = metrics.score,
                    currentWpm = metrics.wpm,
                    currentFillers = metrics.fillers,
                    currentPauses = metrics.pauses,
                    currentAccuracy = metrics.accuracy,
                    previousSession = previousAttempt
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Overall Score Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Fluency Score",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${metrics.score} / 100",
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = BluePrimary
                        )
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Level: ${metrics.cefr}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary
                    )
                    if (metrics.cefrJustification.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = metrics.cefrJustification,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 4 Clean Metric Blocks
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CleanMetricCard(
                    label = "Speech Rate",
                    value = "${metrics.wpm}",
                    unit = "WPM",
                    modifier = Modifier.weight(1f)
                )
                CleanMetricCard(
                    label = "Pauses",
                    value = "${metrics.pauses}",
                    unit = ">1s pauses",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CleanMetricCard(
                    label = "Filler Words",
                    value = "${metrics.fillers}",
                    unit = metrics.fillerBreakdown.ifBlank { "um / like / actually" },
                    modifier = Modifier.weight(1f)
                )
                CleanMetricCard(
                    label = "Accuracy",
                    value = "${metrics.accuracy}%",
                    unit = "grammar",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Live Performance Spotlight + 3-Layer "How to Improve" Card
            val effectiveBetterVersions = if (
                metrics.betterVersions.natural.isNotBlank() ||
                metrics.betterVersions.polished.isNotBlank()
            ) {
                metrics.betterVersions
            } else {
                BetterVersions(natural = metrics.improvedVersion)
            }
            HowToImproveCard(
                spotlight = metrics.spotlight,
                frameworkCheck = metrics.frameworkCheck,
                extraMetrics = metrics.extraMetrics,
                directFixes = metrics.directFixes,
                betterVersions = effectiveBetterVersions,
                wordUpgrades = metrics.wordUpgrades,
                fillerBreakdown = metrics.fillerBreakdown,
                modelUsed = metrics.modelUsed,
                onPracticeAgain = onRetryPrompt,
                onShare = onShare
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Dedicated Gemini AI Pronunciation & Accent Card
            PronunciationAccentCard(
                pronunciationScore = metrics.pronunciationScore,
                accentScore = metrics.accentClarityScore,
                detectedAccent = metrics.detectedAccentProfile,
                pronunciationFeedback = metrics.pronunciationFeedback,
                accentFeedback = metrics.accentFeedback,
                phoneticTips = metrics.phoneticTips,
                isRealAiGenerated = metrics.isRealAiGenerated
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Speech Audio Transcription Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Article,
                                contentDescription = null,
                                tint = BluePrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Speech Transcription",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                        Text(
                            text = metrics.modelUsed.ifBlank { "Gemini Audio" },
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "\"${metrics.transcription}\"",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            lineHeight = 22.sp
                        ),
                        color = TextPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Feature 19: re-drill result banner — deltas vs the parent attempt.
            if (redrillBaseline != null && redrillAttempt > 0) {
                RedrillResultBanner(
                    attemptNumber = redrillAttempt,
                    baselineScore = redrillBaseline.score,
                    currentScore = metrics.score,
                    baselineAccuracy = redrillBaseline.accuracy,
                    currentAccuracy = metrics.accuracy,
                    baselineWpm = redrillBaseline.wpm,
                    currentWpm = metrics.wpm
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Feature 19: "Fix & re-say" — each correction drills independently.
            if (metrics.sentenceCorrections.isNotEmpty()) {
                Text(
                    text = "Fix & re-say",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "One fix at a time beats ten tips. Re-record a single sentence until it sticks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
                Spacer(modifier = Modifier.height(10.dp))
                metrics.sentenceCorrections.forEachIndexed { correctionIndex, correction ->
                    SentenceCorrectionCard(
                        correction = correction,
                        index = correctionIndex,
                        attemptCount = redrillCounts[correctionIndex] ?: 0,
                        onPractice = {
                            hapticHelper.onStartSession()
                            onStartRedrill(correctionIndex)
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            // Feedback & Recommendations Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceLight),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Additional Coaching Notes",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    metrics.feedback.forEach { tip ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(text = "•", color = BluePrimary, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = tip,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Primary Action — Retry This Prompt (carries Spotlight drill into RecordingScreen)
            Button(
                onClick = {
                    hapticHelper.onStartSession()
                    onRetryPrompt()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("retry_prompt_button"),
                colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Repeat, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Retry This Prompt", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        hapticHelper.onStartSession()
                        onPracticeAgain()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("practice_again_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BorderLight)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = TextPrimary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("New Prompt", fontSize = 14.sp, color = TextPrimary, fontWeight = FontWeight.Medium)
                }

                OutlinedButton(
                    onClick = {
                        hapticHelper.onToggleOrAdjust()
                        onShare()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("share_result_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BorderLight)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = BluePrimary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share Result", fontSize = 14.sp, color = BluePrimary, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    hapticHelper.onToggleOrAdjust()
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("back_to_dashboard_button"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BorderLight)
            ) {
                Text("Back to Home", fontSize = 15.sp, color = TextSecondary, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun OnboardingDialog(
    onContinue: () -> Unit
) {
    Dialog(onDismissRequest = {}) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("onboarding_dialog"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceLight)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = null,
                    tint = BluePrimary,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Welcome to Open Speech",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "• Tap the mic to start a timed speaking drill. Your audio is analyzed directly by Gemini AI.\n\n• Each session gives you live spotlight coaching, phrasing fixes with simple English meanings, and prepares your next adaptive question automatically.\n\n• Progress and streaks are saved locally on this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    lineHeight = 20.sp
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onContinue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("onboarding_continue_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BluePrimary)
                ) {
                    Text("Got it — start speaking", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun CleanMetricCard(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceLight),
        border = BorderStroke(1.dp, BorderLight)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = unit,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}