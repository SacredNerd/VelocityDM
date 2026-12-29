package com.velocitydm.core.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Tactile NeoPOP toggle switch with haptic feedback.
 */
@Composable
fun NeoPopSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = ObsidianColors.ElectricMint
) {
    val haptic = LocalHapticFeedback.current
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 2.dp,
        animationSpec = spring(stiffness = 900f),
        label = "switch_thumb"
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) activeColor.copy(alpha = 0.22f) else ObsidianColors.SubtleSurface,
        label = "switch_track"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) activeColor else ObsidianColors.HairlineBorder,
        label = "switch_border"
    )

    val trackShape = RoundedCornerShape(8.dp)
    val thumbShape = RoundedCornerShape(6.dp)

    Box(
        modifier = modifier
            .width(50.dp)
            .height(28.dp)
            .clip(trackShape)
            .background(trackColor, trackShape)
            .border(1.dp, borderColor, trackShape)
            .toggleable(
                value = checked,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch
            ) { newValue ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(newValue)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .clip(thumbShape)
                .background(if (checked) activeColor else ObsidianColors.MutedText, thumbShape)
        )
    }
}

/**
 * Crisp NeoPOP pill badge for source types, quality tags, and connection counts.
 */
@Composable
fun NeoPopBadge(
    text: String,
    modifier: Modifier = Modifier,
    accentColor: Color = ObsidianColors.ElectricMint,
    filled: Boolean = false
) {
    val badgeShape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(badgeShape)
            .background(if (filled) accentColor else accentColor.copy(alpha = 0.12f), badgeShape)
            .border(1.dp, accentColor.copy(alpha = 0.6f), badgeShape)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = text.uppercase(),
            style = NeoPopTypography.LabelUppercase.copy(
                color = if (filled) ObsidianColors.Background else accentColor
            )
        )
    }
}

/**
 * Compact dual-color animated throughput card showing real-time Wi-Fi vs 5G/LTE contribution
 * with an optional inline Turbo Merge switch.
 */
@Composable
fun SpeedGraphCard(
    totalSpeedFormatted: String,
    wifiSpeedFormatted: String,
    cellularSpeedFormatted: String,
    wifiBytesPerSec: Long,
    cellularBytesPerSec: Long,
    turboMergeActive: Boolean,
    modifier: Modifier = Modifier,
    turboMergeEnabled: Boolean = turboMergeActive,
    onToggleTurboMerge: ((Boolean) -> Unit)? = null
) {
    val safeWifi = wifiBytesPerSec.coerceAtLeast(0L).toDouble()
    val safeCellular = cellularBytesPerSec.coerceAtLeast(0L).toDouble()
    val total = safeWifi + safeCellular
    val targetWifiFraction = if (total <= 0.0) {
        0.5f
    } else {
        (safeWifi / total).toFloat()
    }
    val wifiFraction by animateFloatAsState(
        targetValue = targetWifiFraction.coerceIn(0.05f, 0.95f),
        animationSpec = spring(stiffness = 300f),
        label = "wifi_fraction"
    )
    val clampedWifiFraction = if (wifiFraction.isFinite()) wifiFraction.coerceIn(0.01f, 0.99f) else 0.5f

    val borderColor = when {
        turboMergeActive -> ObsidianColors.ElectricMint.copy(alpha = 0.5f)
        turboMergeEnabled -> ObsidianColors.CellularCyan.copy(alpha = 0.35f)
        else -> ObsidianColors.HairlineBorder
    }

    val cardShape = RoundedCornerShape(12.dp)
    val barShape = RoundedCornerShape(4.dp)
    val dotShape = RoundedCornerShape(3.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(ObsidianColors.ElevatedCard, cardShape)
            .border(1.dp, borderColor, cardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "AGGREGATE THROUGHPUT",
                        style = NeoPopTypography.LabelUppercase
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = totalSpeedFormatted,
                        style = NeoPopTypography.MetricLarge.copy(
                            fontSize = 20.sp,
                            lineHeight = 24.sp
                        )
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val badgeText = when {
                        turboMergeActive -> "DUAL LINK"
                        turboMergeEnabled -> "TURBO ON"
                        else -> "SINGLE LINK"
                    }
                    val badgeColor = when {
                        turboMergeActive -> ObsidianColors.ElectricMint
                        turboMergeEnabled -> ObsidianColors.CellularCyan
                        else -> ObsidianColors.MutedText
                    }
                    NeoPopBadge(
                        text = badgeText,
                        accentColor = badgeColor
                    )
                    if (onToggleTurboMerge != null) {
                        NeoPopSwitch(
                            checked = turboMergeEnabled,
                            onCheckedChange = onToggleTurboMerge
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Compact 6dp dual-color Wi-Fi vs Cellular split bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(barShape)
                    .background(ObsidianColors.SubtleSurface, barShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, barShape)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(clampedWifiFraction)
                        .background(ObsidianColors.ElectricMint)
                )
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f - clampedWifiFraction)
                        .background(ObsidianColors.CellularCyan)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(dotShape)
                            .background(ObsidianColors.ElectricMint, dotShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "WI-FI: $wifiSpeedFormatted",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(dotShape)
                            .background(ObsidianColors.CellularCyan, dotShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "5G/LTE: $cellularSpeedFormatted",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite)
                    )
                }
            }
        }
    }
}

