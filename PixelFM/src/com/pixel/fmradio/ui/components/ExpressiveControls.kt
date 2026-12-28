package com.pixel.fmradio.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private enum class TransportButton { NONE, PREV, PLAY_PAUSE, NEXT }

@Composable
fun ExpressiveTransportControls(
    isFmOn: Boolean,
    isPlaying: Boolean,
    onSeekPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var pressedButton by remember { mutableStateOf(TransportButton.NONE) }

    LaunchedEffect(pressedButton) {
        if (pressedButton != TransportButton.NONE) {
            delay(260L)
            pressedButton = TransportButton.NONE
        }
    }

    val springSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

    fun targetWeight(btn: TransportButton, base: Float): Float = when (pressedButton) {
        btn -> base * 1.18f
        TransportButton.NONE -> base
        else -> base * 0.85f
    }

    val prevWeight by animateFloatAsState(
        targetValue = targetWeight(TransportButton.PREV, 1.0f),
        animationSpec = springSpec,
        label = "prevWeight",
    )
    val playWeight by animateFloatAsState(
        targetValue = targetWeight(TransportButton.PLAY_PAUSE, 1.35f),
        animationSpec = springSpec,
        label = "playWeight",
    )
    val nextWeight by animateFloatAsState(
        targetValue = targetWeight(TransportButton.NEXT, 1.0f),
        animationSpec = springSpec,
        label = "nextWeight",
    )

    // PixelPlayer-style morphing corners: pill when playing, rounded squircle when paused/off
    val playCorner by animateDpAsState(
        targetValue = if (isPlaying) 44.dp else 22.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "playCorner",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(78.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Previous Station (Seek Down)
        Box(
            modifier = Modifier
                .weight(prevWeight)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 39.dp, bottomStart = 39.dp, topEnd = 20.dp, bottomEnd = 20.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable {
                    pressedButton = TransportButton.PREV
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSeekPrevious()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipPrevious,
                contentDescription = "Seek previous",
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(32.dp),
            )
        }

        // Morphing Play / Pause (or Power On when off)
        Box(
            modifier = Modifier
                .weight(playWeight)
                .fillMaxHeight()
                .clip(RoundedCornerShape(playCorner))
                .background(
                    if (isFmOn) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.primaryContainer
                )
                .clickable {
                    pressedButton = TransportButton.PLAY_PAUSE
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onPlayPause()
                },
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = isPlaying,
                animationSpec = tween(180),
                label = "playPauseIcon",
            ) { playing ->
                Icon(
                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "Pause" else "Play",
                    tint = if (isFmOn) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(38.dp),
                )
            }
        }

        // Next Station (Seek Up)
        Box(
            modifier = Modifier
                .weight(nextWeight)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 39.dp, bottomEnd = 39.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable {
                    pressedButton = TransportButton.NEXT
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSeekNext()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = "Seek next",
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickActionPills(
    isFmOn: Boolean,
    isFavorite: Boolean,
    isSpeakerOn: Boolean,
    isA2dpConnected: Boolean,
    isRecording: Boolean,
    recordingStartTimeMs: Long,
    isSleepTimerActive: Boolean,
    sleepTimerTargetMs: Long,
    onToggleFavorite: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onTogglePower: () -> Unit,
    onToggleRecording: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var nowElapsed by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    var nowWall by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(isRecording, isSleepTimerActive) {
        while (isRecording || isSleepTimerActive) {
            nowElapsed = android.os.SystemClock.elapsedRealtime()
            nowWall = System.currentTimeMillis()
            delay(if (isRecording) 1000L else 15_000L)
        }
    }

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Favorite toggle
        FilterChip(
            selected = isFavorite,
            onClick = onToggleFavorite,
            label = {
                Text(if (isFavorite) "Favorited" else "Favorite")
            },
            leadingIcon = {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            shape = CircleShape,
        )

        // Audio output toggle (Speaker vs Headset/Bluetooth)
        FilterChip(
            selected = isSpeakerOn,
            onClick = onToggleSpeaker,
            enabled = isFmOn,
            label = {
                Text(
                    when {
                        isSpeakerOn -> "Speaker"
                        isA2dpConnected -> "Bluetooth"
                        else -> "Headset"
                    }
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = when {
                        isSpeakerOn -> Icons.Rounded.VolumeUp
                        isA2dpConnected -> Icons.Rounded.BluetoothAudio
                        else -> Icons.Rounded.Headphones
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            shape = CircleShape,
        )

        // Record FM
        val recSeconds = if (isRecording && recordingStartTimeMs > 0L) {
            ((nowElapsed - recordingStartTimeMs) / 1000L).coerceAtLeast(0L)
        } else 0L
        FilterChip(
            selected = isRecording,
            onClick = onToggleRecording,
            enabled = isFmOn,
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                selectedLeadingIconColor = MaterialTheme.colorScheme.error,
            ),
            label = {
                Text(
                    if (isRecording) String.format("Rec %02d:%02d", recSeconds / 60, recSeconds % 60)
                    else "Record"
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            shape = CircleShape,
        )

        // Sleep Timer
        val sleepRemainMin = if (isSleepTimerActive && sleepTimerTargetMs > nowWall) {
            (((sleepTimerTargetMs - nowWall) / 60000L) + 1).coerceAtLeast(1L)
        } else 0L
        FilterChip(
            selected = isSleepTimerActive,
            onClick = onOpenSleepTimer,
            enabled = isFmOn,
            label = {
                Text(
                    if (isSleepTimerActive && sleepRemainMin > 0L) "${sleepRemainMin}m sleep"
                    else if (isSleepTimerActive) "Sleep on"
                    else "Sleep"
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            shape = CircleShape,
        )

        // Radio Power Off/On chip when FM is on
        if (isFmOn) {
            FilterChip(
                selected = false,
                onClick = onTogglePower,
                label = { Text("Turn off") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                shape = CircleShape,
            )
        }
    }
}

