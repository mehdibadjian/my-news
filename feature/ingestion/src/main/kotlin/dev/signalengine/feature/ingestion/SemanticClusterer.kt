package dev.signalengine.feature.ingestion

import dev.signalengine.core.aiedge.ZeroRamLexicalEmbedder
import dev.signalengine.core.model.RawItem
import dev.signalengine.core.network.UrlCanonicalizer
import java.util.Locale
import kotlin.math.sqrt

data class RawClusterGroup(
    val id: String,
    val representative: RawItem,
    val members: List<RawItem>,
    val embedding: List<Float>,
)

object SemanticClusterer {

    fun clusterItems(
        items: List<RawItem>,
        embeddingsByItemId: Map<String, List<Float>>,
        digestDate: String,
        similarityThreshold: Double = 0.82,
    ): List<RawClusterGroup> {
        if (items.isEmpty()) return emptyList()

        val n = items.size
        val uf = UnionFind(n)

        // Rule 1: Matching canonicalUrlHash
        val byUrlHash = HashMap<String, Int>(n)
        // Rule 2: Matching non-null velocityMetrics.repoFullName (case-insensitive)
        val byRepo = HashMap<String, Int>(n)
        // Rule 3: Overlapping velocityMetrics.cveIds
        val byCve = HashMap<String, Int>()

        for (i in 0 until n) {
            val item = items[i]

            val urlHash = item.canonicalUrlHash.trim()
            if (urlHash.isNotEmpty()) {
                val first = byUrlHash.putIfAbsent(urlHash, i)
                if (first != null) uf.union(first, i)
            }

            val repo = item.velocityMetrics.repoFullName
                ?.trim()
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotEmpty() }
            if (repo != null) {
                val first = byRepo.putIfAbsent(repo, i)
                if (first != null) uf.union(first, i)
            }

            for (rawCve in item.velocityMetrics.cveIds) {
                val cve = rawCve.trim().uppercase(Locale.ROOT)
                if (cve.isNotEmpty()) {
                    val first = byCve.putIfAbsent(cve, i)
                    if (first != null) uf.union(first, i)
                }
            }
        }

        // Rule 4: Cosine similarity of embeddings >= similarityThreshold
        val itemEmbeddings = Array(n) { idx ->
            embeddingsByItemId[items[idx].id].orEmpty()
        }
        for (i in 0 until n) {
            val embA = itemEmbeddings[i]
            if (embA.isEmpty()) continue
            for (j in i + 1 until n) {
                if (uf.find(i) == uf.find(j)) continue
                val embB = itemEmbeddings[j]
                if (embB.isEmpty()) continue
                val similarity = ZeroRamLexicalEmbedder.cosineSimilarity(embA, embB)
                if (similarity >= similarityThreshold) {
                    uf.union(i, j)
                }
            }
        }

        // Group indices by connected component root
        val components = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            val root = uf.find(i)
            components.getOrPut(root) { ArrayList() }.add(i)
        }

        val groups = ArrayList<RawClusterGroup>(components.size)
        for (memberIndices in components.values) {
            val distinctMembers = memberIndices
                .map { items[it] }
                .distinctBy { it.id }

            // Sort candidates to pick representative: highest-velocity first, then earliest publishedAtEpochMs.
            val sorted = distinctMembers.sortedWith(
                compareByDescending<RawItem> { itemVelocityRank(it) }
                    .thenBy { it.publishedAtEpochMs }
                    .thenBy { it.id },
            )
            val representative = sorted.first()
            val orderedMembers = buildList {
                add(representative)
                sorted.drop(1)
                    .sortedBy { it.publishedAtEpochMs }
                    .forEach { add(it) }
            }

            val clusterId = computeStableClusterId(digestDate, orderedMembers)
            val centroid = computeCentroidEmbedding(orderedMembers, embeddingsByItemId)

            groups += RawClusterGroup(
                id = clusterId,
                representative = representative,
                members = orderedMembers,
                embedding = centroid,
            )
        }

        return groups.sortedByDescending { itemVelocityRank(it.representative) }
    }

    internal fun itemVelocityRank(item: RawItem): Double {
        val m = item.velocityMetrics
        val kevBoost = if (m.isCisaKev) 10_000.0 else 0.0
        val cvssBoost = (m.cvssScore ?: 0.0) * 100.0
        return kevBoost +
            cvssBoost +
            m.githubStarDelta24h * 3.0 +
            m.hnScore * 2.0 +
            m.hfLikes * 2.0 +
            m.githubStars * 0.05 +
            m.hnComments * 0.25
    }

    private fun computeStableClusterId(
        digestDate: String,
        members: List<RawItem>,
    ): String {
        val repoAnchor = members
            .mapNotNull { it.velocityMetrics.repoFullName?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty) }
            .minOrNull()
        val cveAnchor = members
            .flatMap { it.velocityMetrics.cveIds }
            .mapNotNull { it.trim().uppercase(Locale.ROOT).takeIf(String::isNotEmpty) }
            .minOrNull()
        val urlAnchor = members
            .mapNotNull { it.canonicalUrlHash.trim().takeIf(String::isNotEmpty) }
            .minOrNull()
            ?: members.first().id

        val anchor = when {
            repoAnchor != null -> "repo:$repoAnchor"
            cveAnchor != null -> "cve:$cveAnchor"
            else -> "url:$urlAnchor"
        }
        return UrlCanonicalizer.sha256("$digestDate|$anchor")
    }

    private fun computeCentroidEmbedding(
        members: List<RawItem>,
        embeddingsByItemId: Map<String, List<Float>>,
    ): List<Float> {
        val vectors = members.mapNotNull { item ->
            embeddingsByItemId[item.id]?.takeIf { it.isNotEmpty() }
        }
        if (vectors.isEmpty()) return emptyList()
        if (vectors.size == 1) return vectors.first()

        val dim = vectors.first().size
        val compatible = vectors.filter { it.size == dim }
        if (compatible.isEmpty()) return vectors.first()

        val sum = FloatArray(dim)
        for (vec in compatible) {
            for (i in 0 until dim) {
                sum[i] += vec[i]
            }
        }
        var normSq = 0.0
        for (v in sum) {
            normSq += v * v
        }
        val norm = sqrt(normSq).toFloat()
        if (norm <= 1e-8f) return compatible.first()
        return List(dim) { i -> sum[i] / norm }
    }

    private class UnionFind(size: Int) {
        private val parent = IntArray(size) { it }
        private val rank = IntArray(size)

        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) {
                root = parent[root]
            }
            var curr = x
            while (curr != root) {
                val next = parent[curr]
                parent[curr] = root
                curr = next
            }
            return root
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return
            when {
                rank[ra] < rank[rb] -> parent[ra] = rb
                rank[ra] > rank[rb] -> parent[rb] = ra
                else -> {
                    parent[rb] = ra
                    rank[ra]++
                }
            }
        }
    }
}
