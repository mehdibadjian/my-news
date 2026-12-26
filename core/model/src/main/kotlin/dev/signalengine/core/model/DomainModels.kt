package dev.signalengine.core.model

import kotlinx.serialization.Serializable

@Serializable
data class VelocityMetrics(
    val githubStars: Int = 0,
    val githubStarDelta24h: Int = 0,
    val hnScore: Int = 0,
    val hnComments: Int = 0,
    val hfLikes: Int = 0,
    val hfDownloads: Int = 0,
    val cvssScore: Double? = null,
    val isCisaKev: Boolean = false,
    val cveIds: List<String> = emptyList(),
    val repoFullName: String? = null,
    val primaryLanguage: String? = null,
    val license: String? = null,
    val latestReleaseTag: String? = null,
)

@Serializable
data class ScoreBreakdown(
    val corroborationScore: Double = 0.0,
    val velocityScore: Double = 0.0,
    val slmImpactScore: Double = 0.0,
    val userAffinityScore: Double = 0.0,
    val criticalBonus: Double = 0.0,
    val finalScore: Double = 0.0,
    val reasoning: String = "",
)

@Serializable
data class SourceConfig(
    val id: String,
    val name: String,
    val tier: Int,
    val url: String,
    val connectorType: ConnectorType,
    val trustWeight: Double = 1.0,
    val etag: String? = null,
    val lastModified: String? = null,
    val enabled: Boolean = true,
    val customMappingJson: String? = null,
)

@Serializable
data class RawItem(
    val id: String,
    val sourceId: String,
    val sourceName: String = "",
    val canonicalUrl: String,
    val canonicalUrlHash: String,
    val title: String,
    val snippet400: String,
    val publishedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
    val velocityMetrics: VelocityMetrics = VelocityMetrics(),
    val author: String? = null,
    val rawTags: List<String> = emptyList(),
)

@Serializable
data class StoryCluster(
    val id: String,
    val digestDate: String,
    val primaryCategory: TechCategory,
    val signalType: SignalType,
    val cleanHeadline: String,
    val takeaway: String,
    val tags: List<String>,
    val finalScore: Double,
    val scoreBreakdown: ScoreBreakdown,
    val sourceCount: Int,
    val canonicalUrl: String,
    val sourceNames: List<String> = emptyList(),
    val corroboratingUrls: List<String> = emptyList(),
    val velocityMetrics: VelocityMetrics = VelocityMetrics(),
    val publishedAtEpochMs: Long = 0L,
    val isSaved: Boolean = false,
    val embedding: List<Float> = emptyList(),
)

@Serializable
data class WatchlistEntry(
    val id: String,
    val type: WatchlistType,
    val value: String,
    val boostWeight: Double = 1.5,
)

@Serializable
data class SyncRunRecord(
    val id: String,
    val triggerType: SyncTriggerType,
    val startedAtEpochMs: Long,
    val durationMs: Long = 0L,
    val itemsIngested: Int = 0,
    val clustersCreated: Int = 0,
    val modelId: String = "deterministic",
    val status: SyncStatus = SyncStatus.RUNNING,
    val errorMessage: String? = null,
)
