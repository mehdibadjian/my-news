package dev.signalengine.feature.ingestion

import dev.signalengine.core.aiedge.ZeroRamLexicalEmbedder
import dev.signalengine.core.model.RawItem
import dev.signalengine.core.model.VelocityMetrics
import dev.signalengine.core.model.WatchlistEntry
import dev.signalengine.core.model.WatchlistType
import dev.signalengine.core.network.UrlCanonicalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IngestionUnitTest {

    @Test
    fun crossPostedGitHubRepoAcrossFourSourcesMergesIntoSingleCluster() {
        val now = 1_760_000_000_000L
        val digestDate = "2026-12-26"
        val repo = "signalengine/lite-inference"
        val repoUrl = UrlCanonicalizer.canonicalize("https://github.com/$repo")
        val repoUrlHash = UrlCanonicalizer.sha256(repoUrl)

        val ossProjectsItem = RawItem(
            id = "oss-1",
            sourceId = "oss_projects_dev",
            sourceName = "OSS Projects Dev",
            canonicalUrl = "https://ossprojects.dev/p/lite-inference",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://ossprojects.dev/p/lite-inference"),
            title = "lite-inference: Ultra-fast edge LLM runtime in Rust",
            snippet400 = "Zero-copy quantized tensor runner targeting mobile NPUs.",
            publishedAtEpochMs = now - 4_000_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(
                repoFullName = repo,
                primaryLanguage = "Rust",
            ),
            rawTags = listOf("rust", "llm"),
        )

        val ghTrendingItem = RawItem(
            id = "gh-1",
            sourceId = "gh_trending_daily",
            sourceName = "GitHub Trending (Daily)",
            canonicalUrl = repoUrl,
            canonicalUrlHash = repoUrlHash,
            title = repo,
            snippet400 = "Fast on-device inference runtime (+420 stars today)",
            publishedAtEpochMs = now - 2_000_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(
                githubStars = 2_400,
                githubStarDelta24h = 420,
                repoFullName = repo,
                primaryLanguage = "Rust",
            ),
            rawTags = listOf("Rust", "github-trending"),
        )

        val hnItem = RawItem(
            id = "hn-1",
            sourceId = "hn_top_api",
            sourceName = "Hacker News Top",
            canonicalUrl = "$repoUrl?utm_source=hn".let(UrlCanonicalizer::canonicalize),
            canonicalUrlHash = repoUrlHash,
            title = "Show HN: lite-inference – Mobile NPU inference in Rust",
            snippet400 = "285 points · 94 comments on Hacker News",
            publishedAtEpochMs = now - 3_000_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(
                hnScore = 285,
                hnComments = 94,
                repoFullName = repo,
            ),
            rawTags = listOf("hacker-news"),
        )

        val lobstersItem = RawItem(
            id = "lob-1",
            sourceId = "lobsters_rss",
            sourceName = "Lobsters",
            canonicalUrl = "https://lobste.rs/s/abc123/lite_inference_rust",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://lobste.rs/s/abc123/lite_inference_rust"),
            title = "lite-inference: quantized edge runtime",
            snippet400 = "Discussion of lite-inference memory layout on Lobsters.",
            publishedAtEpochMs = now - 1_000_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(
                repoFullName = "SignalEngine/Lite-Inference",
            ),
            rawTags = listOf("rust", "compilers"),
        )

        val unrelatedItem = RawItem(
            id = "lwn-1",
            sourceId = "lwn_rss",
            sourceName = "LWN.net",
            canonicalUrl = "https://lwn.net/Articles/999999/",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://lwn.net/Articles/999999/"),
            title = "Linux 6.19 io_uring zero-copy networking improvements",
            snippet400 = "Kernel patch series reducing syscall overhead for high-throughput sockets.",
            publishedAtEpochMs = now - 500_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(),
            rawTags = listOf("linux", "kernel"),
        )

        val embedder = ZeroRamLexicalEmbedder()
        val items = listOf(ossProjectsItem, ghTrendingItem, hnItem, lobstersItem, unrelatedItem)
        val embeddings = items.associate { item ->
            item.id to embedder.embedSync("${item.title}\n${item.snippet400}")
        }

        val clusters = SemanticClusterer.clusterItems(
            items = items,
            embeddingsByItemId = embeddings,
            digestDate = digestDate,
            similarityThreshold = 0.82,
        )

        assertEquals(2, clusters.size)

        val repoCluster = clusters.first { cluster ->
            cluster.members.any { it.id == "gh-1" }
        }
        val distinctSources = repoCluster.members.map { it.sourceId }.distinct()
        assertEquals(4, distinctSources.size)
        assertEquals(4, repoCluster.members.size)
        assertEquals("gh-1", repoCluster.representative.id)
        assertTrue(
            distinctSources.containsAll(
                listOf("oss_projects_dev", "gh_trending_daily", "hn_top_api", "lobsters_rss"),
            ),
        )
    }

    @Test
    fun overlappingCveAndHighEmbeddingSimilarityMergeIntoClusters() {
        val now = 1_760_000_000_000L
        val digestDate = "2026-12-26"

        val cveItemA = RawItem(
            id = "kev-1",
            sourceId = "cisa_kev",
            sourceName = "CISA KEV",
            canonicalUrl = "https://nvd.nist.gov/vuln/detail/CVE-2026-1337",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://nvd.nist.gov/vuln/detail/CVE-2026-1337"),
            title = "CVE-2026-1337 — OpenSSL TLS Parser RCE",
            snippet400 = "Actively exploited heap overflow in TLS handshake.",
            publishedAtEpochMs = now - 600_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(
                isCisaKev = true,
                cveIds = listOf("CVE-2026-1337"),
            ),
        )
        val cveItemB = RawItem(
            id = "osv-1",
            sourceId = "osv_dev_advisories",
            sourceName = "OSV.dev",
            canonicalUrl = "https://osv.dev/vulnerability/GHSA-xxxx-yyyy",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://osv.dev/vulnerability/GHSA-xxxx-yyyy"),
            title = "GHSA-xxxx-yyyy: OpenSSL remote code execution",
            snippet400 = "Advisory for CVE-2026-1337 affecting OpenSSL 3.x.",
            publishedAtEpochMs = now - 300_000L,
            fetchedAtEpochMs = now,
            velocityMetrics = VelocityMetrics(
                cvssScore = 9.8,
                cveIds = listOf("cve-2026-1337"),
            ),
        )

        val simItemA = RawItem(
            id = "blog-1",
            sourceId = "changelog_rss",
            sourceName = "The Changelog",
            canonicalUrl = "https://changelog.com/news/duckdb-parquet-engine",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://changelog.com/news/duckdb-parquet-engine"),
            title = "DuckDB 1.4 introduces parallel parquet vectorized query engine",
            snippet400 = "Columnar vectorized execution speedup for local analytics.",
            publishedAtEpochMs = now - 200_000L,
            fetchedAtEpochMs = now,
        )
        val simItemB = RawItem(
            id = "hn-2",
            sourceId = "hn_top_api",
            sourceName = "Hacker News Top",
            canonicalUrl = "https://duckdb.org/2026/12/26/duckdb-14-parquet",
            canonicalUrlHash = UrlCanonicalizer.sha256("https://duckdb.org/2026/12/26/duckdb-14-parquet"),
            title = "DuckDB 1.4 parallel parquet vectorized query engine",
            snippet400 = "Columnar vectorized execution speedup for local analytics.",
            publishedAtEpochMs = now - 100_000L,
            fetchedAtEpochMs = now,
        )

        val embedder = ZeroRamLexicalEmbedder()
        val items = listOf(cveItemA, cveItemB, simItemA, simItemB)
        val embeddings = items.associate { it.id to embedder.embedSync("${it.title}\n${it.snippet400}") }

        val clusters = SemanticClusterer.clusterItems(
            items = items,
            embeddingsByItemId = embeddings,
            digestDate = digestDate,
            similarityThreshold = 0.82,
        )

        assertEquals(2, clusters.size)
        assertTrue(clusters.all { it.members.size == 2 })
    }

    @Test
    fun hybridSignalScorerFormulaAccuracyWithKevAndWatchlistBoost() {
        val baseMetrics = VelocityMetrics(
            githubStars = 3_000,
            githubStarDelta24h = 250,
            hnScore = 180,
            hfLikes = 0,
            cvssScore = null,
            isCisaKev = false,
            repoFullName = "litert-community/Gemma3-1B-IT",
        )

        val baseline = HybridSignalScorer.score(
            sourceCount = 4,
            sourceTrustWeights = listOf(1.2, 1.25, 1.2, 1.15),
            metrics = baseMetrics,
            slmImpactScore = 8,
            title = "Gemma3 1B quantized mobile edge runtime",
            snippet = "On-device inference benchmark for Android NPUs.",
            tags = listOf("gemma", "litert", "android"),
            watchlist = emptyList(),
        )

        assertEquals(100.0, baseline.corroborationScore, 1e-6)
        assertEquals(80.0, baseline.slmImpactScore, 1e-6)
        assertEquals(0.0, baseline.criticalBonus, 1e-6)
        assertTrue(baseline.velocityScore in 60.0..100.0)
        assertTrue(baseline.userAffinityScore in 40.0..60.0)

        val expectedBaseFinal = (
            0.30 * baseline.corroborationScore +
                0.25 * baseline.velocityScore +
                0.30 * baseline.slmImpactScore +
                0.15 * baseline.userAffinityScore +
                baseline.criticalBonus
            ).coerceIn(0.0, 100.0)
        assertEquals(expectedBaseFinal, baseline.finalScore, 1e-6)

        val withWatchlist = HybridSignalScorer.score(
            sourceCount = 4,
            sourceTrustWeights = listOf(1.2, 1.25, 1.2, 1.15),
            metrics = baseMetrics,
            slmImpactScore = 8,
            title = "Gemma3 1B quantized mobile edge runtime",
            snippet = "On-device inference benchmark for Android NPUs.",
            tags = listOf("gemma", "litert", "android"),
            watchlist = listOf(
                WatchlistEntry(
                    id = "w1",
                    type = WatchlistType.GITHUB_REPO,
                    value = "litert-community/Gemma3-1B-IT",
                    boostWeight = 1.5,
                ),
                WatchlistEntry(
                    id = "w2",
                    type = WatchlistType.KEYWORD,
                    value = "litert",
                    boostWeight = 1.5,
                ),
            ),
        )
        assertTrue(withWatchlist.userAffinityScore > baseline.userAffinityScore)
        assertTrue(withWatchlist.finalScore > baseline.finalScore)

        val kevMetrics = VelocityMetrics(
            isCisaKev = true,
            cvssScore = 9.8,
            cveIds = listOf("CVE-2026-4242"),
        )
        val nonKevAdvisory = HybridSignalScorer.score(
            sourceCount = 2,
            sourceTrustWeights = listOf(1.0, 1.0),
            metrics = VelocityMetrics(isCisaKev = false, cvssScore = 6.5, cveIds = listOf("CVE-2026-4242")),
            slmImpactScore = 7,
            title = "OpenSSL TLS advisory",
            snippet = "Medium severity issue in TLS parser.",
            tags = listOf("cve", "openssl"),
            watchlist = emptyList(),
        )
        val kevAdvisory = HybridSignalScorer.score(
            sourceCount = 2,
            sourceTrustWeights = listOf(1.0, 1.0),
            metrics = kevMetrics,
            slmImpactScore = 7,
            title = "OpenSSL TLS advisory",
            snippet = "Actively exploited issue in TLS parser.",
            tags = listOf("cve", "openssl"),
            watchlist = listOf(
                WatchlistEntry(
                    id = "w3",
                    type = WatchlistType.CVE_ECOSYSTEM,
                    value = "openssl",
                    boostWeight = 1.5,
                ),
            ),
        )

        assertEquals(0.0, nonKevAdvisory.criticalBonus, 1e-6)
        assertEquals(15.0, kevAdvisory.criticalBonus, 1e-6)
        assertTrue(kevAdvisory.finalScore >= nonKevAdvisory.finalScore + 15.0)
        assertTrue(kevAdvisory.finalScore in 0.0..100.0)
    }
}
