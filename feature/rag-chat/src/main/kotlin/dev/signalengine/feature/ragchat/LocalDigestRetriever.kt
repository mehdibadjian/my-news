package dev.signalengine.feature.ragchat

import dev.signalengine.core.aiedge.Bm25Scorer
import dev.signalengine.core.aiedge.HybridEmbeddingEngine
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.StoryCluster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ScoredCluster(
    val cluster: StoryCluster,
    val relevanceScore: Double,
)

class LocalDigestRetriever(
    private val repository: SignalRepository,
    private val embeddingEngine: HybridEmbeddingEngine,
) {
    suspend fun retrieveRelevant(
        query: String,
        topK: Int = 5,
    ): List<ScoredCluster> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty() || topK <= 0) {
            return@withContext emptyList()
        }

        val thirtyDaysAgoMs = System.currentTimeMillis() - THIRTY_DAYS_MS
        val ftsCandidates = repository.searchFts5(trimmedQuery, FTS_CANDIDATE_LIMIT)
        val recentPool = repository.getClustersSince(thirtyDaysAgoMs)

        val mergedById = LinkedHashMap<String, StoryCluster>(ftsCandidates.size + recentPool.size)
        for (cluster in ftsCandidates) {
            mergedById[cluster.id] = cluster
        }
        for (cluster in recentPool) {
            mergedById.putIfAbsent(cluster.id, cluster)
        }

        val allClusters = mergedById.values.toList()
        if (allClusters.isEmpty()) {
            return@withContext emptyList()
        }

        val ftsIds = ftsCandidates.map { it.id }.toSet()

        val documents = allClusters.map { cluster ->
            cluster.id to buildSearchableDocument(cluster)
        }
        val bm25Scores = Bm25Scorer.rankDocuments(
            query = trimmedQuery,
            documents = documents,
            topK = allClusters.size,
        ).toMap()

        val queryEmbedding = embeddingEngine.embed(trimmedQuery)
        val vectorScores = HashMap<String, Double>(allClusters.size)
        if (queryEmbedding.isNotEmpty()) {
            for (cluster in allClusters) {
                val clusterVector = if (
                    cluster.embedding.isNotEmpty() &&
                    cluster.embedding.size == queryEmbedding.size
                ) {
                    cluster.embedding
                } else {
                    embeddingEngine.embed("${cluster.cleanHeadline} ${cluster.takeaway}")
                }
                val similarity = embeddingEngine.cosineSimilarity(queryEmbedding, clusterVector)
                vectorScores[cluster.id] = similarity
            }
        }

        fuseHybridScores(
            ftsIds = ftsIds,
            bm25Scores = bm25Scores,
            vectorScores = vectorScores,
            allClusters = allClusters,
            topK = topK,
        )
    }

    private fun buildSearchableDocument(cluster: StoryCluster): String = buildString {
        append(cluster.cleanHeadline)
        if (cluster.takeaway.isNotBlank()) {
            append(' ')
            append(cluster.takeaway)
        }
        if (cluster.tags.isNotEmpty()) {
            append(' ')
            append(cluster.tags.joinToString(" "))
        }
        if (cluster.sourceNames.isNotEmpty()) {
            append(' ')
            append(cluster.sourceNames.joinToString(" "))
        }
    }

    companion object {
        private const val THIRTY_DAYS_MS = 30L * 86_400_000L
        private const val FTS_CANDIDATE_LIMIT = 30

        private const val WEIGHT_BM25 = 0.35
        private const val WEIGHT_VECTOR = 0.35
        private const val WEIGHT_FTS5 = 0.25
        private const val WEIGHT_IMPACT = 0.05

        fun fuseHybridScores(
            ftsIds: Set<String>,
            bm25Scores: Map<String, Double>,
            vectorScores: Map<String, Double>,
            allClusters: List<StoryCluster>,
            topK: Int,
        ): List<ScoredCluster> {
            if (allClusters.isEmpty() || topK <= 0) {
                return emptyList()
            }

            val maxBm25 = bm25Scores.values
                .filter { it.isFinite() && it > 0.0 }
                .maxOrNull() ?: 0.0

            val uniqueClusters = LinkedHashMap<String, StoryCluster>(allClusters.size)
            for (cluster in allClusters) {
                uniqueClusters.putIfAbsent(cluster.id, cluster)
            }

            val scored = ArrayList<ScoredCluster>(uniqueClusters.size)
            for (cluster in uniqueClusters.values) {
                val rawBm25 = (bm25Scores[cluster.id] ?: 0.0).let {
                    if (it.isFinite() && it > 0.0) it else 0.0
                }
                val normalizedBm25 = if (maxBm25 > 0.0) (rawBm25 / maxBm25).coerceIn(0.0, 1.0) else 0.0

                val rawVector = vectorScores[cluster.id] ?: 0.0
                val normalizedVector = if (rawVector.isFinite()) rawVector.coerceIn(0.0, 1.0) else 0.0

                val ftsSignal = if (cluster.id in ftsIds) 1.0 else 0.0

                if (normalizedBm25 <= 0.0 && normalizedVector <= 0.0 && ftsSignal <= 0.0) {
                    continue
                }

                val normalizedImpact = (cluster.finalScore / 100.0).let {
                    if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.0
                }

                val relevanceScore =
                    (WEIGHT_BM25 * normalizedBm25) +
                        (WEIGHT_VECTOR * normalizedVector) +
                        (WEIGHT_FTS5 * ftsSignal) +
                        (WEIGHT_IMPACT * normalizedImpact)

                scored.add(ScoredCluster(cluster = cluster, relevanceScore = relevanceScore))
            }

            return scored
                .sortedWith(
                    compareByDescending<ScoredCluster> { it.relevanceScore }
                        .thenByDescending { it.cluster.finalScore }
                        .thenByDescending { it.cluster.publishedAtEpochMs },
                )
                .take(topK)
        }
    }
}