/**
 * Segmented split-part progress bar. When [partsProgress] is non-null (comma-separated entries
 * like "W:0.85,C:0.92,D:0.40"), renders each part as its own mini segment colored by link tag
 * (ElectricMint for Wi-Fi `W:`, CellularCyan for 5G/LTE `C:`, and [statusColor] for `D:`).
 * Falls back to a single continuous progress bar when [partsProgress] is null or blank.
 */
private fun Float.safeFraction(): Float = if (isFinite()) coerceIn(0f, 1f) else 0f

@Composable
fun SegmentedSplitProgressBar(
    partsProgress: String?,
    totalProgress: Float,
    statusColor: Color,
    modifier: Modifier = Modifier
) {
    val segments = remember(partsProgress) {
        if (partsProgress.isNullOrBlank()) {
            emptyList()
        } else {
            val parsed = partsProgress.split(",")
                .mapNotNull { raw ->
                    val token = raw.trim()
                    if (token.isEmpty()) return@mapNotNull null
                    val colonIndex = token.indexOf(':')
                    if (colonIndex > 0) {
                        val tag = token.substring(0, colonIndex).trim().uppercase()
                        val value = token.substring(colonIndex + 1).trim().toFloatOrNull() ?: 0f
                        tag to value.safeFraction()
                    } else {
                        val value = token.toFloatOrNull() ?: 0f
                        "D" to value.safeFraction()
                    }
                }
            if (parsed.size <= 16) {
                parsed
            } else {
                val maxBuckets = 16
                buildList(maxBuckets) {
                    for (b in 0 until maxBuckets) {
                        val startIdx = (b * parsed.size) / maxBuckets
                        val endIdx = ((b + 1) * parsed.size) / maxBuckets
                        val group = parsed.subList(startIdx, endIdx)
                        val avg = (group.sumOf { it.second.toDouble() } / group.size).toFloat().safeFraction()
                        var cWeight = 0f
                        var wWeight = 0f
                        for ((tag, frac) in group) {
                            val weight = if (frac > 0f) frac else 0.1f
                            when (tag) {
                                "C" -> cWeight += weight
                                "W" -> wWeight += weight
                            }
                        }
                        val dominantTag = when {
                            cWeight > wWeight -> "C"
                            wWeight > 0f -> "W"
                            cWeight > 0f -> "C"
                            else -> group.first().first
                        }
                        add(dominantTag to avg)
                    }
                }
            }
        }
    }

    val barShape = RoundedCornerShape(4.dp)
    val segShape = RoundedCornerShape(3.dp)

    if (segments.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(barShape)
                .background(ObsidianColors.SubtleSurface, barShape)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(totalProgress.safeFraction())
                    .fillMaxHeight()
                    .clip(barShape)
                    .background(statusColor, barShape)
            )
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(barShape),
            horizontalArrangement = Arrangement.spacedBy(if (segments.size > 12) 1.5.dp else 2.dp)
        ) {
            segments.forEach { (tag, fraction) ->
                val segmentColor = when (tag) {
                    "W" -> ObsidianColors.ElectricMint
                    "C" -> ObsidianColors.CellularCyan
                    else -> statusColor
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(segShape)
                        .background(ObsidianColors.SubtleSurface, segShape)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .clip(segShape)
                            .background(segmentColor, segShape)
                    )
                }
            }
        }
    }
}

