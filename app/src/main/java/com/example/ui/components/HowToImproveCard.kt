package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.BetterVersions
import com.example.ai.DirectFix
import com.example.ai.ExtraSpeechMetrics
import com.example.ai.FocusIssueType
import com.example.ai.FrameworkCheck
import com.example.ai.SpotlightFeedback
import com.example.ai.WordUpgrade
import com.example.ui.theme.BackgroundLight
import com.example.ui.theme.BluePrimary
import com.example.ui.theme.BorderLight
import com.example.ui.theme.DangerRed
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SurfaceLight
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberSurface
import com.example.ui.theme.WarningRedSurface
import com.example.util.rememberHapticHelper
import com.example.util.rememberTtsHelper

private val BRACKET_MEANING_REGEX = Regex("\\([^()]+\\)")

/**
 * Renders text while visually distinguishing inline simple-English definitions in brackets,
 * e.g. `fatigue (extreme tiredness)`, so learners can scan naturally without losing flow.
 */
@Composable
private fun rememberHighlightedBracketText(raw: String): AnnotatedString {
    val meaningColor = BluePrimary
    return remember(raw, meaningColor) {
        buildAnnotatedString {
            var cursor = 0
            for (match in BRACKET_MEANING_REGEX.findAll(raw)) {
                if (match.range.first > cursor) {
                    append(raw.substring(cursor, match.range.first))
                }
                withStyle(
                    SpanStyle(
                        color = meaningColor,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Medium
                    )
                ) {
                    append(match.value)
                }
                cursor = match.range.last + 1
            }
            if (cursor < raw.length) {
                append(raw.substring(cursor))
            }
        }
    }
}

