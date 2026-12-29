package dev.signalengine.feature.digest

import dev.signalengine.core.model.PipelineProgress
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory

enum class FeedGroupingMode {
    TOP_OVERALL,
    BY_CATEGORY,
    SAVED_ONLY,
}

enum class FeedSortMode(val label: String) {
    TOP_SIGNAL("Top Signal"),
    LATEST("Latest"),
    MOST_SOURCES("Most Sources"),
}

data class DigestFeedUiState(
    val clusters: List<StoryCluster> = emptyList(),
    val groupingMode: FeedGroupingMode = FeedGroupingMode.TOP_OVERALL,
    val selectedCategory: TechCategory? = null,
    val selectedSignalType: SignalType? = null,
    val selectedSourceName: String? = null,
    val sortMode: FeedSortMode = FeedSortMode.TOP_SIGNAL,
    val progress: PipelineProgress = PipelineProgress(),
    val lastSyncTimestampMs: Long? = null,
    val activeModelLabel: String = "Instant Feed",
    val thermalWarning: String? = null,
)

data class ArchiveSearchUiState(
    val query: String = "",
    val results: List<StoryCluster> = emptyList(),
    val isSearching: Boolean = false,
    val totalArchivedCount: Int = 0,
    val useSemanticBoost: Boolean = true,
)
