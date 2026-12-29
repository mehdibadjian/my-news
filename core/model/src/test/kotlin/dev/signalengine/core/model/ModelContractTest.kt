package dev.signalengine.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelContractTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `tech category parsing is case insensitive and falls back to OSS_RELEASES`() {
        assertEquals(TechCategory.AI_EDGE, TechCategory.fromStringOrDefault("ai_edge"))
        assertEquals(TechCategory.SECURITY_CVE, TechCategory.fromStringOrDefault("  SECURITY_CVE "))
        assertEquals(TechCategory.SYSTEMS_CLOUD, TechCategory.fromStringOrDefault("Linux & Systems"))
        assertEquals(TechCategory.CLOUD_INFRA, TechCategory.fromStringOrDefault("Cloud & K8s"))
        assertEquals(TechCategory.WEB_FRONTEND, TechCategory.fromStringOrDefault("Web & Frontend"))
        assertEquals(TechCategory.MOBILE_CLIENT, TechCategory.fromStringOrDefault("Mobile"))
        assertEquals(TechCategory.RESEARCH_SCIENCE, TechCategory.fromStringOrDefault("Papers & Research"))
        assertEquals(
            TechCategory.DATA_DISTRIBUTED,
            TechCategory.fromStringOrDefault("Databases, Data & Distributed Systems"),
        )
        assertEquals(TechCategory.OSS_RELEASES, TechCategory.fromStringOrDefault(null))
        assertEquals(TechCategory.OSS_RELEASES, TechCategory.fromStringOrDefault("   "))
        assertEquals(TechCategory.OSS_RELEASES, TechCategory.fromStringOrDefault("UNKNOWN_CATEGORY"))
    }

    @Test
    fun `signal type parsing is case insensitive and falls back to DEEP_DIVE`() {
        assertEquals(SignalType.CRITICAL_CVE, SignalType.fromStringOrDefault("critical_cve"))
        assertEquals(SignalType.MAJOR_RELEASE, SignalType.fromStringOrDefault("Major Release"))
        assertEquals(SignalType.BENCHMARK, SignalType.fromStringOrDefault(" BENCHMARK "))
        assertEquals(SignalType.DEEP_DIVE, SignalType.fromStringOrDefault(null))
        assertEquals(SignalType.DEEP_DIVE, SignalType.fromStringOrDefault(""))
        assertEquals(SignalType.DEEP_DIVE, SignalType.fromStringOrDefault("INVALID"))
    }

    @Test
    fun `starter feed manifest has rich enabled sources across all 5 tiers`() {
        val enabled = StarterFeedManifest.enabledSources()
        assertTrue(enabled.size >= 15)

        val coreExpectedIds = setOf(
            "oss_projects_dev",
            "gh_trending_daily",
            "hf_trending_models",
            "lobsters_rss",
            "hn_top_api",
            "lwn_rss",
            "changelog_rss",
            "hf_daily_papers",
            "cisa_kev",
        )
        assertTrue(enabled.map { it.id }.toSet().containsAll(coreExpectedIds))

        val allSources = StarterFeedManifest.sources
        assertTrue(allSources.size > enabled.size)
        assertEquals(allSources.size, allSources.map { it.id }.toSet().size)
        assertEquals(setOf(1, 2, 3, 4, 5), allSources.map { it.tier }.toSet())
        assertEquals(setOf(1, 2, 3, 4, 5), enabled.map { it.tier }.toSet())

        val serialized = StarterFeedManifest.toJson()
        val decoded = json.decodeFromString<FeedManifest>(serialized)
        assertEquals("1.1", decoded.manifestVersion)
        assertEquals(StarterFeedManifest.sources, decoded.sources)
    }

    @Test
    fun `domain models round trip through kotlinx serialization`() {
        val cluster = StoryCluster(
            id = "cluster-1",
            digestDate = "2026-12-26",
            primaryCategory = TechCategory.LANG_FRAMEWORKS,
            signalType = SignalType.MAJOR_RELEASE,
            cleanHeadline = "Rust 1.92 stabilizes async closures",
            takeaway = "Async closures now compile without extra boxing on stable.",
            tags = listOf("rust", "compiler", "async"),
            finalScore = 91.4,
            scoreBreakdown = ScoreBreakdown(
                corroborationScore = 24.0,
                velocityScore = 28.0,
                slmImpactScore = 22.0,
                userAffinityScore = 7.4,
                criticalBonus = 10.0,
                finalScore = 91.4,
                reasoning = "High multi-source corroboration across LWN and Lobsters.",
            ),
            sourceCount = 3,
            canonicalUrl = "https://blog.rust-lang.org/2026/12/26/rust-1.92.html",
            sourceNames = listOf("LWN.net", "Lobsters", "Hacker News Top"),
            corroboratingUrls = listOf("https://lobste.rs/s/abc123"),
            velocityMetrics = VelocityMetrics(
                githubStars = 99_000,
                githubStarDelta24h = 250,
                hnScore = 640,
                hnComments = 185,
                cvssScore = null,
                isCisaKev = false,
                repoFullName = "rust-lang/rust",
                primaryLanguage = "Rust",
                license = "MIT OR Apache-2.0",
                latestReleaseTag = "1.92.0",
            ),
            publishedAtEpochMs = 1_766_755_200_000L,
            isSaved = true,
            embedding = listOf(0.12f, -0.45f, 0.88f),
        )

        val encodedCluster = json.encodeToString(cluster)
        val decodedCluster = json.decodeFromString<StoryCluster>(encodedCluster)
        assertEquals(cluster, decodedCluster)

        val slmOutput = SlmClassificationOutput(
            clusterId = "cluster-1",
            category = "LANG_FRAMEWORKS",
            signalType = "MAJOR_RELEASE",
            slmImpactScore = 9,
            tags = listOf("rust", "async"),
            cleanHeadline = "Rust 1.92 stabilizes async closures",
            takeaway = "Eliminates boxing overhead for async closures.",
        )
        val slmRaw = """{"cluster_id":"cluster-1","category":"LANG_FRAMEWORKS","signal_type":"MAJOR_RELEASE","slm_impact_score":9,"tags":["rust","async"],"clean_headline":"Rust 1.92 stabilizes async closures","takeaway":"Eliminates boxing overhead for async closures."}"""
        val decodedSlm = json.decodeFromString<SlmClassificationOutput>(slmRaw)
        assertEquals(slmOutput, decodedSlm)

        val schedule = ScheduleConfig(
            enabled = true,
            cadence = ScheduleCadence.EVERY_12H,
            targetHour = 7,
            targetMinute = 30,
            wifiOnly = true,
            chargingOrBatteryOk = false,
            requireIdle = true,
            thermalSafeMode = true,
            emitTaskerBroadcast = true,
        )
        assertEquals(schedule, json.decodeFromString<ScheduleConfig>(json.encodeToString(schedule)))

        val message = RagChatMessage(
            id = "msg-1",
            isUser = false,
            text = "Rust 1.92 improved async ergonomics.",
            citations = listOf(
                RagCitation(
                    clusterId = "cluster-1",
                    headline = "Rust 1.92 stabilizes async closures",
                    canonicalUrl = "https://blog.rust-lang.org/2026/12/26/rust-1.92.html",
                    sourceNames = listOf("LWN.net"),
                    digestDate = "2026-12-26",
                ),
            ),
            timestampEpochMs = 1_766_755_300_000L,
            isStreaming = false,
        )
        assertEquals(message, json.decodeFromString<RagChatMessage>(json.encodeToString(message)))

        val mapping = CustomSourceMapping(
            itemsPath = "$.items",
            titlePath = "$.title",
            urlPath = "$.url",
            summaryPath = "$.summary",
            datePath = "$.published_at",
        )
        assertEquals(mapping, json.decodeFromString<CustomSourceMapping>(json.encodeToString(mapping)))
    }

    @Test
    fun `default model catalog defines verified litert-community models with valid hf resolve urls`() {
        val models = DefaultModelCatalog.models
        assertEquals(7, models.size)
        assertEquals(
            setOf(
                "qwen3-0.6b-int4",
                "qwen3.5-0.8b-int8",
                "qwen3-1.7b-int4",
                "qwen2.5-1.5b-int4",
                "gemma4-e2b-it",
                "gemma3-1b-it-int4",
                "embeddinggemma2-270m",
            ),
            models.map { it.id }.toSet(),
        )

        models.forEach { spec ->
            assertTrue(spec.huggingFaceRepo.startsWith("litert-community/"))
            assertTrue(spec.downloadUrl.startsWith("https://huggingface.co/litert-community/"))
            assertTrue(spec.downloadUrl.contains("/resolve/main/"))
            assertTrue(spec.sizeBytes > 0L)
        }

        val primaryDefault = DefaultModelCatalog.defaultForRole(ModelRole.PRIMARY_SLM)
        assertNotNull(primaryDefault)
        assertEquals("qwen3-0.6b-int4", primaryDefault?.id)
        assertFalse(primaryDefault?.requiresHfToken == true)

        val embeddingDefault = DefaultModelCatalog.defaultForRole(ModelRole.EMBEDDING)
        assertNotNull(embeddingDefault)
        assertEquals("embeddinggemma2-270m", embeddingDefault?.id)
        assertFalse(embeddingDefault?.requiresHfToken == true)

        val gemma4 = DefaultModelCatalog.findById("gemma4-e2b-it")
        assertNotNull(gemma4)
        assertEquals(12, gemma4?.recommendedMinRamGb)
        assertFalse(gemma4?.isDefault == true)
        assertFalse(gemma4?.requiresHfToken == true)

        val gemma3 = DefaultModelCatalog.findById("gemma3-1b-it-int4")
        assertNotNull(gemma3)
        assertTrue(gemma3?.requiresHfToken == true)
    }

    @Test
    fun `slm prompt contract builds structured prompt with cluster context`() {
        val prompt = SlmPromptContract.buildClusterPrompt(
            clusterId = "c-42",
            title = "LiteRT-LM 0.20 released",
            sources = listOf("GitHub Trending (Daily)", "Hacker News Top"),
            metadata = "stars=4200, hn_score=310",
            snippet = "LiteRT-LM adds NPU delegate support for Gemma 3 1B.",
        )

        assertTrue(prompt.contains("c-42"))
        assertTrue(prompt.contains("LiteRT-LM 0.20 released"))
        assertTrue(prompt.contains("GitHub Trending (Daily), Hacker News Top"))
        assertTrue(prompt.contains("stars=4200, hn_score=310"))
        assertTrue(prompt.contains("LiteRT-LM adds NPU delegate support"))
        assertTrue(SlmPromptContract.SYSTEM_PROMPT.contains("OSS_RELEASES"))
        assertTrue(SlmPromptContract.JSON_SCHEMA_SPEC.contains("slm_impact_score"))
    }
}