/**
 * Post-speech "How to improve" coaching card combining:
 * 1. Live Spotlight (What Held Up + #1 Focus Fix + single matched drill + Next Goal)
 * 2. Framework Structure Check (covered vs. missed steps) & 4 Extra Speech Metrics
 * 3. Layer 1: "What you should have said" (Direct Fixes)
 * 4. Layer 2: "Better Versions" (Natural / Everyday & Polished / Strong) with inline meanings & TTS
 * 5. Practice Again & Share action buttons
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HowToImproveCard(
    spotlight: SpotlightFeedback,
    frameworkCheck: FrameworkCheck,
    extraMetrics: ExtraSpeechMetrics,
    directFixes: List<DirectFix>,
    betterVersions: BetterVersions,
    wordUpgrades: List<WordUpgrade> = emptyList(),
    fillerBreakdown: String = "",
    modelUsed: String = "",
    onPracticeAgain: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasSpotlight = spotlight.whatHeldUp.isNotBlank() || spotlight.issueHeadline.isNotBlank()
    val hasFramework = frameworkCheck.coveredSteps.isNotEmpty() || frameworkCheck.missedSteps.isNotEmpty()
    val hasExtraMetrics = extraMetrics.answerFirstNote.isNotBlank() ||
        extraMetrics.signpostingNote.isNotBlank() ||
        extraMetrics.fillerToPauseNote.isNotBlank() ||
        extraMetrics.concisenessNote.isNotBlank()
    val hasBetterVersions = betterVersions.natural.isNotBlank() || betterVersions.polished.isNotBlank()

    if (!hasSpotlight && !hasFramework && directFixes.isEmpty() && !hasBetterVersions) {
        return
    }

    val hapticHelper = rememberHapticHelper()
    val ttsHelper = rememberTtsHelper()
    var selectedVersionTab by remember(betterVersions) { mutableIntStateOf(0) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("how_to_improve_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceLight),
        border = BorderStroke(1.5.dp, BluePrimary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(BluePrimary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = BluePrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "How to Improve",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = if (modelUsed.isNotBlank() && modelUsed != "demo") {
                                "Live speech coach • $modelUsed"
                            } else {
                                "Live performance breakdown"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            // 1. Live Performance Spotlight: What Held Up + #1 Focus Fix + Matched Drill
            if (hasSpotlight) {
                Spacer(modifier = Modifier.height(14.dp))

                if (spotlight.whatHeldUp.isNotBlank()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spotlight_what_held_up"),
                        shape = RoundedCornerShape(12.dp),
                        color = SuccessGreen.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = SuccessGreen,
                                modifier = Modifier
                                    .size(18.dp)
                                    .padding(top = 1.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "What Held Up",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = spotlight.whatHeldUp,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // #1 Focus Fix + Single Matched Micro-Drill
                val hasIssue = spotlight.primaryIssue != FocusIssueType.NONE
                val focusSurface = if (hasIssue) WarningAmberSurface else BackgroundLight
                val focusAccent = if (hasIssue) WarningAmber else BluePrimary

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("spotlight_primary_focus"),
                    shape = RoundedCornerShape(14.dp),
                    color = focusSurface,
                    border = BorderStroke(1.2.dp, focusAccent.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (hasIssue) Icons.Default.Warning else Icons.Default.TrackChanges,
                                    contentDescription = null,
                                    tint = focusAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (hasIssue) "#1 FOCUS FIX" else "NEXT FOCUS",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = focusAccent,
                                    letterSpacing = 0.8.sp
                                )
                            }
                            if (spotlight.matchedDrillTitle.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = SurfaceLight,
                                    border = BorderStroke(1.dp, focusAccent.copy(alpha = 0.35f))
                                ) {
                                    Text(
                                        text = spotlight.matchedDrillTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }

                        if (spotlight.issueHeadline.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = spotlight.issueHeadline,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }

                        if (spotlight.issueEvidence.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = spotlight.issueEvidence,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary,
                                lineHeight = 18.sp
                            )
                        }

                        if (spotlight.matchedDrillAction.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SurfaceLight,
                                border = BorderStroke(1.dp, BorderLight),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("spotlight_matched_drill")
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "Your Drill for Retry",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = BluePrimary
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = spotlight.matchedDrillAction,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        lineHeight = 18.sp
                                    )
                                }
                            }
                        }

                        if (spotlight.nextGoal.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    imageVector = Icons.Default.Flag,
                                    contentDescription = null,
                                    tint = BluePrimary,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .padding(top = 2.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Next Goal: ${spotlight.nextGoal}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimary,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }
                }
            }

            // 2. Framework Structure Check (STAR / PREP / PPF / SPS)
            if (hasFramework) {
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = BorderLight)
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Structure Check (${frameworkCheck.framework})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        text = if (frameworkCheck.missedSteps.isEmpty()) {
                            "All steps covered"
                        } else {
                            "${frameworkCheck.missedSteps.size} missed"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (frameworkCheck.missedSteps.isEmpty()) SuccessGreen else WarningAmber
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("framework_structure_check")
                ) {
                    frameworkCheck.coveredSteps.forEach { step ->
                        StepChip(label = step, covered = true)
                    }
                    frameworkCheck.missedSteps.forEach { step ->
                        StepChip(label = step, covered = false)
                    }
                }
            }

            // 3. Extra 4 Delivery Metrics (Answer-first, Signposting, Filler-to-pause, Conciseness)
            if (hasExtraMetrics) {
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = BorderLight)
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Delivery Checks",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("extra_delivery_checks")
                ) {
                    if (extraMetrics.answerFirstNote.isNotBlank()) {
                        DeliveryCheckRow(
                            label = "Answer-First",
                            isGood = extraMetrics.answerFirstDirect,
                            note = extraMetrics.answerFirstNote
                        )
                    }
                    if (extraMetrics.signpostingNote.isNotBlank()) {
                        DeliveryCheckRow(
                            label = "Signposting",
                            isGood = extraMetrics.signpostingUsed,
                            note = extraMetrics.signpostingNote
                        )
                    }
                    if (extraMetrics.fillerToPauseNote.isNotBlank() || fillerBreakdown.isNotBlank()) {
                        val combined = buildString {
                            if (fillerBreakdown.isNotBlank() && !fillerBreakdown.equals("None detected", ignoreCase = true)) {
                                append("Detected: $fillerBreakdown. ")
                            }
                            append(extraMetrics.fillerToPauseNote)
                        }.trim()
                        DeliveryCheckRow(
                            label = "Filler-to-Pause",
                            isGood = fillerBreakdown.isBlank() || fillerBreakdown.equals("None detected", ignoreCase = true),
                            note = combined
                        )
                    }
                    if (extraMetrics.concisenessNote.isNotBlank() || extraMetrics.concisenessFlag) {
                        DeliveryCheckRow(
                            label = "Conciseness",
                            isGood = !extraMetrics.concisenessFlag,
                            note = extraMetrics.concisenessNote.ifBlank {
                                if (extraMetrics.concisenessFlag) "Some ideas were repeated to fill time." else "Stayed focused without rambling."
                            }
                        )
                    }
                }
            }

            // 4. Layer 1: What You Should Have Said (Direct Fixes)
            if (directFixes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = BorderLight)
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "What You Should Have Said",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    text = "Direct phrasing upgrades from your live speech (new words explained in brackets)",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.testTag("direct_fixes_section")
                ) {
                    directFixes.forEach { fix ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = BackgroundLight,
                            border = BorderStroke(1.dp, BorderLight)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "You said:",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = DangerRed
                                )
                                Text(
                                    text = "\"${fix.youSaid}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    lineHeight = 18.sp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Say instead:",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                                Text(
                                    text = rememberHighlightedBracketText(fix.sayInstead),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    lineHeight = 20.sp
                                )
                            }
                        }
                    }
                }
            }

            // 5. Layer 2: Better Versions (Natural / Everyday vs. Polished / Strong)
            if (hasBetterVersions) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = BorderLight)
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Better Versions of Your Answer",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    text = "Same story, stronger delivery — new words include simple English meanings",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))

                // 2-Tier Segmented Selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TierTabButton(
                        title = "Natural / Everyday",
                        selected = selectedVersionTab == 0,
                        onClick = {
                            hapticHelper.onToggleOrAdjust()
                            selectedVersionTab = 0
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("better_version_tab_natural")
                    )
                    TierTabButton(
                        title = "Polished / Strong",
                        selected = selectedVersionTab == 1,
                        onClick = {
                            hapticHelper.onToggleOrAdjust()
                            selectedVersionTab = 1
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("better_version_tab_polished")
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                val activeVersionText = if (selectedVersionTab == 0) {
                    betterVersions.natural.ifBlank { betterVersions.polished }
                } else {
                    betterVersions.polished.ifBlank { betterVersions.natural }
                }
                // Strip parenthetical definitions when reading aloud via TTS for natural shadowing.
                val spokenTextForTts = remember(activeVersionText) {
                    activeVersionText.replace(BRACKET_MEANING_REGEX, "").replace(Regex("\\s+"), " ").trim()
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("better_version_content"),
                    shape = RoundedCornerShape(12.dp),
                    color = BackgroundLight,
                    border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = rememberHighlightedBracketText(activeVersionText),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = TextPrimary
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    hapticHelper.onToggleOrAdjust()
                                    ttsHelper.speak(spokenTextForTts, isSlow = false)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .testTag("better_version_tts_normal"),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, BluePrimary.copy(alpha = 0.4f))
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Listen to better version",
                                    tint = BluePrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Listen 1.0x",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = BluePrimary
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    hapticHelper.onToggleOrAdjust()
                                    ttsHelper.speak(spokenTextForTts, isSlow = true)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .testTag("better_version_tts_slow"),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, BorderLight)
                            ) {
                                Text(
                                    text = "Shadow 0.7x",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }

                if (wordUpgrades.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Word Upgrades",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        wordUpgrades.forEach { upgrade ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = BackgroundLight,
                                border = BorderStroke(1.dp, BorderLight)
                            ) {
                                Text(
                                    text = "${upgrade.original} → ${upgrade.better}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 6. Card Actions: Practice Again (with matched drill) & Share
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        hapticHelper.onStartSession()
                        onPracticeAgain()
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .height(44.dp)
                        .testTag("how_to_improve_practice_again_button"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Repeat,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Practice Again",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = {
                        hapticHelper.onToggleOrAdjust()
                        onShare()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("how_to_improve_share_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BorderLight),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = null,
                        tint = BluePrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Share",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = BluePrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun StepChip(label: String, covered: Boolean) {
    val accent = if (covered) SuccessGreen else DangerRed
    val bg = if (covered) SuccessGreen.copy(alpha = 0.12f) else WarningRedSurface
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (covered) Icons.Default.CheckCircle else Icons.Default.Cancel,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
        }
    }
}

@Composable
private fun DeliveryCheckRow(
    label: String,
    isGood: Boolean,
    note: String
) {
    val accent = if (isGood) SuccessGreen else WarningAmber
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = BackgroundLight,
        border = BorderStroke(1.dp, BorderLight)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = if (isGood) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .size(15.dp)
                    .padding(top = 2.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
private fun TierTabButton(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) BluePrimary else BackgroundLight)
            .border(
                BorderStroke(1.dp, if (selected) BluePrimary else BorderLight),
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else TextPrimary
        )
    }
}