/**
 * Sleek compact download speed meter showing live speed readout and active status.
 */
@Composable
fun SimpleDownloadMeter(
    speedFormatted: String,
    activeCount: Int,
    modifier: Modifier = Modifier
) {
    val isActive = activeCount > 0
    val borderColor = if (isActive) {
        ObsidianColors.ElectricMint.copy(alpha = 0.45f)
    } else {
        ObsidianColors.HairlineBorder
    }
    val cardShape = RoundedCornerShape(12.dp)
    val dotShape = RoundedCornerShape(3.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(ObsidianColors.ElevatedCard, cardShape)
            .border(1.dp, borderColor, cardShape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "DOWNLOAD SPEED",
                style = NeoPopTypography.LabelUppercase
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(dotShape)
                        .background(if (isActive) ObsidianColors.ElectricMint else ObsidianColors.MutedText, dotShape)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isActive) "$activeCount ACTIVE" else "IDLE",
                    style = NeoPopTypography.MetricSmall.copy(
                        color = if (isActive) ObsidianColors.OffWhite else ObsidianColors.MutedText
                    )
                )
            }
        }

        Text(
            text = speedFormatted,
            style = NeoPopTypography.MetricLarge.copy(
                fontSize = 22.sp,
                lineHeight = 26.sp,
                color = if (isActive) ObsidianColors.ElectricMint else ObsidianColors.OffWhite
            )
        )
    }
}

/**
 * Tactile CRED NeoPOP swipe-to-download control with continuous step haptics across the track
 * and confirmation snap when dragged past 85%.
 */
