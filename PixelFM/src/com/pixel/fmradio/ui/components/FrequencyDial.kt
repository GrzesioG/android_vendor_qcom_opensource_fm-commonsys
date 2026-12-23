package com.pixel.fmradio.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.fmradio.data.RadioStation
import com.pixel.fmradio.ui.theme.SystemFontResolver
import kotlin.math.roundToInt

@Composable
fun InteractiveFrequencyDial(
    frequencyKhz: Int,
    minFreqKhz: Int,
    maxFreqKhz: Int,
    stepKhz: Int,
    favoriteFreqs: Set<Int>,
    onFrequencyPreview: (Int) -> Unit,
    onFrequencyCommit: (Int) -> Unit,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val dialLabelTypeface = remember(context, configuration) {
        SystemFontResolver.createPlatformTypeface(context, headline = false, style = android.graphics.Typeface.NORMAL)
    }
    val pixelsPerStep = with(density) { 14.dp.toPx() }

    var isDragging by remember { mutableStateOf(false) }
    var dragFreqFloat by remember { mutableFloatStateOf(frequencyKhz.toFloat()) }

    LaunchedEffect(frequencyKhz) {
        if (!isDragging) {
            dragFreqFloat = frequencyKhz.toFloat()
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val majorTickColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val favDotColor = MaterialTheme.colorScheme.tertiary
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = surfaceColor,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onStep(-1)
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronLeft,
                    contentDescription = "Step down",
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(68.dp)
                    .padding(horizontal = 6.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .pointerInput(minFreqKhz, maxFreqKhz, stepKhz) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                isDragging = true
                                dragFreqFloat = frequencyKhz.toFloat()
                            },
                            onDragEnd = {
                                isDragging = false
                                val snapped = snapFrequency(
                                    dragFreqFloat.roundToInt(),
                                    minFreqKhz,
                                    maxFreqKhz,
                                    stepKhz,
                                )
                                onFrequencyCommit(snapped)
                            },
                            onDragCancel = {
                                isDragging = false
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                val deltaSteps = -dragAmount / pixelsPerStep
                                val nextFloat = (dragFreqFloat + deltaSteps * stepKhz)
                                    .coerceIn(minFreqKhz.toFloat(), maxFreqKhz.toFloat())
                                val prevSnapped = snapFrequency(
                                    dragFreqFloat.roundToInt(),
                                    minFreqKhz,
                                    maxFreqKhz,
                                    stepKhz,
                                )
                                val newSnapped = snapFrequency(
                                    nextFloat.roundToInt(),
                                    minFreqKhz,
                                    maxFreqKhz,
                                    stepKhz,
                                )
                                dragFreqFloat = nextFloat
                                if (newSnapped != prevSnapped) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onFrequencyPreview(newSnapped)
                                }
                            },
                        )
                    },
            ) {
                val displayFreq = if (isDragging) dragFreqFloat else frequencyKhz.toFloat()

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val centerX = size.width / 2f
                    val centerY = size.height / 2f
                    val labelPaint = android.graphics.Paint().apply {
                        isAntiAlias = true
                        color = labelColor.toArgb()
                        textSize = 11.sp.toPx()
                        typeface = dialLabelTypeface
                        textAlign = android.graphics.Paint.Align.CENTER
                    }

                    val step = stepKhz.coerceAtLeast(50)
                    val halfVisibleSteps = ((size.width / 2f) / pixelsPerStep).toInt() + 2
                    val centerStepIdx = ((displayFreq - minFreqKhz) / step).roundToInt()
                    val firstStep = (centerStepIdx - halfVisibleSteps).coerceAtLeast(0)
                    val maxStepIdx = ((maxFreqKhz - minFreqKhz) / step)
                    val lastStep = (centerStepIdx + halfVisibleSteps).coerceAtMost(maxStepIdx)

                    for (idx in firstStep..lastStep) {
                        val freq = minFreqKhz + idx * step
                        val offsetSteps = (freq - displayFreq) / step
                        val x = centerX + offsetSteps * pixelsPerStep
                        if (x < -16f || x > size.width + 16f) continue

                        val isWholeMhz = freq % 1000 == 0
                        val isHalfMhz = freq % 500 == 0

                        val tickTop: Float
                        val tickBottom: Float
                        val strokeWidth: Float
                        val color: Color

                        when {
                            isWholeMhz -> {
                                tickTop = 10f
                                tickBottom = size.height - 26f
                                strokeWidth = 2.6.dp.toPx()
                                color = majorTickColor
                            }
                            isHalfMhz -> {
                                tickTop = 18f
                                tickBottom = size.height - 28f
                                strokeWidth = 1.8.dp.toPx()
                                color = tickColor
                            }
                            else -> {
                                tickTop = 24f
                                tickBottom = size.height - 30f
                                strokeWidth = 1.2.dp.toPx()
                                color = tickColor
                            }
                        }

                        drawLine(
                            color = color,
                            start = Offset(x, tickTop),
                            end = Offset(x, tickBottom),
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round,
                        )

                        if (favoriteFreqs.contains(freq)) {
                            drawCircle(
                                color = favDotColor,
                                radius = 3.dp.toPx(),
                                center = Offset(x, 5.dp.toPx()),
                            )
                        }

                        if (isWholeMhz) {
                            drawContext.canvas.nativeCanvas.drawText(
                                (freq / 1000).toString(),
                                x,
                                size.height - 4.dp.toPx(),
                                labelPaint,
                            )
                        }
                    }

                    // Center indicator needle
                    drawLine(
                        color = primaryColor,
                        start = Offset(centerX, 2f),
                        end = Offset(centerX, size.height - 18f),
                        strokeWidth = 3.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = primaryColor,
                        radius = 5.dp.toPx(),
                        center = Offset(centerX, centerY - 6f),
                    )
                }

                // Soft edge fades
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(24.dp)
                        .height(68.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(surfaceColor, Color.Transparent)
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(24.dp)
                        .height(68.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, surfaceColor)
                            )
                        )
                )
            }

            FilledTonalIconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onStep(1)
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Step up",
                )
            }
        }
    }
}

private fun snapFrequency(freqKhz: Int, minFreqKhz: Int, maxFreqKhz: Int, stepKhz: Int): Int {
    val step = stepKhz.coerceAtLeast(50)
    val clamped = freqKhz.coerceIn(minFreqKhz, maxFreqKhz)
    val snapped = minFreqKhz + (((clamped - minFreqKhz) + step / 2) / step) * step
    return snapped.coerceIn(minFreqKhz, maxFreqKhz)
}

@Composable
fun DirectFrequencyDialog(
    currentFreqKhz: Int,
    minFreqKhz: Int,
    maxFreqKhz: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var input by remember {
        mutableStateOf(RadioStation.formatFrequency(currentFreqKhz))
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tune Frequency") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Range: ${RadioStation.formatFrequency(minFreqKhz)} – ${RadioStation.formatFrequency(maxFreqKhz)} MHz",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        errorText = null
                    },
                    label = { Text("Frequency (MHz)") },
                    singleLine = true,
                    isError = errorText != null,
                    supportingText = errorText?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(16.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val mhz = input.replace(',', '.').toDoubleOrNull()
                    if (mhz == null) {
                        errorText = "Enter a valid number"
                        return@TextButton
                    }
                    val khz = (mhz * 1000.0).roundToInt()
                    if (khz < minFreqKhz || khz > maxFreqKhz) {
                        errorText = "Out of band range"
                        return@TextButton
                    }
                    onConfirm(khz)
                    onDismiss()
                }
            ) {
                Text("Tune", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

