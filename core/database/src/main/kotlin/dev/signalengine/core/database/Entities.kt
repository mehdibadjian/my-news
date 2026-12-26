package dev.signalengine.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val tier: Int,
    val url: String,
    val connectorType: String,
    val trustWeight: Double,
    val etag: String?,
    val lastModified: String?,
    val enabled: Boolean,
    val customMappingJson: String?,
)

@Entity(
    tableName = "raw_items",
    indices = [
        Index(value = ["canonicalUrlHash"]),
        Index(value = ["publishedAtEpochMs"]),
        Index(value = ["sourceId"]),
    ],
)
data class RawItemEntity(
    @PrimaryKey
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val canonicalUrl: String,
    val canonicalUrlHash: String,
    val title: String,
    val snippet400: String,
    val publishedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
    val velocityMetricsJson: String,
    val author: String?,
    val rawTagsJson: String,
)

@Entity(
    tableName = "story_clusters",
    indices = [
        Index(value = ["digestDate"]),
        Index(value = ["primaryCategory"]),
        Index(value = ["publishedAtEpochMs"]),
        Index(value = ["finalScore"]),
    ],
)
data class StoryClusterEntity(
    @PrimaryKey
    val id: String,
    val digestDate: String,
    val primaryCategory: String,
    val signalType: String,
    val cleanHeadline: String,
    val takeaway: String,
    val tagsJson: String,
    val finalScore: Double,
    val scoreBreakdownJson: String,
    val sourceCount: Int,
    val canonicalUrl: String,
    val sourceNamesJson: String,
    val corroboratingUrlsJson: String,
    val velocityMetricsJson: String,
    val publishedAtEpochMs: Long,
    val isSaved: Boolean,
    val embeddingBlob: ByteArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as StoryClusterEntity

        if (id != other.id) return false
        if (digestDate != other.digestDate) return false
        if (primaryCategory != other.primaryCategory) return false
        if (signalType != other.signalType) return false
        if (cleanHeadline != other.cleanHeadline) return false
        if (takeaway != other.takeaway) return false
        if (tagsJson != other.tagsJson) return false
        if (finalScore != other.finalScore) return false
        if (scoreBreakdownJson != other.scoreBreakdownJson) return false
        if (sourceCount != other.sourceCount) return false
        if (canonicalUrl != other.canonicalUrl) return false
        if (sourceNamesJson != other.sourceNamesJson) return false
        if (corroboratingUrlsJson != other.corroboratingUrlsJson) return false
        if (velocityMetricsJson != other.velocityMetricsJson) return false
        if (publishedAtEpochMs != other.publishedAtEpochMs) return false
        if (isSaved != other.isSaved) return false
        if (embeddingBlob != null) {
            if (other.embeddingBlob == null) return false
            if (!embeddingBlob.contentEquals(other.embeddingBlob)) return false
        } else if (other.embeddingBlob != null) {
            return false
        }

        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + digestDate.hashCode()
        result = 31 * result + primaryCategory.hashCode()
        result = 31 * result + signalType.hashCode()
        result = 31 * result + cleanHeadline.hashCode()
        result = 31 * result + takeaway.hashCode()
        result = 31 * result + tagsJson.hashCode()
        result = 31 * result + finalScore.hashCode()
        result = 31 * result + scoreBreakdownJson.hashCode()
        result = 31 * result + sourceCount
        result = 31 * result + canonicalUrl.hashCode()
        result = 31 * result + sourceNamesJson.hashCode()
        result = 31 * result + corroboratingUrlsJson.hashCode()
        result = 31 * result + velocityMetricsJson.hashCode()
        result = 31 * result + publishedAtEpochMs.hashCode()
        result = 31 * result + isSaved.hashCode()
        result = 31 * result + (embeddingBlob?.contentHashCode() ?: 0)
        return result
    }
}

@Entity(
    tableName = "cluster_items",
    primaryKeys = ["clusterId", "rawItemId"],
    indices = [
        Index(value = ["clusterId"]),
        Index(value = ["rawItemId"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = StoryClusterEntity::class,
            parentColumns = ["id"],
            childColumns = ["clusterId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ClusterItemCrossRef(
    val clusterId: String,
    val rawItemId: String,
)

@Entity(tableName = "watchlists")
data class WatchlistEntity(
    @PrimaryKey
    val id: String,
    val type: String,
    val value: String,
    val boostWeight: Double,
)

@Entity(
    tableName = "sync_runs",
    indices = [
        Index(value = ["startedAtEpochMs"]),
    ],
)
data class SyncRunEntity(
    @PrimaryKey
    val id: String,
    val triggerType: String,
    val startedAtEpochMs: Long,
    val durationMs: Long,
    val itemsIngested: Int,
    val clustersCreated: Int,
    val modelId: String,
    val status: String,
    val errorMessage: String?,
)