@Composable
fun NeoPopSwipeToDownload(
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "SWIPE TO DOWNLOAD",
    enabled: Boolean = true
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnConfirmed by rememberUpdatedState(onConfirmed)

    val vibrator = remember(context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    fun triggerTick(progress: Float = 0.5f) {
        val didVibrate = if (vibrator?.hasVibrator() == true) {
            runCatching {
                when {
                    vibrator.hasAmplitudeControl() -> {
                        val amp = (145 + (progress.coerceIn(0f, 1f) * 95f).toInt()).coerceIn(1, 255)
                        vibrator.vibrate(VibrationEffect.createOneShot(18L, amp))
                        true
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
                        true
                    }
                    else -> {
                        vibrator.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
                        true
                    }
                }
            }.getOrDefault(false)
        } else {
            false
        }
        if (!didVibrate) {
            val performed = view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (!performed) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    fun triggerConfirm() {
        val didVibrate = if (vibrator?.hasVibrator() == true) {
            runCatching {
                when {
                    vibrator.hasAmplitudeControl() -> {
                        vibrator.vibrate(
                            VibrationEffect.createWaveform(
                                longArrayOf(0L, 38L, 24L, 52L),
                                intArrayOf(0, 220, 0, 255),
                                -1
                            )
                        )
                        true
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                        true
                    }
                    else -> {
                        vibrator.vibrate(VibrationEffect.createOneShot(50L, VibrationEffect.DEFAULT_AMPLITUDE))
                        true
                    }
                }
            }.getOrDefault(false)
        } else {
            false
        }
        if (!didVibrate) {
            val performed = view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (!performed) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    val trackHeight = 56.dp
    val thumbWidth = 52.dp
    val depth = 4.dp
    val dragProgress = remember { Animatable(0f) }
    val swipeShape = RoundedCornerShape(10.dp)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(trackHeight + depth)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (enabled) {
                    onClick(label = label) {
                        triggerConfirm()
                        currentOnConfirmed()
                        true
                    }
                }
            }
    ) {
        val trackWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val thumbWidthPx = with(density) { thumbWidth.toPx() }
        val maxDragPx = (trackWidthPx - thumbWidthPx).coerceAtLeast(1f)
        val progress = dragProgress.value.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }

        // 4dp bottom extrusion
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .offset(y = depth)
                .clip(swipeShape)
                .background(ObsidianColors.StrongBorder, swipeShape)
        )

        // Track surface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(swipeShape)
                .background(ObsidianColors.SubtleSurface, swipeShape)
                .border(1.dp, ObsidianColors.StrongBorder, swipeShape),
            contentAlignment = Alignment.CenterStart
        ) {
            // Dynamic ElectricMint progress fill behind thumb
            Box(
                modifier = Modifier
                    .fillMaxWidth(
                        ((thumbWidthPx * 0.5f + maxDragPx * progress) / trackWidthPx).coerceIn(0f, 1f)
                    )
                    .fillMaxHeight()
                    .clip(swipeShape)
                    .background(ObsidianColors.ElectricMint.copy(alpha = 0.22f), swipeShape)
            )

            // Centered uppercase label fading as thumb drags
            Text(
                text = label,
                style = NeoPopTypography.LabelUppercase.copy(
                    color = ObsidianColors.OffWhite
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .alpha((1f - progress * 1.4f).coerceIn(0f, 1f))
            )

            // Draggable thumb
            Box(
                modifier = Modifier
                    .offset { IntOffset((maxDragPx * progress).roundToInt(), 0) }
                    .width(thumbWidth)
                    .fillMaxHeight()
                    .clip(swipeShape)
                    .background(if (enabled) ObsidianColors.ElectricMint else ObsidianColors.MutedText, swipeShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, swipeShape)
                    .pointerInput(enabled, maxDragPx) {
                        if (!enabled) return@pointerInput
                        var localProgress = 0f
                        var lastBucket = 0
                        var thresholdCrossed = false
                        detectHorizontalDragGestures(
                            onDragStart = {
                                localProgress = dragProgress.value.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
                                lastBucket = (localProgress * 12f).toInt()
                                thresholdCrossed = localProgress >= 0.85f
                                triggerTick(localProgress)
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val deltaProgress = dragAmount / maxDragPx
                                localProgress = (localProgress + deltaProgress).coerceIn(0f, 1f)
                                val snapTarget = localProgress
                                scope.launch { dragProgress.snapTo(snapTarget) }

                                val bucket = (localProgress * 12f).toInt()
                                if (bucket != lastBucket) {
                                    lastBucket = bucket
                                    triggerTick(localProgress)
                                }
                                if (!thresholdCrossed && localProgress >= 0.85f) {
                                    thresholdCrossed = true
                                    triggerConfirm()
                                } else if (thresholdCrossed && localProgress < 0.85f) {
                                    thresholdCrossed = false
                                }
                            },
                            onDragEnd = {
                                val confirmed = localProgress >= 0.85f
                                scope.launch {
                                    if (confirmed) {
                                        dragProgress.animateTo(1f, spring(stiffness = 700f))
                                        triggerConfirm()
                                        currentOnConfirmed()
                                        delay(250L)
                                        dragProgress.animateTo(0f, spring(stiffness = 500f))
                                    } else {
                                        dragProgress.animateTo(0f, spring(stiffness = 500f))
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragProgress.animateTo(0f, spring(stiffness = 500f))
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = label,
                    tint = ObsidianColors.Background,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
