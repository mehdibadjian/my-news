package dev.signalengine.core.database

import androidx.sqlite.db.SimpleSQLiteQuery
import dev.signalengine.core.model.ConnectorType
import dev.signalengine.core.model.RawItem
import dev.signalengine.core.model.ScoreBreakdown
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.SourceConfig
import dev.signalengine.core.model.StarterFeedManifest
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.SyncRunRecord
import dev.signalengine.core.model.SyncStatus
import dev.signalengine.core.model.SyncTriggerType
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.VelocityMetrics
import dev.signalengine.core.model.WatchlistEntry
import dev.signalengine.core.model.WatchlistType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object Fts5QuerySanitizer {
    private val tokenRegex = Regex("""[\p{L}\p{N}_]+""")

    fun tokenize(rawQuery: String): List<String> {
        if (rawQuery.isBlank()) return emptyList()
        return tokenRegex.findAll(rawQuery)
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun sanitize(rawQuery: String): String {
        val tokens = tokenize(rawQuery)
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(separator = " ") { token ->
            "\"$token\"*"
        }
    }
}

class SignalRepository(
    private val db: SignalDatabase,
) {
    private val sourceDao = db.sourceDao()
    private val rawItemDao = db.rawItemDao()
    private val storyClusterDao = db.storyClusterDao()
    private val watchlistDao = db.watchlistDao()
    private val syncRunDao = db.syncRunDao()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    suspend fun seedDefaultSourcesIfEmpty() {
        val existing = sourceDao.getAll()
        if (existing.isEmpty()) {
            sourceDao.upsertAll(StarterFeedManifest.sources.map { it.toEntity() })
            return
        }
        val existingById = existing.associateBy { it.id }
        val toUpsert = mutableListOf<SourceEntity>()
        for (starter in StarterFeedManifest.sources) {
            val current = existingById[starter.id]
            if (current == null) {
                toUpsert += starter.toEntity()
            } else if (starter.id == "oss_projects_dev" && current.url.contains("ossprojects.dev")) {
                toUpsert += current.copy(
                    name = starter.name,
                    url = starter.url,
                    connectorType = starter.connectorType.name,
                )
            }
        }
        if (toUpsert.isNotEmpty()) {
            sourceDao.upsertAll(toUpsert)
        }
    }

    fun observeSources(): Flow<List<SourceConfig>> =
        sourceDao.observeAll()
            .map { list -> list.map { it.toDomain() } }
            .catch { emit(emptyList()) }

    suspend fun getEnabledSources(): List<SourceConfig> =
        sourceDao.getEnabled().map { it.toDomain() }

    suspend fun getAllSources(): List<SourceConfig> =
        sourceDao.getAll().map { it.toDomain() }

    suspend fun upsertSource(source: SourceConfig) {
        sourceDao.upsert(source.toEntity())
    }

    suspend fun upsertSources(sources: List<SourceConfig>) {
        if (sources.isNotEmpty()) {
            sourceDao.upsertAll(sources.map { it.toEntity() })
        }
    }

    suspend fun deleteSource(id: String) {
        sourceDao.deleteById(id)
    }

    suspend fun updateSourceCacheHeaders(
        sourceId: String,
        etag: String?,
        lastModified: String?,
    ) {
        sourceDao.updateCacheHeaders(sourceId, etag, lastModified)
    }

    suspend fun insertRawItems(items: List<RawItem>) {
        if (items.isNotEmpty()) {
            rawItemDao.upsertAll(items.map { it.toEntity() })
        }
    }

    suspend fun getExistingUrlHashesSince(cutoffMs: Long): Set<String> =
        rawItemDao.getUrlHashesSince(cutoffMs).toHashSet()

    suspend fun getRawItemsSince(cutoffMs: Long): List<RawItem> =
        rawItemDao.getSince(cutoffMs).map { it.toDomain() }

    fun observeLatestClusters(limit: Int = 100): Flow<List<StoryCluster>> =
        storyClusterDao.observeLatest(limit)
            .map { list -> list.map { it.toDomain() } }
            .catch { emit(emptyList()) }

    fun observeClustersByCategory(category: TechCategory): Flow<List<StoryCluster>> =
        storyClusterDao.observeByCategory(category.name)
            .map { list -> list.map { it.toDomain() } }
            .catch { emit(emptyList()) }

    fun observeSavedClusters(): Flow<List<StoryCluster>> =
        storyClusterDao.observeSaved()
            .map { list -> list.map { it.toDomain() } }
            .catch { emit(emptyList()) }

    suspend fun getClustersSince(cutoffMs: Long): List<StoryCluster> =
        storyClusterDao.getSince(cutoffMs).map { it.toDomain() }

    suspend fun getClusterById(id: String): StoryCluster? =
        storyClusterDao.getById(id)?.toDomain()

    suspend fun upsertClustersWithLinks(
        clusters: List<StoryCluster>,
        links: List<Pair<String, String>>,
    ) {
        val clusterEntities = clusters.map { it.toEntity() }
        val crossRefs = links.map { (clusterId, rawItemId) ->
            ClusterItemCrossRef(clusterId = clusterId, rawItemId = rawItemId)
        }
        storyClusterDao.upsertClustersWithLinks(clusterEntities, crossRefs)
    }

    suspend fun toggleSaved(clusterId: String) {
        storyClusterDao.toggleSaved(clusterId)
    }

    suspend fun searchFts5(query: String, limit: Int = 40): List<StoryCluster> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()

        val sanitized = Fts5QuerySanitizer.sanitize(trimmed)
        if (sanitized.isEmpty() || db.activeFtsMode == FtsMode.NONE) {
            return storyClusterDao.searchLike(trimmed, limit).map { it.toDomain() }
        }

        val sql = when (db.activeFtsMode) {
            FtsMode.FTS5 -> """
                SELECT sc.* FROM story_clusters sc
                INNER JOIN story_clusters_fts fts ON sc.id = fts.cluster_id
                WHERE story_clusters_fts MATCH ?
                ORDER BY bm25(story_clusters_fts) ASC, sc.finalScore DESC
                LIMIT ?
            """.trimIndent()
            FtsMode.FTS4 -> """
                SELECT sc.* FROM story_clusters sc
                INNER JOIN story_clusters_fts fts ON sc.id = fts.cluster_id
                WHERE story_clusters_fts MATCH ?
                ORDER BY sc.finalScore DESC, sc.publishedAtEpochMs DESC
                LIMIT ?
            """.trimIndent()
            FtsMode.NONE -> ""
        }

        val ftsResults = try {
            if (sql.isEmpty()) {
                emptyList()
            } else {
                val supportQuery = SimpleSQLiteQuery(sql, arrayOf<Any>(sanitized, limit))
                storyClusterDao.searchByFts5(supportQuery)
            }
        } catch (_: Throwable) {
            storyClusterDao.searchLike(trimmed, limit)
        }

        val finalResults = if (ftsResults.isEmpty()) {
            storyClusterDao.searchLike(trimmed, limit)
        } else {
            ftsResults
        }
        return finalResults.map { it.toDomain() }
    }

    fun observeWatchlist(): Flow<List<WatchlistEntry>> =
        watchlistDao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun getWatchlist(): List<WatchlistEntry> =
        watchlistDao.getAll().map { it.toDomain() }

    suspend fun upsertWatchlist(entry: WatchlistEntry) {
        watchlistDao.upsert(entry.toEntity())
    }

    suspend fun deleteWatchlist(id: String) {
        watchlistDao.deleteById(id)
    }

    fun observeSyncRuns(limit: Int = 30): Flow<List<SyncRunRecord>> =
        syncRunDao.observeLatest(limit).map { list -> list.map { it.toDomain() } }

    suspend fun upsertSyncRun(run: SyncRunRecord) {
        syncRunDao.upsert(run.toEntity())
    }

    suspend fun getLastCompletedFullRun(): SyncRunRecord? =
        syncRunDao.getLastCompletedFullRun()?.toDomain()

    suspend fun getLastCompletedRun(): SyncRunRecord? =
        syncRunDao.getLastCompletedRun()?.toDomain()

    suspend fun pruneOlderThanDays(days: Int = 30) {
        val clampedDays = days.coerceAtLeast(1)
        val cutoffMs = System.currentTimeMillis() - clampedDays * MILLIS_PER_DAY
        storyClusterDao.deleteOlderThan(cutoffMs)
        rawItemDao.deleteOlderThan(cutoffMs)
        storyClusterDao.deleteOrphanedLinks()
        syncRunDao.deleteOlderThan(cutoffMs)
    }

    private fun SourceEntity.toDomain(): SourceConfig = SourceConfig(
        id = id,
        name = name,
        tier = tier,
        url = url,
        connectorType = runCatching { ConnectorType.valueOf(connectorType) }
            .getOrDefault(ConnectorType.RSS),
        trustWeight = trustWeight,
        etag = etag,
        lastModified = lastModified,
        enabled = enabled,
        customMappingJson = customMappingJson,
    )

    private fun SourceConfig.toEntity(): SourceEntity = SourceEntity(
        id = id,
        name = name,
        tier = tier,
        url = url,
        connectorType = connectorType.name,
        trustWeight = trustWeight,
        etag = etag,
        lastModified = lastModified,
        enabled = enabled,
        customMappingJson = customMappingJson,
    )

    private fun RawItemEntity.toDomain(): RawItem = RawItem(
        id = id,
        sourceId = sourceId,
        sourceName = sourceName,
        canonicalUrl = canonicalUrl,
        canonicalUrlHash = canonicalUrlHash,
        title = title,
        snippet400 = snippet400,
        publishedAtEpochMs = publishedAtEpochMs,
        fetchedAtEpochMs = fetchedAtEpochMs,
        velocityMetrics = decodeOrDefault(velocityMetricsJson, VelocityMetrics()),
        author = author,
        rawTags = decodeOrDefault(rawTagsJson, emptyList()),
    )

    private fun RawItem.toEntity(): RawItemEntity = RawItemEntity(
        id = id,
        sourceId = sourceId,
        sourceName = sourceName,
        canonicalUrl = canonicalUrl,
        canonicalUrlHash = canonicalUrlHash,
        title = title,
        snippet400 = snippet400,
        publishedAtEpochMs = publishedAtEpochMs,
        fetchedAtEpochMs = fetchedAtEpochMs,
        velocityMetricsJson = json.encodeToString(velocityMetrics),
        author = author,
        rawTagsJson = json.encodeToString(rawTags),
    )

    private fun StoryClusterEntity.toDomain(): StoryCluster = StoryCluster(
        id = id,
        digestDate = digestDate,
        primaryCategory = TechCategory.fromStringOrDefault(primaryCategory),
        signalType = SignalType.fromStringOrDefault(signalType),
        cleanHeadline = cleanHeadline,
        takeaway = takeaway,
        tags = decodeOrDefault(tagsJson, emptyList()),
        finalScore = finalScore,
        scoreBreakdown = decodeOrDefault(scoreBreakdownJson, ScoreBreakdown(finalScore = finalScore)),
        sourceCount = sourceCount,
        canonicalUrl = canonicalUrl,
        sourceNames = decodeOrDefault(sourceNamesJson, emptyList()),
        corroboratingUrls = decodeOrDefault(corroboratingUrlsJson, emptyList()),
        velocityMetrics = decodeOrDefault(velocityMetricsJson, VelocityMetrics()),
        publishedAtEpochMs = publishedAtEpochMs,
        isSaved = isSaved,
        embedding = FloatVectorConverter.fromByteArray(embeddingBlob),
    )

    private fun StoryCluster.toEntity(): StoryClusterEntity = StoryClusterEntity(
        id = id,
        digestDate = digestDate,
        primaryCategory = primaryCategory.name,
        signalType = signalType.name,
        cleanHeadline = cleanHeadline,
        takeaway = takeaway,
        tagsJson = json.encodeToString(tags),
        finalScore = finalScore,
        scoreBreakdownJson = json.encodeToString(scoreBreakdown),
        sourceCount = sourceCount,
        canonicalUrl = canonicalUrl,
        sourceNamesJson = json.encodeToString(sourceNames),
        corroboratingUrlsJson = json.encodeToString(corroboratingUrls),
        velocityMetricsJson = json.encodeToString(velocityMetrics),
        publishedAtEpochMs = publishedAtEpochMs,
        isSaved = isSaved,
        embeddingBlob = embedding.takeIf { it.isNotEmpty() }?.let(FloatVectorConverter::toByteArray),
    )

    private fun WatchlistEntity.toDomain(): WatchlistEntry = WatchlistEntry(
        id = id,
        type = runCatching { WatchlistType.valueOf(type) }
            .getOrDefault(WatchlistType.KEYWORD),
        value = value,
        boostWeight = boostWeight,
    )

    private fun WatchlistEntry.toEntity(): WatchlistEntity = WatchlistEntity(
        id = id,
        type = type.name,
        value = value,
        boostWeight = boostWeight,
    )

    private fun SyncRunEntity.toDomain(): SyncRunRecord = SyncRunRecord(
        id = id,
        triggerType = runCatching { SyncTriggerType.valueOf(triggerType) }
            .getOrDefault(SyncTriggerType.ONDEMAND_DELTA),
        startedAtEpochMs = startedAtEpochMs,
        durationMs = durationMs,
        itemsIngested = itemsIngested,
        clustersCreated = clustersCreated,
        modelId = modelId,
        status = runCatching { SyncStatus.valueOf(status) }
            .getOrDefault(SyncStatus.FAILED),
        errorMessage = errorMessage,
    )

    private fun SyncRunRecord.toEntity(): SyncRunEntity = SyncRunEntity(
        id = id,
        triggerType = triggerType.name,
        startedAtEpochMs = startedAtEpochMs,
        durationMs = durationMs,
        itemsIngested = itemsIngested,
        clustersCreated = clustersCreated,
        modelId = modelId,
        status = status.name,
        errorMessage = errorMessage,
    )

    private inline fun <reified T> decodeOrDefault(rawJson: String, defaultValue: T): T {
        if (rawJson.isBlank()) return defaultValue
        return runCatching { json.decodeFromString<T>(rawJson) }.getOrDefault(defaultValue)
    }

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
    }
}
