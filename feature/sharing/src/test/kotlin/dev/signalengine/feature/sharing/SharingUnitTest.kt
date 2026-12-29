package dev.signalengine.feature.sharing

import dev.signalengine.core.model.ScoreBreakdown
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharingUnitTest {

    private fun sampleCluster(
        id: String,
        category: TechCategory,
        signalType: SignalType,
        headline: String,
        takeaway: String,
        score: Double,
        tags: List<String> = listOf("kotlin", "oss"),
        repoFullName: String? = null,
        url: String = "https://example.com/$id",
    ) = StoryCluster(
        id = id,
        digestDate = "2026-12-26",
        primaryCategory = category,
        signalType = signalType,
        cleanHeadline = headline,
        takeaway = takeaway,
        tags = tags,
        finalScore = score,
        scoreBreakdown = ScoreBreakdown(finalScore = score),
        sourceCount = 3,
        canonicalUrl = url,
        sourceNames = listOf("GitHub Releases", "Hacker News", "Lobsters"),
        velocityMetrics = VelocityMetrics(repoFullName = repoFullName),
        publishedAtEpochMs = 1_766_750_000_000L,
    )

    private val sampleClusters = listOf(
        sampleCluster(
            id = "c1",
            category = TechCategory.AI_EDGE,
            signalType = SignalType.BENCHMARK,
            headline = "LiteRT-LM 0.20 cuts 1B NPU latency by 38%",
            takeaway = "New quantized KV-cache kernel reduces memory pressure on mobile SoCs.",
            score = 94.2,
            tags = listOf("litert", "edge-ai"),
            repoFullName = "google-ai-edge/LiteRT-LM",
            url = "https://github.com/google-ai-edge/LiteRT-LM/releases/tag/v0.20.1",
        ),
        sampleCluster(
            id = "c2",
            category = TechCategory.SECURITY_CVE,
            signalType = SignalType.CRITICAL_CVE,
            headline = "Critical RCE patched in OpenSSL 3.4 TLS parser",
            takeaway = "Upgrade immediately; actively scanned in public perimeter endpoints.",
            score = 97.5,
            tags = listOf("security", "cve"),
            url = "https://openssl.org/news/secadv/20261226.txt",
        ),
        sampleCluster(
            id = "c3",
            category = TechCategory.AI_EDGE,
            signalType = SignalType.NEW_REPO,
            headline = "LocalRagBench: reproducible on-device retrieval suite",
            takeaway = "Provides deterministic recall@5 benchmarks for 384d embeddings.",
            score = 81.0,
            tags = listOf("rag", "embeddings"),
            repoFullName = "signalengine/local-rag-bench",
            url = "https://github.com/signalengine/local-rag-bench",
        ),
        sampleCluster(
            id = "c4",
            category = TechCategory.LANG_FRAMEWORKS,
            signalType = SignalType.MAJOR_RELEASE,
            headline = "Kotlin 2.4.0 ships faster K2 incremental compilation",
            takeaway = "Cuts multi-module Android library build times by up to 22%.",
            score = 89.4,
            tags = listOf("kotlin", "compiler"),
            url = "https://kotlinlang.org/docs/whatsnew24.html",
        ),
    )

    @Test
    fun formatMarkdown_includesYamlFrontmatterAndCategoryHeadings() {
        val md = DigestExportEngine.formatMarkdown(
            clusters = sampleClusters,
            digestDate = "2026-12-26",
            modelId = "gemma-3-1b-it",
        )

        assertTrue(md.startsWith("---\n"))
        assertTrue(md.contains("date: 2026-12-26"))
        assertTrue(md.contains("window: 24h"))
        assertTrue(md.contains("model: gemma-3-1b-it"))
        assertTrue(md.contains("item_count: 4"))
        assertTrue(md.contains("\n---\n"))

        assertTrue(md.contains("## ${TechCategory.AI_EDGE.displayName}"))
        assertTrue(md.contains("## ${TechCategory.LANG_FRAMEWORKS.displayName}"))
        assertTrue(md.contains("## ${TechCategory.SECURITY_CVE.displayName}"))

        assertTrue(md.contains("### [LiteRT-LM 0.20 cuts 1B NPU latency by 38%](https://github.com/google-ai-edge/LiteRT-LM/releases/tag/v0.20.1)"))
        assertTrue(md.contains("[google-ai-edge/LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM)"))
        assertTrue(md.contains("> New quantized KV-cache kernel reduces memory pressure on mobile SoCs."))
        assertTrue(md.contains("#litert #edge-ai"))
    }

    @Test
    fun formatMessaging_groupsByCategoryAndFormatsHeadlinesAndBadges() {
        val message = DigestExportEngine.formatMessaging(
            clusters = sampleClusters,
            title = "24h Tech & OSS Signal",
        )

        assertTrue(message.startsWith("*24h Tech & OSS Signal*"))
        assertTrue(message.contains("*[${TechCategory.AI_EDGE.displayName}]*"))
        assertTrue(message.contains("*[${TechCategory.SECURITY_CVE.displayName}]*"))
        assertTrue(message.contains("*LiteRT-LM 0.20 cuts 1B NPU latency by 38%*"))
        assertTrue(message.contains("[Benchmark] • Score 94.2"))
        assertTrue(message.contains("https://github.com/google-ai-edge/LiteRT-LM/releases/tag/v0.20.1"))

        val aiFirstIdx = message.indexOf("LiteRT-LM 0.20")
        val aiSecondIdx = message.indexOf("LocalRagBench")
        assertTrue(aiFirstIdx in 0 until aiSecondIdx)
    }

    @Test
    fun formatSingleStoryMessaging_containsHeadlineBadgeTakeawayAndUrl() {
        val single = DigestExportEngine.formatSingleStoryMessaging(sampleClusters.first())

        assertTrue(single.contains("*LiteRT-LM 0.20 cuts 1B NPU latency by 38%*"))
        assertTrue(single.contains("${TechCategory.AI_EDGE.shortLabel} • [Benchmark] • Score 94.2"))
        assertTrue(single.contains("New quantized KV-cache kernel reduces memory pressure on mobile SoCs."))
        assertTrue(single.contains("Repo: https://github.com/google-ai-edge/LiteRT-LM"))
        assertTrue(single.contains("#litert #edge-ai"))
        assertTrue(single.contains("https://github.com/google-ai-edge/LiteRT-LM/releases/tag/v0.20.1"))
    }

    @Test
    fun formatJson_roundTripsDigestJsonSnapshot() {
        val jsonText = DigestExportEngine.formatJson(
            clusters = sampleClusters,
            digestDate = "2026-12-26",
            modelId = "gemma-3-1b-it",
        )

        assertTrue(jsonText.contains("\"window\": \"24h\""))
        assertTrue(jsonText.contains("\n"))

        val decoded = Json.decodeFromString<DigestJsonSnapshot>(jsonText)
        assertEquals("2026-12-26", decoded.digestDate)
        assertEquals("24h", decoded.window)
        assertEquals("gemma-3-1b-it", decoded.modelId)
        assertEquals(4, decoded.itemCount)
        assertEquals(sampleClusters, decoded.clusters)
    }

    @Test
    fun filterScope_filtersByCategoryAndTopNOrderedByScore() {
        val top2 = DigestExportEngine.filterScope(sampleClusters, topN = 2)
        assertEquals(listOf("c2", "c1"), top2.map { it.id })

        val aiOnly = DigestExportEngine.filterScope(
            allClusters = sampleClusters,
            category = TechCategory.AI_EDGE,
            topN = 1,
        )
        assertEquals(listOf("c1"), aiOnly.map { it.id })

        val allAi = DigestExportEngine.filterScope(
            allClusters = sampleClusters,
            category = TechCategory.AI_EDGE,
        )
        assertEquals(listOf("c1", "c3"), allAi.map { it.id })

        val emptyTop0 = DigestExportEngine.filterScope(sampleClusters, topN = 0)
        assertTrue(emptyTop0.isEmpty())
        assertFalse(DigestExportEngine.formatMessaging(emptyTop0).isBlank())
    }
}
