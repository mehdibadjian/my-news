package dev.signalengine.feature.digest

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.SignalType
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
    onSignalTypeSelect: (SignalType?) -> Unit = {},
    onSourceNameSelect: (String?) -> Unit = {},
    onSortModeChange: (FeedSortMode) -> Unit = {},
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
    var showCategoryBrowser by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showSourceMenu by remember { mutableStateOf(false) }

    val baseByGrouping = remember(uiState.clusters, uiState.groupingMode) {
        when (uiState.groupingMode) {
            FeedGroupingMode.SAVED_ONLY -> uiState.clusters.filter { it.isSaved }
            FeedGroupingMode.TOP_OVERALL,
            FeedGroupingMode.BY_CATEGORY,
            -> uiState.clusters
        }
    }

    val categoryCounts = remember(baseByGrouping) {
        baseByGrouping.groupingBy { it.primaryCategory }.eachCount()
    }

    val availableSourceNames = remember(baseByGrouping) {
        baseByGrouping
            .flatMap { it.sourceNames }
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
    }

    val filteredClusters = remember(
        baseByGrouping,
        uiState.selectedCategory,
        uiState.selectedSignalType,
        uiState.selectedSourceName,
        uiState.sortMode,
    ) {
        val filtered = baseByGrouping.filter { cluster ->
            val catOk = uiState.selectedCategory == null || cluster.primaryCategory == uiState.selectedCategory
            val sigOk = uiState.selectedSignalType == null || cluster.signalType == uiState.selectedSignalType
            val srcOk = uiState.selectedSourceName == null ||
                cluster.sourceNames.any { it.equals(uiState.selectedSourceName, ignoreCase = true) }
            catOk && sigOk && srcOk
        }
        when (uiState.sortMode) {
            FeedSortMode.TOP_SIGNAL -> filtered.sortedWith(
                compareByDescending<StoryCluster> { it.finalScore }
                    .thenByDescending { it.publishedAtEpochMs },
            )
            FeedSortMode.LATEST -> filtered.sortedWith(
                compareByDescending<StoryCluster> { it.publishedAtEpochMs }
                    .thenByDescending { it.finalScore },
            )
            FeedSortMode.MOST_SOURCES -> filtered.sortedWith(
                compareByDescending<StoryCluster> { it.sourceCount }
                    .thenByDescending { it.finalScore },
            )
        }
    }

    val hasActiveFilters = uiState.selectedCategory != null ||
        uiState.selectedSignalType != null ||
        uiState.selectedSourceName != null

    val showRibbon = uiState.progress.isRunning ||
        !uiState.progress.errorMessage.isNullOrBlank() ||
        !uiState.progress.warningMessage.isNullOrBlank()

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
                                Text(
                                    text = "${filteredClusters.size} stories",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    maxLines = 1,
                                )
                            }
                        }

                        uiState.lastSyncTimestampMs?.let { ts ->
                            val formatted = remember(ts) { formatShortSyncTime(ts) }
                            Text(
                                text = "Updated: $formatted",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showCategoryBrowser = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Category,
                            contentDescription = "Browse all 12 detailed categories",
                        )
                    }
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
                                    triggerType = if (uiState.selectedCategory != null) {
                                        SyncTriggerType.ONDEMAND_SCOPED
                                    } else {
                                        SyncTriggerType.ONDEMAND_FULL
                                    },
                                    scopedCategory = uiState.selectedCategory,
                                    overrideConstraints = true,
                                ),
                            )
                        },
                        enabled = !uiState.progress.isRunning,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh news",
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
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                    )
                },
                text = {
                    Text(
                        text = if (uiState.progress.isRunning) "Refreshing…" else "Refresh News",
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
                    thermalWarning = null,
                    onCancelClick = onCancelFetch,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            // Grouping Mode Segmented Row
            val modeOptions = listOf(
                FeedGroupingMode.TOP_OVERALL to "Feed",
                FeedGroupingMode.BY_CATEGORY to "By Category",
                FeedGroupingMode.SAVED_ONLY to "Saved",
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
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

            // Horizontal Scrollable 12 Detailed Category Filter Chips with Live Counts
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "cat_browse") {
                    AssistChip(
                        onClick = { showCategoryBrowser = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Category,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text("12 Categories") },
                    )
                }
                item(key = "cat_all") {
                    FilterChip(
                        selected = uiState.selectedCategory == null,
                        onClick = { onCategorySelect(null) },
                        label = { Text("All (${baseByGrouping.size})") },
                    )
                }
                items(
                    items = TechCategory.entries,
                    key = { it.name },
                ) { category ->
                    val count = categoryCounts[category] ?: 0
                    FilterChip(
                        selected = uiState.selectedCategory == category,
                        onClick = {
                            val next = if (uiState.selectedCategory == category) null else category
                            onCategorySelect(next)
                        },
                        label = {
                            Text(
                                text = if (count > 0) "${category.shortLabel} ($count)" else category.shortLabel,
                                maxLines = 1,
                            )
                        },
                    )
                }
            }

            // Secondary Filter & Sort Bar (Sort + Source + Signal Type pills + Clear)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "sort_chip") {
                    Box {
                        AssistChip(
                            onClick = { showSortMenu = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Sort,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(uiState.sortMode.label) },
                        )
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            FeedSortMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = mode.label,
                                            fontWeight = if (uiState.sortMode == mode) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        onSortModeChange(mode)
                                        showSortMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                if (availableSourceNames.isNotEmpty()) {
                    item(key = "source_chip") {
                        Box {
                            FilterChip(
                                selected = uiState.selectedSourceName != null,
                                onClick = { showSourceMenu = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.FilterList,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        text = uiState.selectedSourceName ?: "All Sources",
                                        maxLines = 1,
                                    )
                                },
                            )
                            DropdownMenu(
                                expanded = showSourceMenu,
                                onDismissRequest = { showSourceMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "All Sources (${baseByGrouping.size})",
                                            fontWeight = if (uiState.selectedSourceName == null) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        onSourceNameSelect(null)
                                        showSourceMenu = false
                                    },
                                )
                                availableSourceNames.forEach { (sourceName, count) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "$sourceName ($count)",
                                                fontWeight = if (uiState.selectedSourceName == sourceName) FontWeight.Bold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = {
                                            onSourceNameSelect(sourceName)
                                            showSourceMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                items(
                    items = SignalType.entries,
                    key = { "sig_${it.name}" },
                ) { sigType ->
                    FilterChip(
                        selected = uiState.selectedSignalType == sigType,
                        onClick = {
                            onSignalTypeSelect(if (uiState.selectedSignalType == sigType) null else sigType)
                        },
                        label = { Text(sigType.displayName, maxLines = 1) },
                    )
                }

                if (hasActiveFilters) {
                    item(key = "clear_filters") {
                        AssistChip(
                            onClick = {
                                onCategorySelect(null)
                                onSignalTypeSelect(null)
                                onSourceNameSelect(null)
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                            },
                            label = { Text("Reset") },
                        )
                    }
                }
            }

            // Active Detailed Category Context Banner with Inline Scoped Refresh
            uiState.selectedCategory?.let { category ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = category.displayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (category.description.isNotBlank()) {
                                Text(
                                    text = category.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(
                            onClick = {
                                onTriggerFetch(
                                    FetchRequest(
                                        triggerType = SyncTriggerType.ONDEMAND_SCOPED,
                                        scopedCategory = category,
                                        overrideConstraints = true,
                                    ),
                                )
                            },
                            enabled = !uiState.progress.isRunning,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Refresh")
                        }
                    }
                }
            }

            // PullToRefreshBox wrapping LazyColumn
            PullToRefreshBox(
                isRefreshing = uiState.progress.isRunning,
                onRefresh = {
                    onTriggerFetch(
                        FetchRequest(
                            triggerType = if (uiState.selectedCategory != null) {
                                SyncTriggerType.ONDEMAND_SCOPED
                            } else {
                                SyncTriggerType.ONDEMAND_FULL
                            },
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
                                hasActiveFilters = hasActiveFilters,
                                isRunning = uiState.progress.isRunning,
                                onClearFilters = {
                                    onGroupingModeChange(FeedGroupingMode.TOP_OVERALL)
                                    onCategorySelect(null)
                                    onSignalTypeSelect(null)
                                    onSourceNameSelect(null)
                                },
                                onFetch24h = {
                                    onTriggerFetch(
                                        FetchRequest(
                                            triggerType = SyncTriggerType.ONDEMAND_FULL,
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
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onCategorySelect(category) }
                                        .padding(top = 8.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = category.displayName,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        if (category.description.isNotBlank()) {
                                            Text(
                                                text = category.description,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${categoryClusters.size} ›",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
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
    if (showCategoryBrowser) {
        DetailedCategoriesSheet(
            selectedCategory = uiState.selectedCategory,
            categoryCounts = categoryCounts,
            totalCount = baseByGrouping.size,
            isRunning = uiState.progress.isRunning,
            onSelectCategory = { cat ->
                onCategorySelect(cat)
                showCategoryBrowser = false
            },
            onRefreshCategory = { cat ->
                onCategorySelect(cat)
                onTriggerFetch(
                    FetchRequest(
                        triggerType = if (cat != null) SyncTriggerType.ONDEMAND_SCOPED else SyncTriggerType.ONDEMAND_FULL,
                        scopedCategory = cat,
                        overrideConstraints = true,
                    ),
                )
                showCategoryBrowser = false
            },
            onDismiss = { showCategoryBrowser = false },
        )
    }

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailedCategoriesSheet(
    selectedCategory: TechCategory?,
    categoryCounts: Map<TechCategory, Int>,
    totalCount: Int,
    isRunning: Boolean,
    onSelectCategory: (TechCategory?) -> Unit,
    onRefreshCategory: (TechCategory?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Detailed Tech Categories",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = "Tap any category to filter or refresh that topic instantly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = { onRefreshCategory(null) },
                    enabled = !isRunning,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Refresh All")
                }
            }

            // All categories row
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selectedCategory == null) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    1.dp,
                    if (selectedCategory == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelectCategory(null) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "All Categories",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = "Complete ranked feed across all 12 detailed tech & OSS topics",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "$totalCount",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            TechCategory.entries.forEach { category ->
                val count = categoryCounts[category] ?: 0
                val isSelected = selectedCategory == category
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectCategory(category) },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = category.displayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            )
                            if (category.description.isNotBlank()) {
                                Text(
                                    text = category.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = "$count",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        IconButton(
                            onClick = { onRefreshCategory(category) },
                            enabled = !isRunning,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh ${category.shortLabel}",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DigestEmptyState(
    groupingMode: FeedGroupingMode,
    selectedCategory: TechCategory?,
    hasActiveFilters: Boolean,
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
                    selectedCategory != null -> "No Stories in ${selectedCategory.shortLabel}"
                    hasActiveFilters -> "No Stories Match Current Filters"
                    else -> "Your Tech & OSS Feed Is Ready"
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
            )
            Text(
                text = when {
                    groupingMode == FeedGroupingMode.SAVED_ONLY ->
                        "Bookmark high-signal stories from your feed or archive to pin them here."
                    hasActiveFilters ->
                        "Try clearing filters or refresh feeds to fetch the latest stories across all 12 categories."
                    else ->
                        "Instantly fetch and categorize the latest stories from Hacker News, Lobsters, GitHub Trending, CISA KEV, LWN, Cloudflare, Kubernetes, web.dev, and Android Developers."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (groupingMode == FeedGroupingMode.SAVED_ONLY || hasActiveFilters) {
                OutlinedButton(onClick = onClearFilters) {
                    Text("Reset Filters")
                }
            }
            if (groupingMode != FeedGroupingMode.SAVED_ONLY) {
                Button(
                    onClick = onFetch24h,
                    enabled = !isRunning,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isRunning) "Refreshing Feeds…" else "Refresh News Now")
                }
            }
        }
    }
}

private fun formatShortSyncTime(epochMs: Long): String {
    val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    return formatter.format(Date(epochMs))
}
