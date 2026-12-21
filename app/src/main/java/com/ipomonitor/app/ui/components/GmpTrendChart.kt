package com.ipomonitor.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlin.math.abs

enum class ChartMetricMode { RUPEES, PERCENTAGE }

@Composable
fun GmpTrendChart(
    records: List<GmpRecordEntity>,
    issuePrice: Double?,
    modifier: Modifier = Modifier
) {
    if (records.isEmpty()) {
        Text(
            text = "GMP trend unavailable: no historical snapshots have been recorded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(vertical = 8.dp)
        )
        return
    }

    val sorted = remember(records) {
        records.filter { it.gmpRupees.isFinite() }
            .sortedWith(compareBy<GmpRecordEntity> { it.snapshotDate }.thenBy { it.fetchedAt })
    }

    if (sorted.size < 2) {
        Text(
            text = "GMP trend unavailable: more historical snapshots are needed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(vertical = 8.dp)
        )
        return
    }

    var metricMode by remember { mutableStateOf(ChartMetricMode.RUPEES) }
    var selectedIndex by remember(sorted) { mutableIntStateOf(sorted.lastIndex) }

    val hasAnyPct = sorted.any {
        (it.gmpPercentage ?: GmpCalculator.calculatePercentage(it.gmpRupees, issuePrice)) != null
    }
    val effectiveMode = if (metricMode == ChartMetricMode.PERCENTAGE && !hasAnyPct) {
        ChartMetricMode.RUPEES
    } else {
        metricMode
    }

    val values = remember(sorted, effectiveMode, issuePrice) {
        sorted.map { rec ->
            when (effectiveMode) {
                ChartMetricMode.RUPEES -> rec.gmpRupees
                ChartMetricMode.PERCENTAGE ->
                    rec.gmpPercentage ?: GmpCalculator.calculatePercentage(rec.gmpRupees, issuePrice) ?: 0.0
            }
        }
    }

    val selected = sorted.getOrNull(selectedIndex) ?: sorted.last()
    val selectedPct = selected.gmpPercentage ?: GmpCalculator.calculatePercentage(selected.gmpRupees, issuePrice)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = effectiveMode == ChartMetricMode.RUPEES,
                onClick = { metricMode = ChartMetricMode.RUPEES },
                label = { Text("GMP (₹)") }
            )
            if (hasAnyPct) {
                FilterChip(
                    selected = effectiveMode == ChartMetricMode.PERCENTAGE,
                    onClick = { metricMode = ChartMetricMode.PERCENTAGE },
                    label = { Text("GMP (%)") }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        val lineColor = MaterialTheme.colorScheme.primary
        val gridColor = MaterialTheme.colorScheme.outlineVariant
        val pointInnerColor = MaterialTheme.colorScheme.surface

        val minVal = values.minOrNull() ?: 0.0
        val maxVal = values.maxOrNull() ?: 0.0
        val range = (maxVal - minVal).takeIf { it > 0.0001 } ?: 1.0

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val highLabel = if (effectiveMode == ChartMetricMode.RUPEES) {
                "High: ${GmpCalculator.formatRupees(maxVal)}"
            } else {
                "High: ${GmpCalculator.formatPercentage(maxVal)}"
            }
            val lowLabel = if (effectiveMode == ChartMetricMode.RUPEES) {
                "Low: ${GmpCalculator.formatRupees(minVal)}"
            } else {
                "Low: ${GmpCalculator.formatPercentage(minVal)}"
            }
            Text(lowLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(highLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(modifier = Modifier.height(6.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .pointerInput(values) {
                    detectTapGestures { tapOffset ->
                        if (values.size <= 1) {
                            selectedIndex = 0
                            return@detectTapGestures
                        }
                        val pad = 24f
                        val usableWidth = (size.width - pad * 2).coerceAtLeast(1f)
                        val stepX = usableWidth / (values.size - 1)
                        var closestIdx = 0
                        var bestDist = Float.MAX_VALUE
                        for (i in values.indices) {
                            val px = pad + i * stepX
                            val d = abs(tapOffset.x - px)
                            if (d < bestDist) {
                                bestDist = d
                                closestIdx = i
                            }
                        }
                        selectedIndex = closestIdx
                    }
                }
        ) {
            val padX = 24f
            val padY = 20f
            val chartW = (size.width - padX * 2).coerceAtLeast(1f)
            val chartH = (size.height - padY * 2).coerceAtLeast(1f)

            // Subtle horizontal reference lines
            for (step in 0..2) {
                val y = padY + (chartH / 2f) * step
                drawLine(
                    color = gridColor.copy(alpha = 0.5f),
                    start = Offset(padX, y),
                    end = Offset(size.width - padX, y),
                    strokeWidth = 1.5f
                )
            }

            val points = values.mapIndexed { index, v ->
                val x = if (values.size == 1) padX + chartW / 2f
                else padX + (index.toFloat() / (values.size - 1)) * chartW
                val normY = ((v - minVal) / range).toFloat().coerceIn(0f, 1f)
                val y = padY + chartH * (1f - normY)
                Offset(x, y)
            }

            if (points.size > 1) {
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        lineTo(points[i].x, points[i].y)
                    }
                }
                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            points.forEachIndexed { idx, pt ->
                val isSelected = idx == selectedIndex
                drawCircle(
                    color = lineColor,
                    radius = if (isSelected) 11f else 6f,
                    center = pt
                )
                drawCircle(
                    color = pointInnerColor,
                    radius = if (isSelected) 5f else 2.5f,
                    center = pt
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = IstTimeUtils.formatDateDisplay(sorted.first().snapshotDate),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (sorted.size > 1) {
                Text(
                    text = IstTimeUtils.formatDateDisplay(sorted.last().snapshotDate),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Selected point inspection readout
        Text(
            text = buildString {
                append(IstTimeUtils.formatDateDisplay(selected.snapshotDate))
                append(" • GMP: ")
                append(GmpCalculator.formatRupees(selected.gmpRupees))
                if (selectedPct != null) {
                    append(" (")
                    append(GmpCalculator.formatPercentage(selectedPct))
                    append(")")
                }
                append(" • ")
                append(if (selected.isManualEntry) "Manually entered" else selected.sourceName)
            },
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
