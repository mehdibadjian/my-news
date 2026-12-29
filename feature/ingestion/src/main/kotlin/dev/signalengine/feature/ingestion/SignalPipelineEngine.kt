package dev.signalengine.feature.ingestion

import dev.signalengine.core.aiedge.ModelStorageManager
import dev.signalengine.core.aiedge.SequentialModelLifecycleManager
import dev.signalengine.core.aiedge.ThermalGovernor
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.PipelineProgress
import dev.signalengine.core.model.PipelineStage
import dev.signalengine.core.model.RawItem
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.SourceConfig
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.SyncRunRecord
import dev.signalengine.core.model.SyncStatus
import dev.signalengine.core.model.SyncTriggerType
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.VelocityMetrics
import dev.signalengine.core.network.FeedIngestionClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

class SignalPipelineEngine(
    private val repository: SignalRepository,
    private val preferencesStore: AppPreferencesStore,
    private val feedClient: FeedIngestionClient,
    private val lifecycleManager: SequentialModelLifecycleManager,
    private val modelStorageManager: ModelStorageManager,
    private val thermalGovernor: ThermalGovernor,
) {

    suspend fun execute(
        request: FetchRequest,
        runId: String = UUID.randomUUID().toString(),
        warningMessage: String? = null,
        onProgress: suspend (PipelineProgress) -> Unit = {},
    ): SyncRunRecord {
        val startedAtMs = System.currentTimeMillis()
        val digestDate = LocalDate.now().toString()
        var currentModelId = "deterministic"
        var itemsIngested = 0
        var clustersPersisted = 0

        val batchClusters = ArrayList<StoryCluster>(PERSIST_BATCH_SIZE)
        val batchLinks = ArrayList<Pair<String, String>>(PERSIST_BATCH_SIZE * 2)

        suspend fun flushBatch() {
            if (batchClusters.isNotEmpty()) {
                repository.upsertClustersWithLinks(batchClusters.toList(), batchLinks.toList())
                clustersPersisted += batchClusters.size
                batchClusters.clear()
                batchLinks.clear()
            }
        }

        val initialRun = SyncRunRecord(
            id = runId,
            triggerType = request.triggerType,
            startedAtEpochMs = startedAtMs,
            status = SyncStatus.RUNNING,
            modelId = currentModelId,
        )
        repository.seedDefaultSourcesIfEmpty()
        repository.upsertSyncRun(initialRun)

        try {
            val noiseBlocklist = preferencesStore.noiseBlocklistFlow.first()
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }

            currentModelId = "fast-rules"

            val allSources = repository.getAllSources()
            val sourceTrustById = allSources.associate { it.id to it.trustWeight }
            val targetSources = selectTargetSources(allSources, request)

            // ── Feed Fetch ───────────────────────────────────────────────────
            onProgress(
                PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.FETCHING_FEEDS,
                    triggerType = request.triggerType,
                    currentStep = 0,
                    totalSteps = targetSources.size.coerceAtLeast(1),
                    statusMessage = "Refreshing ${targetSources.size} news sources…",
                    isRunning = true,
                    warningMessage = warningMessage,
                ),
            )

            val freshItems = fetchSourcesBounded(
                sources = targetSources,
                nowMs = startedAtMs,
                onSourceCompleted = { done, total, fetchedSoFar ->
                    onProgress(
                        PipelineProgress(
                            runId = runId,
                            stage = PipelineStage.FETCHING_FEEDS,
                            triggerType = request.triggerType,
                            currentStep = done,
                            totalSteps = total,
                            statusMessage = "Fetched $done/$total sources ($fetchedSoFar items)",
                            itemsFetched = fetchedSoFar,
                            isRunning = true,
                            warningMessage = warningMessage,
                        ),
                    )
                },
            )

            currentCoroutineContext().ensureActive()

            // ── Stage 1: Deterministic Normalization & Pre-Triage ────────────
            onProgress(
                PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.TRIAGE,
                    triggerType = request.triggerType,
                    currentStep = 0,
                    totalSteps = 1,
                    statusMessage = "Filtering noise and deduplicating 24h window…",
                    itemsFetched = freshItems.size,
                    isRunning = true,
                    warningMessage = warningMessage,
                ),
            )

            val cutoffMs = startedAtMs - MILLIS_24H
            val existingHashesBeforeInsert = if (request.triggerType == SyncTriggerType.ONDEMAND_DELTA) {
                repository.getExistingUrlHashesSince(cutoffMs)
            } else {
                emptySet()
            }

            val validFreshItems = freshItems
                .filter { it.publishedAtEpochMs >= cutoffMs }
                .filterNot { matchesNoiseBlocklist(it, noiseBlocklist) }

            if (validFreshItems.isNotEmpty()) {
                repository.insertRawItems(validFreshItems)
            }

            val candidatePool: List<RawItem> = if (request.triggerType == SyncTriggerType.ONDEMAND_DELTA) {
                val deltaOnly = validFreshItems.filter { it.canonicalUrlHash !in existingHashesBeforeInsert }
                // If delta returned nothing because feeds were recently fetched, still re-rank recent items cleanly
                if (deltaOnly.isNotEmpty()) {
                    deltaOnly
                } else {
                    repository.getRawItemsSince(cutoffMs)
                        .filter { it.publishedAtEpochMs >= cutoffMs && !matchesNoiseBlocklist(it, noiseBlocklist) }
                }
            } else {
                val scopedSet = request.scopedSourceIds.toSet()
                val storedRecent = repository.getRawItemsSince(cutoffMs)
                    .filter { item ->
                        (scopedSet.isEmpty() || item.sourceId in scopedSet) &&
                            item.publishedAtEpochMs >= cutoffMs &&
                            !matchesNoiseBlocklist(item, noiseBlocklist)
                    }
                (validFreshItems + storedRecent).distinctBy { it.id }
            }

            val candidates = candidatePool
                .distinctBy { "${it.sourceId}|${it.canonicalUrlHash}" }
                .sortedWith(
                    compareByDescending<RawItem> { SemanticClusterer.itemVelocityRank(it) }
                        .thenByDescending { it.publishedAtEpochMs },
                )
                .take(MAX_CANDIDATES)

            itemsIngested = candidates.size

            if (candidates.isEmpty()) {
                repository.pruneOlderThanDays(RETENTION_DAYS)
                val completedRun = SyncRunRecord(
                    id = runId,
                    triggerType = request.triggerType,
                    startedAtEpochMs = startedAtMs,
                    durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L),
                    itemsIngested = 0,
                    clustersCreated = 0,
                    modelId = currentModelId,
                    status = SyncStatus.COMPLETED,
                )
                repository.upsertSyncRun(completedRun)
                onProgress(
                    PipelineProgress(
                        runId = runId,
                        stage = PipelineStage.COMPLETED,
                        triggerType = request.triggerType,
                        currentStep = 1,
                        totalSteps = 1,
                        statusMessage = "Feed is up to date.",
                        itemsFetched = freshItems.size,
                        clustersProcessed = 0,
                        totalClusters = 0,
                        isRunning = false,
                        warningMessage = warningMessage,
                    ),
                )
                return completedRun
            }

            // ── Stage 2: Fast Zero-RAM Lexical Clustering ────────────────────
            onProgress(
                PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.CLUSTERING,
                    triggerType = request.triggerType,
                    currentStep = 0,
                    totalSteps = candidates.size,
                    statusMessage = "Clustering ${candidates.size} stories…",
                    itemsFetched = candidates.size,
                    isRunning = true,
                    warningMessage = warningMessage,
                ),
            )

            val clusterGroups = lifecycleManager.withEmbeddingStage { embeddingEngine ->
                val embeddingsByItemId = HashMap<String, List<Float>>(candidates.size)
                candidates.forEach { item ->
                    currentCoroutineContext().ensureActive()
                    val embeddingInput = buildString {
                        append(item.title)
                        if (item.snippet400.isNotBlank()) {
                            append('\n').append(item.snippet400)
                        }
                        if (item.rawTags.isNotEmpty()) {
                            append('\n').append(item.rawTags.joinToString(" "))
                        }
                    }
                    embeddingsByItemId[item.id] = embeddingEngine.embed(embeddingInput)
                }

                SemanticClusterer.clusterItems(
                    items = candidates,
                    embeddingsByItemId = embeddingsByItemId,
                    digestDate = digestDate,
                    similarityThreshold = DEFAULT_SIMILARITY_THRESHOLD,
                )
            }

            currentCoroutineContext().ensureActive()

            // ── Stage 3: Instant Detailed Categorization & Ranking (Zero LLM) ─
            val watchlist = repository.getWatchlist()
            val totalClusters = clusterGroups.size

            onProgress(
                PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.SLM_SYNTHESIS,
                    triggerType = request.triggerType,
                    currentStep = 0,
                    totalSteps = totalClusters,
                    statusMessage = "Categorizing & ranking $totalClusters stories…",
                    itemsFetched = candidates.size,
                    clustersProcessed = 0,
                    totalClusters = totalClusters,
                    isRunning = true,
                    warningMessage = warningMessage,
                ),
            )

            for ((index, group) in clusterGroups.withIndex()) {
                currentCoroutineContext().ensureActive()

                val mergedMetrics = mergeVelocityMetrics(group.members)
                val distinctSources = group.members.distinctBy { it.sourceId }
                val sourceNames = distinctSources
                    .map { it.sourceName.ifBlank { it.sourceId } }
                    .distinct()
                val sourceCount = distinctSources.size.coerceAtLeast(1)
                val trustWeights = distinctSources.map { sourceTrustById[it.sourceId] ?: 1.0 }
                val corroboratingUrls = group.members.map { it.canonicalUrl }.distinct()

                val classified = dev.signalengine.core.aiedge.DeterministicFallbackClassifier.classify(
                    clusterId = group.id,
                    title = group.representative.title,
                    snippet = group.representative.snippet400,
                    sources = sourceNames,
                    metrics = mergedMetrics,
                )

                val category = TechCategory.fromStringOrDefault(classified.category)
                if (request.scopedCategory != null && category != request.scopedCategory) {
                    continue
                }

                val signalType = SignalType.fromStringOrDefault(classified.signalType)
                val combinedTags = (classified.tags + group.members.flatMap { it.rawTags })
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(6)

                val cleanHeadline = classified.cleanHeadline
                    .trim()
                    .ifBlank { group.representative.title }
                val takeaway = classified.takeaway
                    .trim()
                    .ifBlank { group.representative.snippet400 }

                val scoreBreakdown = HybridSignalScorer.score(
                    sourceCount = sourceCount,
                    sourceTrustWeights = trustWeights,
                    metrics = mergedMetrics,
                    slmImpactScore = classified.slmImpactScore,
                    title = cleanHeadline,
                    snippet = takeaway,
                    tags = combinedTags,
                    watchlist = watchlist,
                )

                val existingSaved = repository.getClusterById(group.id)?.isSaved == true

                val cluster = StoryCluster(
                    id = group.id,
                    digestDate = digestDate,
                    primaryCategory = category,
                    signalType = signalType,
                    cleanHeadline = cleanHeadline,
                    takeaway = takeaway,
                    tags = combinedTags,
                    finalScore = scoreBreakdown.finalScore,
                    scoreBreakdown = scoreBreakdown,
                    sourceCount = sourceCount,
                    canonicalUrl = group.representative.canonicalUrl,
                    sourceNames = sourceNames,
                    corroboratingUrls = corroboratingUrls,
                    velocityMetrics = mergedMetrics,
                    publishedAtEpochMs = group.members.maxOf { it.publishedAtEpochMs },
                    isSaved = existingSaved,
                    embedding = group.embedding,
                )

                batchClusters += cluster
                for (member in group.members) {
                    batchLinks += group.id to member.id
                }

                if (batchClusters.size >= PERSIST_BATCH_SIZE) {
                    flushBatch()
                    onProgress(
                        PipelineProgress(
                            runId = runId,
                            stage = PipelineStage.SAVING,
                            triggerType = request.triggerType,
                            currentStep = index + 1,
                            totalSteps = totalClusters,
                            statusMessage = "Categorized $clustersPersisted/$totalClusters stories…",
                            itemsFetched = candidates.size,
                            clustersProcessed = clustersPersisted,
                            totalClusters = totalClusters,
                            isRunning = true,
                            warningMessage = warningMessage,
                        ),
                    )
                }
            }

            flushBatch()
            repository.pruneOlderThanDays(RETENTION_DAYS)

            val completedRecord = SyncRunRecord(
                id = runId,
                triggerType = request.triggerType,
                startedAtEpochMs = startedAtMs,
                durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L),
                itemsIngested = itemsIngested,
                clustersCreated = clustersPersisted,
                modelId = currentModelId,
                status = SyncStatus.COMPLETED,
            )
            repository.upsertSyncRun(completedRecord)
            onProgress(
                PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.COMPLETED,
                    triggerType = request.triggerType,
                    currentStep = totalClusters,
                    totalSteps = totalClusters,
                    statusMessage = "Updated $clustersPersisted stories from $itemsIngested items.",
                    itemsFetched = itemsIngested,
                    clustersProcessed = clustersPersisted,
                    totalClusters = totalClusters,
                    isRunning = false,
                    warningMessage = warningMessage,
                ),
            )
            return completedRecord
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                runCatching { flushBatch() }
                runCatching { lifecycleManager.releaseAll() }
                val cancelledRecord = SyncRunRecord(
                    id = runId,
                    triggerType = request.triggerType,
                    startedAtEpochMs = startedAtMs,
                    durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L),
                    itemsIngested = itemsIngested,
                    clustersCreated = clustersPersisted,
                    modelId = currentModelId,
                    status = SyncStatus.CANCELLED,
                    errorMessage = "Sync cancelled by user or system.",
                )
                runCatching { repository.upsertSyncRun(cancelledRecord) }
                onProgress(
                    PipelineProgress(
                        runId = runId,
                        stage = PipelineStage.CANCELLED,
                        triggerType = request.triggerType,
                        statusMessage = "Sync cancelled ($clustersPersisted clusters committed).",
                        itemsFetched = itemsIngested,
                        clustersProcessed = clustersPersisted,
                        isRunning = false,
                        warningMessage = warningMessage,
                    ),
                )
            }
            throw ce
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                runCatching { flushBatch() }
                runCatching { lifecycleManager.releaseAll() }
            }
            val failedRecord = SyncRunRecord(
                id = runId,
                triggerType = request.triggerType,
                startedAtEpochMs = startedAtMs,
                durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L),
                itemsIngested = itemsIngested,
                clustersCreated = clustersPersisted,
                modelId = currentModelId,
                status = SyncStatus.FAILED,
                errorMessage = t.message ?: t::class.simpleName ?: "Pipeline failed",
            )
            runCatching { repository.upsertSyncRun(failedRecord) }
            onProgress(
                PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.FAILED,
                    triggerType = request.triggerType,
                    statusMessage = "Sync failed: ${failedRecord.errorMessage}",
                    itemsFetched = itemsIngested,
                    clustersProcessed = clustersPersisted,
                    isRunning = false,
                    warningMessage = warningMessage,
                    errorMessage = failedRecord.errorMessage,
                ),
            )
            return failedRecord
        }
    }

    private fun selectTargetSources(
        allSources: List<SourceConfig>,
        request: FetchRequest,
    ): List<SourceConfig> {
        if (request.scopedSourceIds.isNotEmpty()) {
            val scopedSet = request.scopedSourceIds.toSet()
            return allSources.filter { it.id in scopedSet }
        }
        return allSources.filter { it.enabled }
    }

    private suspend fun fetchSourcesBounded(
        sources: List<SourceConfig>,
        nowMs: Long,
        onSourceCompleted: suspend (done: Int, total: Int, fetchedSoFar: Int) -> Unit,
    ): List<RawItem> {
        if (sources.isEmpty()) return emptyList()
        val semaphore = Semaphore(MAX_FETCH_CONCURRENCY)
        val total = sources.size
        var completedCount = 0
        var totalFetched = 0
        val progressLock = kotlinx.coroutines.sync.Mutex()

        return coroutineScope {
            sources.map { source ->
                async {
                    val fetchResult = semaphore.withPermit {
                        runCatching { feedClient.fetchSource(source, nowMs) }
                            .getOrNull()
                    }
                    if (fetchResult != null && !fetchResult.notModified && fetchResult.errorMessage == null) {
                        if (fetchResult.newEtag != source.etag || fetchResult.newLastModified != source.lastModified) {
                            runCatching {
                                repository.updateSourceCacheHeaders(
                                    sourceId = source.id,
                                    etag = fetchResult.newEtag,
                                    lastModified = fetchResult.newLastModified,
                                )
                            }
                        }
                    }
                    val items = fetchResult?.items.orEmpty()
                    val (doneNow, fetchedNow) = progressLock.withLock {
                        completedCount += 1
                        totalFetched += items.size
                        completedCount to totalFetched
                    }
                    onSourceCompleted(doneNow, total, fetchedNow)
                    items
                }
            }.awaitAll().flatten()
        }
    }

    private fun matchesNoiseBlocklist(item: RawItem, blocklistLower: List<String>): Boolean {
        if (blocklistLower.isEmpty()) return false
        val haystack = buildString {
            append(item.title).append(' ')
            append(item.snippet400).append(' ')
            if (item.rawTags.isNotEmpty()) append(item.rawTags.joinToString(" "))
        }.lowercase(Locale.ROOT)
        return blocklistLower.any { term -> haystack.contains(term) }
    }

    private fun mergeVelocityMetrics(members: List<RawItem>): VelocityMetrics {
        var githubStars = 0
        var githubStarDelta24h = 0
        var hnScore = 0
        var hnComments = 0
        var hfLikes = 0
        var hfDownloads = 0
        var maxCvss: Double? = null
        var isCisaKev = false
        val cveIds = LinkedHashSet<String>()
        var repoFullName: String? = null
        var primaryLanguage: String? = null
        var license: String? = null
        var latestReleaseTag: String? = null

        for (member in members) {
            val m = member.velocityMetrics
            if (m.githubStars > githubStars) githubStars = m.githubStars
            if (m.githubStarDelta24h > githubStarDelta24h) githubStarDelta24h = m.githubStarDelta24h
            if (m.hnScore > hnScore) hnScore = m.hnScore
            if (m.hnComments > hnComments) hnComments = m.hnComments
            if (m.hfLikes > hfLikes) hfLikes = m.hfLikes
            if (m.hfDownloads > hfDownloads) hfDownloads = m.hfDownloads
            val cvss = m.cvssScore
            val currentMax = maxCvss
            if (cvss != null && (currentMax == null || cvss > currentMax)) {
                maxCvss = cvss
            }
            if (m.isCisaKev) isCisaKev = true
            for (cve in m.cveIds) {
                val normalized = cve.trim().uppercase(Locale.ROOT)
                if (normalized.isNotEmpty()) cveIds.add(normalized)
            }
            if (repoFullName == null && !m.repoFullName.isNullOrBlank()) {
                repoFullName = m.repoFullName
            }
            if (primaryLanguage == null && !m.primaryLanguage.isNullOrBlank()) {
                primaryLanguage = m.primaryLanguage
            }
            if (license == null && !m.license.isNullOrBlank()) {
                license = m.license
            }
            if (latestReleaseTag == null && !m.latestReleaseTag.isNullOrBlank()) {
                latestReleaseTag = m.latestReleaseTag
            }
        }

        return VelocityMetrics(
            githubStars = githubStars,
            githubStarDelta24h = githubStarDelta24h,
            hnScore = hnScore,
            hnComments = hnComments,
            hfLikes = hfLikes,
            hfDownloads = hfDownloads,
            cvssScore = maxCvss,
            isCisaKev = isCisaKev,
            cveIds = cveIds.toList(),
            repoFullName = repoFullName,
            primaryLanguage = primaryLanguage,
            license = license,
            latestReleaseTag = latestReleaseTag,
        )
    }

    private fun buildMetadataPromptSummary(metrics: VelocityMetrics, sourceCount: Int): String {
        return buildList {
            add("sources=$sourceCount")
            metrics.repoFullName?.let { add("repo=$it") }
            metrics.primaryLanguage?.let { add("lang=$it") }
            metrics.latestReleaseTag?.let { add("release=$it") }
            if (metrics.githubStars > 0) add("stars=${metrics.githubStars}")
            if (metrics.githubStarDelta24h > 0) add("stars_24h=+${metrics.githubStarDelta24h}")
            if (metrics.hnScore > 0) add("hn_score=${metrics.hnScore}")
            if (metrics.hfLikes > 0) add("hf_likes=${metrics.hfLikes}")
            if (metrics.isCisaKev) add("CISA_KEV=true")
            metrics.cvssScore?.let { add("cvss=$it") }
            if (metrics.cveIds.isNotEmpty()) add("cves=${metrics.cveIds.joinToString(",")}")
        }.joinToString("; ")
    }

    private companion object {
        const val MILLIS_24H = 86_400_000L
        const val MAX_CANDIDATES = 220
        const val MAX_FETCH_CONCURRENCY = 8
        const val PERSIST_BATCH_SIZE = 20
        const val DEFAULT_SIMILARITY_THRESHOLD = 0.82
        const val THERMAL_COOLDOWN_WAIT_MS = 15_000L
        const val RETENTION_DAYS = 30
    }
}
