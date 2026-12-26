package dev.signalengine.feature.digest

import dev.signalengine.core.aiedge.ZeroRamLexicalEmbedder
import dev.signalengine.core.model.ScoreBreakdown
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveSearchRankerTest {

    private val embedder = ZeroRamLexicalEmbedder(dimensions = 256)

    @Test
    fun `mergeAndRank without semantic boost preserves FTS5 ordering`() {
        val c1 = sampleCluster("1", "Rust async runtime tokio 2.0", finalScore = 80.0)
        val c2 = sampleCluster("2", "Go compiler escape analysis", finalScore = 95.0)

        val result = ArchiveSearchRanker.mergeAndRank(
            ftsHits = listOf(c1, c2),
            candidateEmbeddings = emptyList(),
            queryEmbedding = emptyList(),
            useSemanticBoost = false,
            cosineSimilarity = ZeroRamLexicalEmbedder::cosineSimilarity,
        )

        assertEquals(listOf("1", "2"), result.map { it.id })
    }

    @Test
    fun `mergeAndRank with semantic boost surfaces semantically similar candidate not in FTS5`() {
        val ftsHit = sampleCluster(
            id = "fts",
            headline = "SQLite FTS5 indexing performance",
            takeaway = "Benchmarking full text search on mobile",
            finalScore = 76.0,
        )
        val semanticMatch = sampleCluster(
            id = "sem",
            headline = "LiteRT-LM quantization on Android NPU",
            takeaway = "Running Gemma 1B locally with zero cloud calls",
            tags = listOf("litert", "gemma", "npu", "android"),
            finalScore = 91.0,
        )
        val unrelated = sampleCluster(
            id = "other",
            headline = "CSS grid subgrid layout patterns",
            takeaway = "Frontend browser styling tips",
            finalScore = 88.0,
        )

        val queryVec = embedder.embedSync("Gemma Android NPU LiteRT local inference")
        val candidates = listOf(ftsHit, semanticMatch, unrelated).map { cluster ->
            cluster to embedder.embedSync("${cluster.cleanHeadline} ${cluster.takeaway} ${cluster.tags.joinToString(" ")}")
        }

        val ranked = ArchiveSearchRanker.mergeAndRank(
            ftsHits = listOf(ftsHit),
            candidateEmbeddings = candidates,
            queryEmbedding = queryVec,
            useSemanticBoost = true,
            cosineSimilarity = ZeroRamLexicalEmbedder::cosineSimilarity,
        )

        assertTrue(ranked.any { it.id == "sem" })
        assertTrue(ranked.any { it.id == "fts" })
        assertTrue(ranked.none { it.id == "other" })
    }

    @Test
    fun `formatCompactStars formats thousands and millions concisely`() {
        assertEquals("850", formatCompactStars(850))
        assertEquals("4.2k", formatCompactStars(4210))
        assertEquals("1.5m", formatCompactStars(1_500_000))
    }

    private fun sampleCluster(
        id: String,
        headline: String,
        takeaway: String = "Technical takeaway",
        tags: List<String> = emptyList(),
        finalScore: Double = 80.0,
    ): StoryCluster = StoryCluster(
        id = id,
        digestDate = "2026-12-26",
        primaryCategory = TechCategory.AI_EDGE,
        signalType = SignalType.DEEP_DIVE,
        cleanHeadline = headline,
        takeaway = takeaway,
        tags = tags,
        finalScore = finalScore,
        scoreBreakdown = ScoreBreakdown(finalScore = finalScore),
        sourceCount = 2,
        canonicalUrl = "https://example.com/$id",
    )
}
