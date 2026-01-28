package com.lali.audiobookrecorder.features.recording.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.lali.audiobookrecorder.domain.model.AudioLevel

@Composable
fun VUMeter(
    audioLevel: AudioLevel,
    modifier: Modifier = Modifier,
    showLabels: Boolean = true
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(80.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
        ) {
            val width = size.width
            val height = size.height
            val cornerRadius = 4.dp.toPx()

            // Draw background
            drawRoundRect(
                color = MaterialTheme.colorScheme.surfaceVariant,
                size = Size(width, height),
                cornerRadius = cornerRadius
            )

            // Calculate level position (0 to 1)
            val normalizedLevel = (audioLevel.decibels - AudioLevel.MIN_DB) /
                    (AudioLevel.MAX_DB - AudioLevel.MIN_DB)

            // Draw level bar
            val levelWidth = width * normalizedLevel.coerceIn(0f, 1f)

            // Determine color based on level
            val levelColor = when {
                normalizedLevel > 0.8f -> Color(0xFFD32F2F) // Red
                normalizedLevel > 0.6f -> Color(0xFFFF9800) // Orange
                normalizedLevel > 0.4f -> Color(0xFFFFC107) // Yellow
                else -> Color(0xFF4CAF50) // Green
            }

            drawRoundRect(
                color = levelColor,
                topLeft = Offset.Zero,
                size = Size(levelWidth, height),
                cornerRadius = cornerRadius
            )

            // Draw peak indicator
            val normalizedPeak = (audioLevel.peak * 20).coerceIn(0f, 1f)
            val peakX = width * normalizedPeak

            if (peakX > 0) {
                drawLine(
                    color = Color.White,
                    start = Offset(peakX, 0f),
                    end = Offset(peakX, height),
                    strokeWidth = 2.dp.toPx()
                )
            }

            // Draw dB scale markers
            if (showLabels) {
                drawDbMarkers(width, height)
            }
        }
    }
}

private fun DrawScope.drawDbMarkers(width: Float, height: Float) {
    val dbLevels = listOf(-80, -60, -40, -30, -20, -10, -6, -3, 0)

    dbLevels.forEach { db ->
        val normalized = (db - AudioLevel.MIN_DB) / (AudioLevel.MAX_DB - AudioLevel.MIN_DB)
        val x = width * normalized.coerceIn(0f, 1f)

        // Draw marker line
        drawLine(
            color = Color.White.copy(alpha = 0.5f),
            start = Offset(x, height - 10),
            end = Offset(x, height),
            strokeWidth = 1.dp.toPx()
        )

        // Draw dB label
        drawContext.canvas.nativeCanvas.apply {
            save()
            translate(x, height - 20)
            rotate(-90f)
            drawText(
                "${db}dB",
                0f,
                0f,
                android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 10.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                }
            )
            restore()
        }
    }
}

@Composable
fun CircularVUMeter(
    audioLevel: AudioLevel,
    modifier: Modifier = Modifier,
    size: Float = 150f
) {
    Canvas(modifier = modifier) {
        val centerX = size / 2
        val centerY = size / 2
        val radius = size / 2 - 10

        // Draw background circle
        drawCircle(
            color = MaterialTheme.colorScheme.surfaceVariant,
            radius = radius,
            center = Offset(centerX, centerY)
        )

        // Calculate angle based on audio level (0 to 270 degrees)
        val normalizedLevel = (audioLevel.decibels - AudioLevel.MIN_DB) /
                (AudioLevel.MAX_DB - AudioLevel.MIN_DB)
        val sweepAngle = normalizedLevel.coerceIn(0f, 1f) * 270

        // Draw level arc
        drawArc(
            color = when {
                normalizedLevel > 0.8f -> Color.Red
                normalizedLevel > 0.6f -> Color.Yellow
                else -> Color.Green
            },
            startAngle = 135f,
            sweepAngle = sweepAngle,
            useCenter = false,
            topLeft = Offset(10f, 10f),
            size = androidx.compose.ui.geometry.Size(size - 20, size - 20),
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 8.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        )

        // Draw center circle for peak
        val normalizedPeak = audioLevel.peak.coerceIn(0f, 1f)
        val peakRadius = normalizedPeak * radius * 0.8f

        drawCircle(
            color = Color.White.copy(alpha = 0.7f),
            radius = peakRadius,
            center = Offset(centerX, centerY)
        )
    }
}