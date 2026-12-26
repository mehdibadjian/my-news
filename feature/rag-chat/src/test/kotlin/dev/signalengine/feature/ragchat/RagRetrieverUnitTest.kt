package dev.signalengine.feature.ragchat

import dev.signalengine.core.model.ScoreBreakdown
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RagRetrieverUnitTest {

    private fun testCluster(
        id: String,
        headline: String,
        finalScore: Double = 50.0,
        publishedAtEpochMs: Long = 1_700_000_000_000L,
    ): StoryCluster = StoryCluster(
        id = id,
        digestDate = "2026-12-26",
        primaryCategory = TechCategory.SECURITY_CVE,
        signalType = SignalType.CRITICAL_CVE,
        cleanHeadline = headline,
        takeaway = "Summary for $headline",
        tags = listOf("security", "linux"),
        finalScore = finalScore,
        scoreBreakdown = ScoreBreakdown(finalScore = finalScore),
        sourceCount = 2,
        canonicalUrl = "https://example.com/$id",
        sourceNames = listOf("NVD", "GitHub Advisory"),
        publishedAtEpochMs = publishedAtEpochMs,
    )

    @Test
    fun `fuseHybridScores prioritizes clusters matching FTS5, BM25, and vector similarity`() {
        val strongMatch = testCluster(
            id = "cve-strong",
            headline = "Critical Linux kernel eBPF privilege escalation CVE-2026-1001",
            finalScore = 70.0,
        )
        val lexicalOnly = testCluster(
            id = "lexical-only",
            headline = "Linux distribution kernel update notes",
            finalScore = 85.0,
        )
        val vectorOnly = testCluster(
            id = "vector-only",
            headline = "Container runtime sandboxing hardening guide",
            finalScore = 90.0,
        )
        val unrelated = testCluster(
            id = "unrelated",
            headline = "Frontend CSS layout workshop",
            finalScore = 95.0,
        )

        val fused = LocalDigestRetriever.fuseHybridScores(
            ftsIds = setOf("cve-strong"),
            bm25Scores = mapOf(
                "cve-strong" to 6.4,
                "lexical-only" to 3.2,
            ),
            vectorScores = mapOf(
                "cve-strong" to 0.91,
                "lexical-only" to 0.25,
                "vector-only" to 0.78,
                "unrelated" to 0.0,
            ),
            allClusters = listOf(unrelated, vectorOnly, lexicalOnly, strongMatch),
            topK = 3,
        )

        assertEquals(3, fused.size)
        assertEquals("cve-strong", fused[0].cluster.id)
        assertTrue(fused[0].relevanceScore > fused[1].relevanceScore)
        assertTrue(fused.none { it.cluster.id == "unrelated" })
    }

    @Test
    fun `fuseHybridScores respects topK and deduplicates cluster ids`() {
        val c1 = testCluster(id = "c1", headline = "Rust async compiler release")
        val c2 = testCluster(id = "c2", headline = "Kotlin multiplatform 2.4 benchmark")
        val c3 = testCluster(id = "c3", headline = "SQLite FTS5 indexing optimization")

        val fused = LocalDigestRetriever.fuseHybridScores(
            ftsIds = setOf("c1", "c2", "c3"),
            bm25Scores = mapOf("c1" to 4.0, "c2" to 2.0, "c3" to 1.0),
            vectorScores = mapOf("c1" to 0.8, "c2" to 0.6, "c3" to 0.4),
            allClusters = listOf(c1, c1, c2, c3),
            topK = 2,
        )

        assertEquals(2, fused.size)
        assertEquals(listOf("c1", "c2"), fused.map { it.cluster.id })
    }

    @Test
    fun `fuseHybridScores returns empty list when no signals match or topK is zero`() {
        val c1 = testCluster(id = "c1", headline = "Unmatched item")

        val noSignals = LocalDigestRetriever.fuseHybridScores(
            ftsIds = emptySet(),
            bm25Scores = emptyMap(),
            vectorScores = emptyMap(),
            allClusters = listOf(c1),
            topK = 5,
        )
        assertTrue(noSignals.isEmpty())

        val zeroTopK = LocalDigestRetriever.fuseHybridScores(
            ftsIds = setOf("c1"),
            bm25Scores = mapOf("c1" to 5.0),
            vectorScores = mapOf("c1" to 0.9),
            allClusters = listOf(c1),
            topK = 0,
        )
        assertTrue(zeroTopK.isEmpty())
    }
}
