package dev.signalengine.feature.digest

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.signalengine.core.model.PipelineProgress
import dev.signalengine.core.model.PipelineStage

private data class RibbonStep(
    val stage: PipelineStage,
    val shortLabel: String,
)

private val PIPELINE_RIBBON_STEPS = listOf(
    RibbonStep(PipelineStage.FETCHING_FEEDS, "Fetching feeds"),
    RibbonStep(PipelineStage.TRIAGE, "Triage"),
    RibbonStep(PipelineStage.CLUSTERING, "Clustering"),
    RibbonStep(PipelineStage.SLM_SYNTHESIS, "1B Synthesis"),
)

@Composable
fun LivePipelineRibbon(
    progress: PipelineProgress,
    thermalWarning: String? = null,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeWarning = thermalWarning ?: progress.warningMessage
    val hasError = !progress.errorMessage.isNullOrBlank() || progress.stage == PipelineStage.FAILED

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = when {
            hasError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            activeWarning != null -> Color(0xFFD97706).copy(alpha = 0.12f)
            else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        },
        border = BorderStroke(
            1.dp,
            when {
                hasError -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                activeWarning != null -> Color(0xFFD97706).copy(alpha = 0.4f)
                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // Header + Telemetry + Cancel button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (hasError) Icons.Rounded.Warning else Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = if (hasError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = progress.stage.label,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (progress.isRunning) {
                    TextButton(onClick = onCancelClick) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel sync",
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Cancel")
                    }
                }
            }

            // Stage Step Chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val activeIndex = stageOrderIndex(progress.stage)
                PIPELINE_RIBBON_STEPS.forEachIndexed { idx, step ->
                    val isDone = activeIndex > idx || progress.stage == PipelineStage.COMPLETED
                    val isCurrent = activeIndex == idx && progress.isRunning
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(6.dp),
                        color = when {
                            isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            isDone -> Color(0xFF10B981).copy(alpha = 0.16f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (isDone) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF10B981),
                                    modifier = Modifier.size(11.dp),
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                            }
                            Text(
                                text = step.shortLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isCurrent || isDone) FontWeight.Bold else FontWeight.Normal,
                                ),
                                color = when {
                                    isCurrent -> MaterialTheme.colorScheme.primary
                                    isDone -> Color(0xFF10B981)
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Progress Bar
            if (progress.isRunning) {
                if (progress.totalSteps > 0) {
                    val fraction = (progress.currentStep.toFloat() / progress.totalSteps.toFloat())
                        .coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Telemetry & Status Message
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = progress.statusMessage.ifBlank { "Running on-device signal pipeline..." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                val clusterSuffix = if (progress.totalClusters > 0) {
                    "${progress.clustersProcessed}/${progress.totalClusters}"
                } else {
                    "${progress.clustersProcessed}"
                }
                Text(
                    text = "${progress.itemsFetched} items • $clusterSuffix clusters",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Low-battery / Thermal / Error Banner
            val bannerText = progress.errorMessage?.takeIf { it.isNotBlank() } ?: activeWarning
            if (!bannerText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (hasError) {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                    } else {
                        Color(0xFFD97706).copy(alpha = 0.16f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = if (hasError) MaterialTheme.colorScheme.error else Color(0xFFF59E0B),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun stageOrderIndex(stage: PipelineStage): Int = when (stage) {
    PipelineStage.FETCHING_FEEDS -> 0
    PipelineStage.TRIAGE -> 1
    PipelineStage.CLUSTERING -> 2
    PipelineStage.SLM_SYNTHESIS -> 3
    PipelineStage.SAVING,
    PipelineStage.COMPLETED,
    -> 4
    PipelineStage.IDLE,
    PipelineStage.CANCELLED,
    PipelineStage.THERMAL_PAUSED,
    PipelineStage.FAILED,
    -> -1
}
