package dev.signalengine.feature.digest

import dev.signalengine.core.model.PipelineProgress
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory

enum class FeedGroupingMode {
    TOP_OVERALL,
    BY_CATEGORY,
    SAVED_ONLY,
}

data class DigestFeedUiState(
    val clusters: List<StoryCluster> = emptyList(),
    val groupingMode: FeedGroupingMode = FeedGroupingMode.TOP_OVERALL,
    val selectedCategory: TechCategory? = null,
    val progress: PipelineProgress = PipelineProgress(),
    val lastSyncTimestampMs: Long? = null,
    val activeModelLabel: String = "Deterministic Engine",
    val thermalWarning: String? = null,
)

data class ArchiveSearchUiState(
    val query: String = "",
    val results: List<StoryCluster> = emptyList(),
    val isSearching: Boolean = false,
    val totalArchivedCount: Int = 0,
    val useSemanticBoost: Boolean = true,
)
