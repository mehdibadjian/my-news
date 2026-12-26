package dev.signalengine.core.aiedge

import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEdgeUnitTest {

    @Test
    fun `structuredJsonValidator parses valid JSON and normalizes fields`() {
        val raw = """
            {
              "cluster_id": "c-101",
              "category": "AI_EDGE",
              "signal_type": "BENCHMARK",
              "slm_impact_score": 14,
              "tags": ["LiteRT", "Gemma", "NPU", "litert", "quantization", "android", "extra"],
              "clean_headline": "Gemma 3 1B achieves 45 tokens per second on mobile NPU with int4",
              "takeaway": "On-device int4 quantization enables fast inference within 1.1 GB RAM while keeping JSON adherence high."
            }
        """.trimIndent()

        val parsed = StructuredJsonValidator.parseOrNull(raw, fallbackClusterId = "fallback")
        assertNotNull(parsed)
        parsed!!
        assertEquals("c-101", parsed.clusterId)
        assertEquals(TechCategory.AI_EDGE.name, parsed.category)
        assertEquals(SignalType.BENCHMARK.name, parsed.signalType)
        assertEquals(10, parsed.slmImpactScore)
        assertEquals(listOf("litert", "gemma", "npu", "quantization", "android"), parsed.tags)
        assertTrue(parsed.cleanHeadline.split(Regex("\\s+")).size <= 14)
        assertTrue(parsed.takeaway.split(Regex("\\s+")).size <= 28)
    }

    @Test
    fun `structuredJsonValidator extracts markdown-fenced JSON surrounded by prose`() {
        val raw = """
            Here is the classification result:
            ```json
            {
              "cluster_id": "",
              "category": "security_cve",
              "signal_type": "critical_cve",
              "slm_impact_score": 0,
              "tags": ["CVE", "OpenSSL"],
              "clean_headline": "Critical OpenSSL buffer overflow patched in 3.4.1",
              "takeaway": "Upgrade OpenSSL immediately to mitigate unauthenticated remote memory corruption."
            }
            ```
            Let me know if you need more details.
        """.trimIndent()

        val parsed = StructuredJsonValidator.parseOrNull(raw, fallbackClusterId = "c-fallback")
        assertNotNull(parsed)
        parsed!!
        assertEquals("c-fallback", parsed.clusterId)
        assertEquals(TechCategory.SECURITY_CVE.name, parsed.category)
        assertEquals(SignalType.CRITICAL_CVE.name, parsed.signalType)
        assertEquals(1, parsed.slmImpactScore)
        assertEquals(listOf("cve", "openssl"), parsed.tags)
    }

    @Test
    fun `structuredJsonValidator returns null on invalid JSON`() {
        assertNull(StructuredJsonValidator.parseOrNull("not json at all", "c-1"))
        assertNull(StructuredJsonValidator.parseOrNull("{ \"broken\": ", "c-2"))
        assertNull(StructuredJsonValidator.parseOrNull("{ \"cluster_id\": \"c-3\" }", "c-3"))
    }

    @Test
    fun `deterministicFallbackClassifier detects CVE as SECURITY_CVE and CRITICAL_CVE`() {
        val result = DeterministicFallbackClassifier.classify(
            clusterId = "cve-1",
            title = "CVE-2026-9911: Unauthenticated RCE Vulnerability in GitLab Runner",
            snippet = "CISA added CVE-2026-9911 with CVSS 9.8 to the Known Exploited Vulnerabilities catalog.",
            sources = listOf("CISA KEV", "NVD"),
            metrics = VelocityMetrics(
                cvssScore = 9.8,
                isCisaKev = true,
                cveIds = listOf("CVE-2026-9911"),
            ),
        )

        assertEquals(TechCategory.SECURITY_CVE.name, result.category)
        assertEquals(SignalType.CRITICAL_CVE.name, result.signalType)
        assertTrue(result.slmImpactScore >= 9)
        assertTrue(result.tags.contains("cve"))
    }

    @Test
    fun `deterministicFallbackClassifier detects GitHub release as OSS_RELEASES and MAJOR_RELEASE`() {
        val result = DeterministicFallbackClassifier.classify(
            clusterId = "rel-1",
            title = "Show HN: Zed v1.0.0 Open-Source Release on GitHub",
            snippet = "Zed editor v1.0.0 open-source release brings collaborative editing and extension APIs.",
            sources = listOf("GitHub Releases", "Hacker News"),
            metrics = VelocityMetrics(
                githubStars = 52_000,
                githubStarDelta24h = 620,
                latestReleaseTag = "v1.0.0",
            ),
        )

        assertEquals(TechCategory.OSS_RELEASES.name, result.category)
        assertEquals(SignalType.MAJOR_RELEASE.name, result.signalType)
        assertTrue(result.slmImpactScore >= 8)
    }

    @Test
    fun `deterministicFallbackClassifier detects LLM paper as AI_EDGE and RESEARCH`() {
        val result = DeterministicFallbackClassifier.classify(
            clusterId = "paper-1",
            title = "[PDF] arXiv Paper: Int4 Quantization for Gemma Transformer Inference",
            snippet = "Researchers present a new pre-print technical report evaluating int4 LLM quantization and RAG embeddings.",
            sources = listOf("arXiv", "Hugging Face"),
            metrics = VelocityMetrics(hfLikes = 210),
        )

        assertEquals(TechCategory.AI_EDGE.name, result.category)
        assertEquals(SignalType.RESEARCH.name, result.signalType)
        assertTrue(result.tags.any { it == "llm" || it == "gemma" || it == "int4" })
    }

    @Test
    fun `zeroRamLexicalEmbedder produces higher cosine similarity for related tech texts`() = runTest {
        val embedder = ZeroRamLexicalEmbedder(dimensions = 256)

        val v1 = embedder.embed("Rust compiler LLVM WebAssembly cargo crate optimization")
        val v2 = embedder.embed("Cargo workspace LLVM WebAssembly Rust compiler performance")
        val v3 = embedder.embed("Kubernetes eBPF Linux kernel networking ingress controller")

        assertEquals(256, v1.size)
        val selfSim = ZeroRamLexicalEmbedder.cosineSimilarity(v1, v1)
        val relatedSim = ZeroRamLexicalEmbedder.cosineSimilarity(v1, v2)
        val unrelatedSim = ZeroRamLexicalEmbedder.cosineSimilarity(v1, v3)

        assertTrue("Self similarity expected ~1.0, got $selfSim", selfSim > 0.99)
        assertTrue(
            "Related similarity ($relatedSim) should exceed unrelated ($unrelatedSim)",
            relatedSim > unrelatedSim + 0.35,
        )
    }

    @Test
    fun `bm25Scorer ranks most relevant document first and honors topK`() {
        val docs = listOf(
            "doc-k8s" to "Kubernetes pod scheduling and container runtime Linux cgroups",
            "doc-litert" to "LiteRT-LM on-device Gemma 3 int4 quantization NPU inference",
            "doc-pg" to "PostgreSQL vacuum indexing B-tree performance tuning",
            "doc-gemma" to "Gemma embedding model for local RAG retrieval",
        )

        val ranked = Bm25Scorer.rankDocuments(
            query = "Gemma int4 LiteRT-LM inference",
            documents = docs,
            topK = 2,
        )

        assertEquals(2, ranked.size)
        assertEquals("doc-litert", ranked[0].first)
        assertEquals("doc-gemma", ranked[1].first)
        assertTrue(ranked[0].second > ranked[1].second)
    }
}
