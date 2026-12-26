package dev.signalengine.feature.digest

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.StoryCluster
import java.util.Locale
import kotlin.math.roundToInt

internal data class SignalBadgeColors(
    val container: Color,
    val content: Color,
    val border: Color,
)

internal fun signalBadgeColors(signalType: SignalType): SignalBadgeColors = when (signalType) {
    SignalType.CRITICAL_CVE -> SignalBadgeColors(
        container = Color(0xFFDC2626).copy(alpha = 0.14f),
        content = Color(0xFFEF4444),
        border = Color(0xFFDC2626).copy(alpha = 0.38f),
    )
    SignalType.MAJOR_RELEASE -> SignalBadgeColors(
        container = Color(0xFF059669).copy(alpha = 0.14f),
        content = Color(0xFF10B981),
        border = Color(0xFF059669).copy(alpha = 0.38f),
    )
    SignalType.RESEARCH -> SignalBadgeColors(
        container = Color(0xFF7C3AED).copy(alpha = 0.14f),
        content = Color(0xFF8B5CF6),
        border = Color(0xFF7C3AED).copy(alpha = 0.38f),
    )
    SignalType.NEW_REPO -> SignalBadgeColors(
        container = Color(0xFF0891B2).copy(alpha = 0.14f),
        content = Color(0xFF06B6D4),
        border = Color(0xFF0891B2).copy(alpha = 0.38f),
    )
    SignalType.BENCHMARK -> SignalBadgeColors(
        container = Color(0xFFD97706).copy(alpha = 0.14f),
        content = Color(0xFFF59E0B),
        border = Color(0xFFD97706).copy(alpha = 0.38f),
    )
    SignalType.DEEP_DIVE -> SignalBadgeColors(
        container = Color(0xFF2563EB).copy(alpha = 0.14f),
        content = Color(0xFF3B82F6),
        border = Color(0xFF2563EB).copy(alpha = 0.38f),
    )
}

internal fun formatCompactStars(count: Int): String {
    return when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fm", count / 1_000_000.0)
        count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000.0)
        else -> count.toString()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SignalStoryCard(
    cluster: StoryCluster,
    onScoreClick: () -> Unit,
    onInspectRepoClick: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onToggleSave: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val badgeColors = signalBadgeColors(cluster.signalType)
    val roundedScore = cluster.finalScore.roundToInt().coerceIn(0, 100)
    val scoreColor = when {
        roundedScore >= 85 -> Color(0xFF10B981)
        roundedScore >= 70 -> MaterialTheme.colorScheme.primary
        roundedScore >= 50 -> Color(0xFFF59E0B)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (cluster.signalType == SignalType.CRITICAL_CVE) {
                badgeColors.border
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // Top metadata row: Signal Badge + Category Chip + Score Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeColors.container,
                        border = BorderStroke(1.dp, badgeColors.border),
                    ) {
                        Text(
                            text = cluster.signalType.displayName.uppercase(Locale.US),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = badgeColors.content,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = cluster.primaryCategory.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Tappable Signal Score Pill
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = scoreColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onScoreClick),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "SIG",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = scoreColor.copy(alpha = 0.85f),
                        )
                        Text(
                            text = roundedScore.toString(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                            ),
                            color = scoreColor,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Headline
            Text(
                text = cluster.cleanHeadline,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { onOpenUrl(cluster.canonicalUrl) },
            )

            // 1-Line Technical Takeaway
            if (cluster.takeaway.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = cluster.takeaway,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // GitHub Inspect Repo inline chip (if repoFullName != null)
            val repoFullName = cluster.velocityMetrics.repoFullName?.takeIf { it.isNotBlank() }
            if (repoFullName != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val stars = cluster.velocityMetrics.githubStars
                val delta24h = cluster.velocityMetrics.githubStarDelta24h
                val starSummary = buildString {
                    append(repoFullName)
                    if (stars > 0 || delta24h > 0) {
                        append(" • ★ ")
                        append(formatCompactStars(stars))
                        if (delta24h > 0) {
                            append(" (+")
                            append(formatCompactStars(delta24h))
                            append(")")
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f),
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onInspectRepoClick(repoFullName) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = "Inspect GitHub repository",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Inspect Repo",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = starSummary,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Corroborating Source Pills + Tags row
            val visibleSources = cluster.sourceNames.distinct().take(3)
            val extraSourceCount = (cluster.sourceCount - visibleSources.size)
                .coerceAtLeast(cluster.sourceNames.distinct().size - visibleSources.size)
                .coerceAtLeast(0)
            val visibleTags = cluster.tags.distinct().take(4)

            if (visibleSources.isNotEmpty() || visibleTags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    visibleSources.forEach { sourceName ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        ) {
                            Text(
                                text = sourceName,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                maxLines = 1,
                            )
                        }
                    }

                    if (extraSourceCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        ) {
                            Text(
                                text = "+$extraSourceCount",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }

                    visibleTags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            // Bottom Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        onClick = { onOpenUrl(cluster.canonicalUrl) },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open link",
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Open Link",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }

                    if (cluster.velocityMetrics.hnScore > 0) {
                        Box(
                            modifier = Modifier.padding(start = 2.dp),
                        ) {
                            Text(
                                text = "▲ ${cluster.velocityMetrics.hnScore} (${cluster.velocityMetrics.hnComments}c)",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else if (cluster.velocityMetrics.githubStars > 0 && repoFullName == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = formatCompactStars(cluster.velocityMetrics.githubStars),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onToggleSave) {
                        Icon(
                            imageVector = if (cluster.isSaved) {
                                Icons.Rounded.Bookmark
                            } else {
                                Icons.Rounded.BookmarkBorder
                            },
                            contentDescription = if (cluster.isSaved) "Remove bookmark" else "Save story",
                            tint = if (cluster.isSaved) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share story",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
