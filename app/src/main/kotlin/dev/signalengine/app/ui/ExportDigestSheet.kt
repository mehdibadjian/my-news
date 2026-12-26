package dev.signalengine.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory
import dev.signalengine.feature.sharing.DigestExportEngine
import dev.signalengine.feature.sharing.ShareIntentLauncher
import dev.signalengine.feature.sharing.VisualDigestCardRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class ExportScope(val label: String) {
    ALL_24H("All 24h"),
    TOP_10("Top 10"),
    CATEGORY("Category"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportDigestSheet(
    clusters: List<StoryCluster>,
    activeModelId: String,
    initialCategory: TechCategory? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var exportScope by remember {
        mutableStateOf(if (initialCategory != null) ExportScope.CATEGORY else ExportScope.ALL_24H)
    }
    var selectedCategory by remember {
        mutableStateOf(initialCategory ?: TechCategory.OSS_RELEASES)
    }
    var cardDarkTheme by remember { mutableStateOf(true) }
    var isRenderingPng by remember { mutableStateOf(false) }

    val digestDate = remember(clusters) {
        clusters.firstOrNull()?.digestDate?.takeIf { it.isNotBlank() }
            ?: LocalDate.now().toString()
    }

    val scopedClusters = remember(clusters, exportScope, selectedCategory) {
        when (exportScope) {
            ExportScope.ALL_24H -> DigestExportEngine.filterScope(clusters)
            ExportScope.TOP_10 -> DigestExportEngine.filterScope(clusters, topN = 10)
            ExportScope.CATEGORY -> DigestExportEngine.filterScope(clusters, category = selectedCategory)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Export & Share Digest",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${scopedClusters.size} stories in selected scope • $digestDate",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Scope selector
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ExportScope.entries.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = exportScope == item,
                        onClick = { exportScope = item },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = ExportScope.entries.size,
                        ),
                        label = { Text(item.label, maxLines = 1) },
                    )
                }
            }

            if (exportScope == ExportScope.CATEGORY) {
                LazyRow(
                    contentPadding = PaddingValues(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(TechCategory.entries, key = { it.name }) { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { selectedCategory = category },
                            label = { Text(category.shortLabel) },
                        )
                    }
                }
            }

            // 1. Rich Messaging
            ExportFormatCard(
                icon = Icons.AutoMirrored.Rounded.Chat,
                title = "Rich Messaging",
                subtitle = "WhatsApp, Telegram, and Slack formatted brief with bulleted takeaways & links.",
                primaryLabel = "Share Text",
                primaryEnabled = scopedClusters.isNotEmpty(),
                onPrimaryClick = {
                    val title = when (exportScope) {
                        ExportScope.ALL_24H -> "24h Tech & OSS Signal"
                        ExportScope.TOP_10 -> "Top 10 Tech & OSS Signal"
                        ExportScope.CATEGORY -> "${selectedCategory.shortLabel} Signal"
                    }
                    val text = DigestExportEngine.formatMessaging(scopedClusters, title)
                    ShareIntentLauncher.shareText(context, text, subject = title)
                },
                secondaryLabel = "Copy",
                onSecondaryClick = {
                    val title = when (exportScope) {
                        ExportScope.ALL_24H -> "24h Tech & OSS Signal"
                        ExportScope.TOP_10 -> "Top 10 Tech & OSS Signal"
                        ExportScope.CATEGORY -> "${selectedCategory.shortLabel} Signal"
                    }
                    val text = DigestExportEngine.formatMessaging(scopedClusters, title)
                    ShareIntentLauncher.copyToClipboard(context, "Signal Digest", text)
                    Toast.makeText(context, "Messaging brief copied", Toast.LENGTH_SHORT).show()
                },
            )

            // 2. Developer Markdown
            ExportFormatCard(
                icon = Icons.Rounded.Description,
                title = "Developer Markdown (.md)",
                subtitle = "YAML frontmatter + Obsidian/GitHub-ready Markdown with blockquotes & hashtags.",
                primaryLabel = "Export .md",
                primaryEnabled = scopedClusters.isNotEmpty(),
                onPrimaryClick = {
                    val md = DigestExportEngine.formatMarkdown(scopedClusters, digestDate, activeModelId)
                    ShareIntentLauncher.shareMarkdownFile(
                        context = context,
                        markdown = md,
                        fileName = "signal_digest_${digestDate}.md",
                    )
                },
                secondaryLabel = "Copy MD",
                onSecondaryClick = {
                    val md = DigestExportEngine.formatMarkdown(scopedClusters, digestDate, activeModelId)
                    ShareIntentLauncher.copyToClipboard(context, "Signal Digest Markdown", md)
                    Toast.makeText(context, "Markdown copied to clipboard", Toast.LENGTH_SHORT).show()
                },
            )

            // 3. Structured JSON
            ExportFormatCard(
                icon = Icons.Rounded.Code,
                title = "Structured JSON",
                subtitle = "Full cluster scores, velocity metrics, CVEs, and citations for automation.",
                primaryLabel = "Share JSON",
                primaryEnabled = scopedClusters.isNotEmpty(),
                onPrimaryClick = {
                    val jsonPayload = DigestExportEngine.formatJson(scopedClusters, digestDate, activeModelId)
                    ShareIntentLauncher.shareText(
                        context = context,
                        text = jsonPayload,
                        subject = "SignalEngine Digest JSON ($digestDate)",
                    )
                },
                secondaryLabel = "Copy JSON",
                onSecondaryClick = {
                    val jsonPayload = DigestExportEngine.formatJson(scopedClusters, digestDate, activeModelId)
                    ShareIntentLauncher.copyToClipboard(context, "Signal Digest JSON", jsonPayload)
                    Toast.makeText(context, "JSON copied to clipboard", Toast.LENGTH_SHORT).show()
                },
            )

            // 4. Visual PNG Summary Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Visual PNG Summary Card",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "1080x1600 Top-5 ranked digest card rendered locally on Canvas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (cardDarkTheme) "Card Theme: Dark Slate" else "Card Theme: Light Paper",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Switch(
                            checked = cardDarkTheme,
                            onCheckedChange = { cardDarkTheme = it },
                        )
                    }

                    Button(
                        onClick = {
                            if (isRenderingPng || scopedClusters.isEmpty()) return@Button
                            isRenderingPng = true
                            scope.launch {
                                val fileResult = withContext(Dispatchers.IO) {
                                    runCatching {
                                        VisualDigestCardRenderer.saveCardPngToCache(
                                            context = context,
                                            clusters = scopedClusters,
                                            digestDate = digestDate,
                                            darkTheme = cardDarkTheme,
                                        )
                                    }
                                }
                                isRenderingPng = false
                                fileResult.onSuccess { pngFile ->
                                    ShareIntentLauncher.sharePngFile(context, pngFile)
                                }.onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        err.message ?: "Failed to render PNG card",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        enabled = scopedClusters.isNotEmpty() && !isRenderingPng,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isRenderingPng) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Rendering PNG...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Render & Share PNG Card")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportFormatCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    primaryLabel: String,
    primaryEnabled: Boolean,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String,
    onSecondaryClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onPrimaryClick,
                    enabled = primaryEnabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(primaryLabel, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSecondaryClick,
                    enabled = primaryEnabled,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(secondaryLabel, maxLines = 1)
                }
            }
        }
    }
}
