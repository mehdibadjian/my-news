package dev.signalengine.feature.digest

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.SourceConfig
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.SyncTriggerType
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.network.GitHubRepoInspector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DigestHomeScreen(
    uiState: DigestFeedUiState,
    sources: List<SourceConfig>,
    repoInspector: GitHubRepoInspector,
    onGroupingModeChange: (FeedGroupingMode) -> Unit,
    onCategorySelect: (TechCategory?) -> Unit,
    onTriggerFetch: (FetchRequest) -> Unit,
    onCancelFetch: () -> Unit,
    onToggleSave: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShareStory: (StoryCluster) -> Unit,
    onExportDigest: () -> Unit,
    onWatchRepo: (String) -> Unit,
    watchedRepoNames: Set<String> = emptySet(),
    modifier: Modifier = Modifier,
) {
    var scoreBreakdownCluster by remember { mutableStateOf<StoryCluster?>(null) }
    var repoInspectTarget by remember { mutableStateOf<Pair<StoryCluster, String>?>(null) }
    var showFetchPicker by remember { mutableStateOf(false) }

    val filteredClusters = remember(
        uiState.clusters,
        uiState.groupingMode,
        uiState.selectedCategory,
    ) {
        val base = when (uiState.groupingMode) {
            FeedGroupingMode.SAVED_ONLY -> uiState.clusters.filter { it.isSaved }
            FeedGroupingMode.TOP_OVERALL,
            FeedGroupingMode.BY_CATEGORY,
            -> uiState.clusters
        }
        val categoryFiltered = if (uiState.selectedCategory != null) {
            base.filter { it.primaryCategory == uiState.selectedCategory }
        } else {
            base
        }
        categoryFiltered.sortedByDescending { it.finalScore }
    }

    val showRibbon = uiState.progress.isRunning ||
        !uiState.progress.errorMessage.isNullOrBlank() ||
        !uiState.progress.warningMessage.isNullOrBlank() ||
        !uiState.thermalWarning.isNullOrBlank()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Signal Engine",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                ),
                                maxLines = 1,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(11.dp),
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Text(
                                        text = uiState.activeModelLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        uiState.lastSyncTimestampMs?.let { ts ->
                            val formatted = remember(ts) { formatShortSyncTime(ts) }
                            Text(
                                text = "Last sync: $formatted",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onExportDigest) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Export or share digest",
                        )
                    }
                    IconButton(
                        onClick = {
                            onTriggerFetch(
                                FetchRequest(
                                    triggerType = SyncTriggerType.ONDEMAND_DELTA,
                                    overrideConstraints = true,
                                ),
                            )
                        },
                        enabled = !uiState.progress.isRunning,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh digest",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showFetchPicker = true },
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                    )
                },
                text = {
                    Text(
                        text = if (uiState.progress.isRunning) "Sync Options" else "Fetch Now",
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (showRibbon) {
                LivePipelineRibbon(
                    progress = uiState.progress,
                    thermalWarning = uiState.thermalWarning,
                    onCancelClick = onCancelFetch,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            // Grouping Mode Segmented Row
            val modeOptions = listOf(
                FeedGroupingMode.TOP_OVERALL to "Top Signal",
                FeedGroupingMode.BY_CATEGORY to "By Category",
                FeedGroupingMode.SAVED_ONLY to "Saved",
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                modeOptions.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = uiState.groupingMode == mode,
                        onClick = { onGroupingModeChange(mode) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = modeOptions.size,
                        ),
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }

            // Horizontal Scrollable 8-Category Filter Chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "cat_all") {
                    FilterChip(
                        selected = uiState.selectedCategory == null,
                        onClick = { onCategorySelect(null) },
                        label = { Text("All") },
                    )
                }
                items(
                    items = TechCategory.entries,
                    key = { it.name },
                ) { category ->
                    FilterChip(
                        selected = uiState.selectedCategory == category,
                        onClick = {
                            val next = if (uiState.selectedCategory == category) null else category
                            onCategorySelect(next)
                        },
                        label = { Text(category.shortLabel) },
                    )
                }
            }

            // PullToRefreshBox wrapping LazyColumn
            PullToRefreshBox(
                isRefreshing = uiState.progress.isRunning,
                onRefresh = {
                    onTriggerFetch(
                        FetchRequest(
                            triggerType = SyncTriggerType.ONDEMAND_DELTA,
                            scopedCategory = uiState.selectedCategory,
                            overrideConstraints = true,
                        ),
                    )
                },
                modifier = Modifier.weight(1f),
            ) {
                if (filteredClusters.isEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(24.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        item(key = "empty_state") {
                            DigestEmptyState(
                                groupingMode = uiState.groupingMode,
                                selectedCategory = uiState.selectedCategory,
                                isRunning = uiState.progress.isRunning,
                                onClearFilters = {
                                    onGroupingModeChange(FeedGroupingMode.TOP_OVERALL)
                                    onCategorySelect(null)
                                },
                                onFetch24h = {
                                    onTriggerFetch(
                                        FetchRequest(
                                            triggerType = SyncTriggerType.ONDEMAND_FULL,
                                            scopedCategory = uiState.selectedCategory,
                                            overrideConstraints = true,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                } else if (uiState.groupingMode == FeedGroupingMode.BY_CATEGORY &&
                    uiState.selectedCategory == null
                ) {
                    val grouped = remember(filteredClusters) {
                        TechCategory.entries.mapNotNull { category ->
                            val itemsInCat = filteredClusters.filter { it.primaryCategory == category }
                            if (itemsInCat.isEmpty()) null else category to itemsInCat
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        grouped.forEach { (category, categoryClusters) ->
                            item(key = "header_${category.name}") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = category.displayName,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = "${categoryClusters.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            items(
                                items = categoryClusters,
                                key = { it.id },
                            ) { cluster ->
                                SignalStoryCard(
                                    cluster = cluster,
                                    onScoreClick = { scoreBreakdownCluster = cluster },
                                    onInspectRepoClick = { repoFullName ->
                                        repoInspectTarget = cluster to repoFullName
                                    },
                                    onOpenUrl = onOpenUrl,
                                    onToggleSave = { onToggleSave(cluster.id) },
                                    onShare = { onShareStory(cluster) },
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(
                            items = filteredClusters,
                            key = { it.id },
                        ) { cluster ->
                            SignalStoryCard(
                                cluster = cluster,
                                onScoreClick = { scoreBreakdownCluster = cluster },
                                onInspectRepoClick = { repoFullName ->
                                    repoInspectTarget = cluster to repoFullName
                                },
                                onOpenUrl = onOpenUrl,
                                onToggleSave = { onToggleSave(cluster.id) },
                                onShare = { onShareStory(cluster) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Bottom Sheets
    scoreBreakdownCluster?.let { cluster ->
        ScoreBreakdownSheet(
            cluster = cluster,
            onOpenUrl = onOpenUrl,
            onDismiss = { scoreBreakdownCluster = null },
        )
    }

    repoInspectTarget?.let { (cluster, repoFullName) ->
        GitHubRepoQuickInspectSheet(
            cluster = cluster,
            repoFullName = repoFullName,
            repoInspector = repoInspector,
            isWatched = watchedRepoNames.any { it.equals(repoFullName, ignoreCase = true) },
            onOpenUrl = onOpenUrl,
            onWatchRepo = onWatchRepo,
            onDismiss = { repoInspectTarget = null },
        )
    }

    if (showFetchPicker) {
        FetchModePickerSheet(
            sources = sources,
            onSelectFetchRequest = onTriggerFetch,
            onDismiss = { showFetchPicker = false },
        )
    }
}

@Composable
private fun DigestEmptyState(
    groupingMode: FeedGroupingMode,
    selectedCategory: TechCategory?,
    isRunning: Boolean,
    onClearFilters: () -> Unit,
    onFetch24h: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (groupingMode == FeedGroupingMode.SAVED_ONLY) {
                    Icons.Rounded.BookmarkBorder
                } else {
                    Icons.Rounded.Bolt
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = when {
                    groupingMode == FeedGroupingMode.SAVED_ONLY -> "No Saved Stories Yet"
                    selectedCategory != null -> "No Signals in ${selectedCategory.shortLabel}"
                    else -> "Your Signal Digest Is Ready"
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Text(
                text = when {
                    groupingMode == FeedGroupingMode.SAVED_ONLY ->
                        "Bookmark high-signal stories from your feed or 30-day archive to keep them pinned here."
                    selectedCategory != null ->
                        "No stories matched this category yet. Clear filters or run a fresh 24h signal sync."
                    else ->
                        "Run an on-device signal synthesis across Hacker News, Lobsters, GitHub Trending, CVE feeds, and engineering blogs."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (groupingMode == FeedGroupingMode.SAVED_ONLY || selectedCategory != null) {
                Button(onClick = onClearFilters) {
                    Text("Show All Top Signal")
                }
            }
            if (groupingMode != FeedGroupingMode.SAVED_ONLY) {
                Button(
                    onClick = onFetch24h,
                    enabled = !isRunning,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isRunning) "Syncing Feeds..." else "Fetch 24h Signal Now")
                }
            }
        }
    }
}

private fun formatShortSyncTime(epochMs: Long): String {
    val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    return formatter.format(Date(epochMs))
}
