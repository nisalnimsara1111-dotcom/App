package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.PipelineStage
import com.example.data.repository.ScanProgressState
import com.example.ui.theme.OsflTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class StepStatus { PENDING, ACTIVE, DONE, ERROR }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarketScanPipelinePanel(
    scanProgress: ScanProgressState,
    modifier: Modifier = Modifier,
) {
    val pulseTransition = rememberInfiniteTransition(label = "pipeline_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    val dotColor = when (scanProgress.stage) {
        PipelineStage.UNIVERSE, PipelineStage.WORKERS, PipelineStage.SIGNALS -> OsflTheme.colors.longAccent
        PipelineStage.COMPLETE -> OsflTheme.colors.longAccent
        PipelineStage.ERROR -> OsflTheme.colors.shortAccent
        PipelineStage.IDLE -> OsflTheme.colors.faint
    }

    val badgeText = when {
        scanProgress.isScanning && scanProgress.totalJobs > 0 ->
            "5x LIVE · ${(scanProgress.progressFraction * 100).toInt()}%"
        scanProgress.isScanning ->
            "5x LIVE"
        scanProgress.stage == PipelineStage.COMPLETE -> {
            val dur = scanProgress.scanDurationMs?.let { String.format(Locale.US, "%.1fs", it / 1000.0) } ?: ""
            val clock = scanProgress.lastScanEpochMs?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            } ?: ""
            listOfNotNull(dur.takeIf { it.isNotEmpty() }, clock.takeIf { it.isNotEmpty() }).joinToString(" · ").ifEmpty { "DONE" }
        }
        scanProgress.stage == PipelineStage.ERROR -> "BLOCKED"
        else -> "READY"
    }

    val stage1Status = when (scanProgress.stage) {
        PipelineStage.IDLE -> StepStatus.PENDING
        PipelineStage.UNIVERSE -> StepStatus.ACTIVE
        PipelineStage.WORKERS, PipelineStage.SIGNALS, PipelineStage.COMPLETE -> StepStatus.DONE
        PipelineStage.ERROR -> if (scanProgress.scannedUniverseCount > 0) StepStatus.DONE else StepStatus.ERROR
    }
    val stage2Status = when (scanProgress.stage) {
        PipelineStage.IDLE, PipelineStage.UNIVERSE -> StepStatus.PENDING
        PipelineStage.WORKERS -> StepStatus.ACTIVE
        PipelineStage.SIGNALS, PipelineStage.COMPLETE -> StepStatus.DONE
        PipelineStage.ERROR -> if (scanProgress.completedJobs > 0 && scanProgress.completedJobs == scanProgress.totalJobs) StepStatus.DONE else StepStatus.ERROR
    }
    val stage3Status = when (scanProgress.stage) {
        PipelineStage.IDLE, PipelineStage.UNIVERSE, PipelineStage.WORKERS -> StepStatus.PENDING
        PipelineStage.SIGNALS -> StepStatus.ACTIVE
        PipelineStage.COMPLETE -> StepStatus.DONE
        PipelineStage.ERROR -> StepStatus.ERROR
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("market_scan_pipeline_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(if (scanProgress.isScanning) pulseAlpha else 1f)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = "LIVE MARKET SCAN PIPELINE",
                    style = MaterialTheme.typography.labelSmall,
                    color = OsflTheme.colors.fg,
                )
            }
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = when (scanProgress.stage) {
                    PipelineStage.ERROR -> OsflTheme.colors.shortAccent
                    PipelineStage.UNIVERSE, PipelineStage.WORKERS, PipelineStage.SIGNALS, PipelineStage.COMPLETE ->
                        OsflTheme.colors.longAccent
                    PipelineStage.IDLE -> OsflTheme.colors.muted
                },
                modifier = Modifier.testTag("pipeline_badge_text"),
            )
        }

        // 3-Stage Stepper Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PipelineStepPill(
                title = "1. Universe",
                metric = if (scanProgress.scannedUniverseCount > 0) {
                    "${scanProgress.scannedUniverseCount}/${scanProgress.eligibleMarketsCount}"
                } else {
                    "Exchange"
                },
                status = stage1Status,
                modifier = Modifier.weight(1f),
            )
            PipelineConnector(active = stage1Status == StepStatus.DONE)
            PipelineStepPill(
                title = "2. 5x Scan",
                metric = if (scanProgress.totalJobs > 0) {
                    "${scanProgress.completedJobs}/${scanProgress.totalJobs}"
                } else {
                    "Klines"
                },
                status = stage2Status,
                modifier = Modifier.weight(1f),
            )
            PipelineConnector(active = stage2Status == StepStatus.DONE)
            PipelineStepPill(
                title = "3. Signals",
                metric = buildString {
                    append("${scanProgress.liveMatchedCount} hits")
                    if (scanProgress.openedTradesCount > 0) {
                        append(" · ${scanProgress.openedTradesCount} trd")
                    }
                },
                status = stage3Status,
                modifier = Modifier.weight(1f),
            )
        }

        if (scanProgress.isScanning || scanProgress.progressFraction > 0f) {
            LinearProgressIndicator(
                progress = { scanProgress.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = if (scanProgress.stage == PipelineStage.ERROR) {
                    OsflTheme.colors.shortAccent
                } else {
                    OsflTheme.colors.longAccent
                },
                trackColor = OsflTheme.colors.surfaceElevated,
            )
        }

        // Active worker feed pills while scanning
        if (scanProgress.activeWorkerFeeds.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                scanProgress.activeWorkerFeeds.forEach { slotText ->
                    Text(
                        text = slotText,
                        style = MaterialTheme.typography.labelSmall,
                        color = OsflTheme.colors.fg,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .background(OsflTheme.colors.bg, RoundedCornerShape(2.dp))
                            .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        Text(
            text = scanProgress.statusText,
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("scan_status_text"),
        )
    }
}

@Composable
private fun PipelineStepPill(
    title: String,
    metric: String,
    status: StepStatus,
    modifier: Modifier = Modifier,
) {
    val borderColor by animateColorAsState(
        targetValue = when (status) {
            StepStatus.ACTIVE -> OsflTheme.colors.fg
            StepStatus.DONE -> OsflTheme.colors.longAccent
            StepStatus.ERROR -> OsflTheme.colors.shortAccent
            StepStatus.PENDING -> OsflTheme.colors.line
        },
        label = "step_border",
    )
    val bgColor = when (status) {
        StepStatus.DONE -> OsflTheme.colors.longDim
        StepStatus.ERROR -> OsflTheme.colors.shortDim
        StepStatus.ACTIVE, StepStatus.PENDING -> OsflTheme.colors.bg
    }
    val titleColor = when (status) {
        StepStatus.ACTIVE -> OsflTheme.colors.fg
        StepStatus.DONE -> OsflTheme.colors.longAccent
        StepStatus.ERROR -> OsflTheme.colors.shortAccent
        StepStatus.PENDING -> OsflTheme.colors.faint
    }

    Column(
        modifier = modifier
            .background(bgColor, RoundedCornerShape(2.dp))
            .border(1.dp, borderColor, RoundedCornerShape(2.dp))
            .padding(horizontal = 7.dp, vertical = 5.dp),
    ) {
        Text(
            text = if (status == StepStatus.DONE) "✓ $title" else title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (status == StepStatus.ACTIVE || status == StepStatus.DONE) FontWeight.SemiBold else FontWeight.Normal,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = metric,
            style = MaterialTheme.typography.labelSmall,
            color = if (status == StepStatus.PENDING) OsflTheme.colors.muted else OsflTheme.colors.fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PipelineConnector(active: Boolean) {
    Box(
        modifier = Modifier
            .width(8.dp)
            .height(1.dp)
            .background(if (active) OsflTheme.colors.longAccent else OsflTheme.colors.line),
    )
}
