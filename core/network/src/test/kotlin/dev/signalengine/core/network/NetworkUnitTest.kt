package dev.signalengine.core.network

import dev.signalengine.core.model.ConnectorType
import dev.signalengine.core.model.CustomSourceMapping
import dev.signalengine.core.model.ModelRole
import dev.signalengine.core.model.ModelSpec
import dev.signalengine.core.model.SourceConfig
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NetworkUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var httpClient: ConditionalHttpClient
    private lateinit var ingestionClient: FeedIngestionClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        httpClient = ConditionalHttpClient()
        ingestionClient = FeedIngestionClient(httpClient)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `canonicalize strips tracking params, default ports, fragments, trailing slash, and normalizes github`() {
        val raw = "HTTPS://WWW.GitHub.com:443/Kotlin/kotlinx.coroutines.git/?utm_source=hn&utm_medium=web&fbclid=123&gclid=abc&ref=top&source=rss&mc_cid=1&mc_eid=2#readme"
        val canonical = UrlCanonicalizer.canonicalize(raw)
        assertEquals("https://github.com/Kotlin/kotlinx.coroutines", canonical)

        val nonTracking = UrlCanonicalizer.canonicalize("HTTP://Example.COM:80/news/item/?id=42&utm_campaign=spring#top")
        assertEquals("http://example.com/news/item?id=42", nonTracking)

        assertEquals("Kotlin/kotlinx.coroutines", UrlCanonicalizer.extractGitHubRepo(raw))
        assertNull(UrlCanonicalizer.extractGitHubRepo("https://github.com/trending/kotlin"))

        val cves = UrlCanonicalizer.extractCveIds("Patched cve-2025-12345 and CVE-2024-9999 (duplicate cve-2025-12345)")
        assertEquals(listOf("CVE-2025-12345", "CVE-2024-9999"), cves)

        val longHtml = "<p>Hello   <b>world</b> &amp; friends!</p> " + "a".repeat(450)
        val snippet = UrlCanonicalizer.truncateCleanSnippet(longHtml, maxChars = 400)
        assertTrue(snippet.startsWith("Hello world & friends!"))
        assertTrue(snippet.length <= 400)
        assertTrue(snippet.endsWith("…"))
    }

    @Test
    fun `conditional http client sends etag and lastModified and returns NotModified on 304`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(304),
        )

        val url = server.url("/feed.xml").toString()
        val response = httpClient.get(
            url = url,
            etag = "\"abc-123\"",
            lastModified = "Wed, 21 Oct 2026 07:28:00 GMT",
        )

        assertTrue(response is HttpFetchResponse.NotModified)

        val recorded = server.takeRequest()
        assertEquals("\"abc-123\"", recorded.getHeader("If-None-Match"))
        assertEquals("Wed, 21 Oct 2026 07:28:00 GMT", recorded.getHeader("If-Modified-Since"))
        assertEquals(ConditionalHttpClient.USER_AGENT, recorded.getHeader("User-Agent"))
    }

    @Test
    fun `rss and atom connectors parse items, dates, github repos, cves, and release tags`() = runTest {
        val rssXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>Test Tech Feed</title>
                <item>
                  <title>Critical Fix for CVE-2026-44120 in EdgeRuntime</title>
                  <link>https://github.com/acme/edgeruntime/releases/tag/v2.1.0?utm_source=rss</link>
                  <description><![CDATA[<p>Fixes <b>memory</b> corruption and adds NPU backend.</p>]]></description>
                  <pubDate>Sat, 26 Dec 2026 10:00:00 GMT</pubDate>
                  <dc:creator>alice</dc:creator>
                  <category>security</category>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"rss-etag-1\"")
                .setBody(rssXml),
        )

        val rssSource = SourceConfig(
            id = "test_releases",
            name = "Test Releases",
            tier = 1,
            url = server.url("/releases.xml").toString(),
            connectorType = ConnectorType.GITHUB_RELEASES,
        )

        val rssResult = ingestionClient.fetchSource(rssSource, nowMs = 1_700_000_000_000L)
        assertFalse(rssResult.notModified)
        assertNull(rssResult.errorMessage)
        assertEquals("\"rss-etag-1\"", rssResult.newEtag)
        assertEquals(1, rssResult.items.size)

        val item = rssResult.items.first()
        assertEquals("https://github.com/acme/edgeruntime/releases/tag/v2.1.0", item.canonicalUrl)
        assertEquals("acme/edgeruntime", item.velocityMetrics.repoFullName)
        assertEquals("v2.1.0", item.velocityMetrics.latestReleaseTag)
        assertEquals(listOf("CVE-2026-44120"), item.velocityMetrics.cveIds)
        assertEquals("alice", item.author)
        assertEquals("Fixes memory corruption and adds NPU backend.", item.snippet400)
        assertEquals(listOf("security"), item.rawTags)

        val atomXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Engineering Atom</title>
              <entry>
                <title>Zero-Copy SQLite WAL Tuning</title>
                <link rel="alternate" href="https://example.com/sqlite-wal?ref=atom"/>
                <published>2026-12-26T12:30:00Z</published>
                <author><name>bob</name></author>
                <summary>Deep dive into Android WAL checkpoints.</summary>
                <category term="databases"/>
              </entry>
            </feed>
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(atomXml))
        val atomSource = SourceConfig(
            id = "test_atom",
            name = "Eng Atom",
            tier = 3,
            url = server.url("/atom.xml").toString(),
            connectorType = ConnectorType.ATOM,
        )
        val atomResult = ingestionClient.fetchSource(atomSource, nowMs = 1_700_000_000_000L)
        assertEquals(1, atomResult.items.size)
        assertEquals("https://example.com/sqlite-wal", atomResult.items.first().canonicalUrl)
        assertEquals("bob", atomResult.items.first().author)
        assertEquals(listOf("databases"), atomResult.items.first().rawTags)
    }

    @Test
    fun `hacker news connector fetches topstories and concurrent item json`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/v0/topstories.json" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("[101, 102]")
                    "/v0/item/101.json" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """
                            {
                              "id": 101,
                              "type": "story",
                              "by": "pg",
                              "time": 1766745600,
                              "title": "Show HN: Local Edge LLM Router",
                              "url": "https://github.com/edge/llm-router?utm_source=hn",
                              "score": 412,
                              "descendants": 89
                            }
                            """.trimIndent(),
                        )
                    "/v0/item/102.json" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """
                            {
                              "id": 102,
                              "type": "story",
                              "by": "dang",
                              "time": 1766749200,
                              "title": "Ask HN: Best systems papers of 2026?",
                              "text": "<p>Share your favorite distributed systems papers.</p>",
                              "score": 150,
                              "descendants": 64
                            }
                            """.trimIndent(),
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val source = SourceConfig(
            id = "hn_top_api",
            name = "Hacker News Top",
            tier = 2,
            url = server.url("/v0/topstories.json").toString(),
            connectorType = ConnectorType.FIREBASE_HN,
        )

        val result = ingestionClient.fetchSource(source, nowMs = 1_766_750_000_000L)
        assertNull(result.errorMessage)
        assertEquals(2, result.items.size)

        val first = result.items.first { it.title.contains("Local Edge LLM Router") }
        assertEquals("https://github.com/edge/llm-router", first.canonicalUrl)
        assertEquals("edge/llm-router", first.velocityMetrics.repoFullName)
        assertEquals(412, first.velocityMetrics.hnScore)
        assertEquals(89, first.velocityMetrics.hnComments)
        assertEquals(1766745600L * 1000L, first.publishedAtEpochMs)

        val second = result.items.first { it.title.contains("Ask HN") }
        assertEquals("https://news.ycombinator.com/item?id=102", second.canonicalUrl)
        assertEquals("Share your favorite distributed systems papers.", second.snippet400)
    }

    @Test
    fun `security advisory connector parses cisa kev json`() = runTest {
        val kevJson = """
            {
              "title": "CISA Catalog of Known Exploited Vulnerabilities",
              "catalogVersion": "2026.12.26",
              "vulnerabilities": [
                {
                  "cveID": "CVE-2026-10001",
                  "vendorProject": "Apache",
                  "product": "HTTP Server",
                  "vulnerabilityName": "Path Traversal RCE",
                  "dateAdded": "2026-12-25",
                  "shortDescription": "Remote code execution via crafted URI.",
                  "requiredAction": "Upgrade to 2.4.99 immediately."
                },
                {
                  "cveID": "CVE-2026-10002",
                  "vendorProject": "OpenSSL",
                  "product": "libcrypto",
                  "vulnerabilityName": "Buffer Overflow",
                  "dateAdded": "2026-12-26",
                  "shortDescription": "Heap overflow in X509 parsing.",
                  "requiredAction": "Apply vendor patch."
                }
              ]
            }
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(kevJson))

        val source = SourceConfig(
            id = "cisa_kev",
            name = "CISA Known Exploited Vulnerabilities",
            tier = 5,
            url = server.url("/known_exploited_vulnerabilities.json").toString(),
            connectorType = ConnectorType.JSON_API,
        )

        val result = ingestionClient.fetchSource(source, nowMs = 1_766_750_000_000L)
        assertNull(result.errorMessage)
        assertEquals(2, result.items.size)

        val newest = result.items.first()
        assertTrue(newest.velocityMetrics.isCisaKev)
        assertEquals(listOf("CVE-2026-10002"), newest.velocityMetrics.cveIds)
        assertEquals("https://nvd.nist.gov/vuln/detail/CVE-2026-10002", newest.canonicalUrl)
        assertTrue(newest.snippet400.contains("Heap overflow in X509 parsing."))
    }

    @Test
    fun `opml export and import round-trips sources cleanly`() {
        val original = listOf(
            SourceConfig(
                id = "lwn_rss",
                name = "LWN.net",
                tier = 3,
                url = "https://lwn.net/headlines/rss",
                connectorType = ConnectorType.RSS,
                trustWeight = 1.30,
                enabled = true,
            ),
            SourceConfig(
                id = "simon_willison_rss",
                name = "Simon Willison's Weblog",
                tier = 3,
                url = "https://simonwillison.net/atom/everything/",
                connectorType = ConnectorType.ATOM,
                trustWeight = 1.15,
                enabled = false,
            ),
            SourceConfig(
                id = "project_zero_rss",
                name = "Google Project Zero",
                tier = 5,
                url = "https://googleprojectzero.blogspot.com/feeds/posts/default",
                connectorType = ConnectorType.ATOM,
                trustWeight = 1.35,
                enabled = true,
            ),
        )

        val xml = OpmlManager.exportOpml(original)
        assertTrue(xml.contains("""<opml version="2.0">"""))
        val parsed = OpmlManager.parseOpml(xml)

        assertEquals(3, parsed.size)
        val lwn = parsed.first { it.id == "lwn_rss" }
        assertEquals("LWN.net", lwn.name)
        assertEquals(3, lwn.tier)
        assertEquals(ConnectorType.RSS, lwn.connectorType)
        assertEquals(1.30, lwn.trustWeight, 0.001)
        assertTrue(lwn.enabled)

        val simon = parsed.first { it.id == "simon_willison_rss" }
        assertEquals(ConnectorType.ATOM, simon.connectorType)
        assertFalse(simon.enabled)

        val pz = parsed.first { it.id == "project_zero_rss" }
        assertEquals(5, pz.tier)

        // Also test generic external OPML without custom SignalEngine attributes
        val externalOpml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <body>
                <outline text="Security Advisories">
                  <outline type="rss" text="CISA Alerts" xmlUrl="https://www.cisa.gov/cybersecurity-advisories/all.xml"/>
                </outline>
              </body>
            </opml>
        """.trimIndent()
        val inferred = OpmlManager.parseOpml(externalOpml)
        assertEquals(1, inferred.size)
        assertEquals(5, inferred.first().tier)
        assertEquals("CISA Alerts", inferred.first().name)
    }

    @Test
    fun `github trending and repo inspector parse metrics and handle offline fallback`() = runTest {
        val trendingHtml = """
            <html><body>
              <article class="Box-row">
                <h2><a href="/ziglang/zig">ziglang / zig</a></h2>
                <p>General-purpose programming language and toolchain.</p>
                <span itemprop="programmingLanguage">Zig</span>
                <a href="/ziglang/zig/stargazers">37,420</a>
                <span class="d-inline-block float-sm-right">215 stars today</span>
              </article>
            </body></html>
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(trendingHtml))

        val ghResult = ingestionClient.fetchSource(
            SourceConfig(
                id = "gh_trending_daily",
                name = "GitHub Trending",
                tier = 1,
                url = server.url("/trending?since=daily").toString(),
                connectorType = ConnectorType.HTML_ADAPTER,
            ),
        )
        assertEquals(1, ghResult.items.size)
        val zig = ghResult.items.first()
        assertEquals("ziglang/zig", zig.velocityMetrics.repoFullName)
        assertEquals(37420, zig.velocityMetrics.githubStars)
        assertEquals(215, zig.velocityMetrics.githubStarDelta24h)
        assertEquals("Zig", zig.velocityMetrics.primaryLanguage)

        // Live GitHubRepoInspector test
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "full_name": "ziglang/zig",
                  "description": "General-purpose programming language",
                  "language": "Zig",
                  "license": { "spdx_id": "MIT" },
                  "stargazers_count": 38000,
                  "html_url": "https://github.com/ziglang/zig",
                  "clone_url": "https://github.com/ziglang/zig.git"
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{ "tag_name": "0.14.1" }"""),
        )
        val inspector = GitHubRepoInspector(httpClient, server.url("/").toString())
        val live = inspector.inspect("ziglang/zig", VelocityMetrics(githubStarDelta24h = 215))
        assertTrue(live.fetchedLive)
        assertEquals(38000, live.totalStars)
        assertEquals("0.14.1", live.latestReleaseTag)
        assertEquals("MIT", live.license)

        // Offline / rate-limited fallback test
        server.enqueue(MockResponse().setResponseCode(403).setBody("rate limit exceeded"))
        val fallback = inspector.inspect(
            repoFullName = "ziglang/zig",
            fallbackMetrics = VelocityMetrics(
                githubStars = 37420,
                githubStarDelta24h = 215,
                primaryLanguage = "Zig",
                license = "MIT",
                latestReleaseTag = "0.14.0",
            ),
        )
        assertFalse(fallback.fetchedLive)
        assertEquals(37420, fallback.totalStars)
        assertEquals("0.14.0", fallback.latestReleaseTag)
    }

    @Test
    fun `huggingface connector parses trending models and daily papers`() = runTest {
        val modelsJson = """
            [
              {
                "id": "litert-community/Gemma3-1B-IT",
                "likes": 540,
                "downloads": 92000,
                "pipeline_tag": "text-generation",
                "tags": ["litert", "gemma3"],
                "lastModified": "2026-12-26T08:00:00Z"
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(modelsJson))
        val modelsResult = ingestionClient.fetchSource(
            SourceConfig(
                id = "hf_trending_models",
                name = "Hugging Face Trending Models",
                tier = 1,
                url = server.url("/api/models?sort=trendingScore").toString(),
                connectorType = ConnectorType.JSON_API,
            ),
        )
        assertEquals(1, modelsResult.items.size)
        val model = modelsResult.items.first()
        assertEquals("https://huggingface.co/litert-community/Gemma3-1B-IT", model.canonicalUrl)
        assertEquals(540, model.velocityMetrics.hfLikes)
        assertEquals(92000, model.velocityMetrics.hfDownloads)

        val papersJson = """
            [
              {
                "paper": {
                  "id": "2612.01234",
                  "title": "Quantized Speculative Decoding on Mobile NPUs",
                  "summary": "We release code at https://github.com/edge-lab/spec-npu for 3x speedup.",
                  "upvotes": 88,
                  "publishedAt": "2026-12-25T18:00:00Z"
                }
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(papersJson))
        val papersResult = ingestionClient.fetchSource(
            SourceConfig(
                id = "hf_daily_papers",
                name = "Hugging Face Daily Papers",
                tier = 4,
                url = server.url("/api/daily_papers").toString(),
                connectorType = ConnectorType.JSON_API,
            ),
        )
        assertEquals(1, papersResult.items.size)
        val paper = papersResult.items.first()
        assertEquals("https://huggingface.co/papers/2612.01234", paper.canonicalUrl)
        assertEquals("edge-lab/spec-npu", paper.velocityMetrics.repoFullName)
        assertEquals(88, paper.velocityMetrics.hfLikes)
    }

    @Test
    fun `custom json connector traverses dot paths cleanly`() = runTest {
        val customMapping = CustomSourceMapping(
            itemsPath = "data.posts",
            titlePath = "headline",
            urlPath = "link",
            summaryPath = "excerpt",
            datePath = "publishedAt",
        )
        val customJson = """
            {
              "data": {
                "posts": [
                  {
                    "headline": "Custom Feed Post",
                    "link": "https://example.org/custom-post?utm_source=test",
                    "excerpt": "<b>Fast</b> local inference.",
                    "publishedAt": "2026-12-26T09:00:00Z"
                  }
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(customJson))
        val customResult = ingestionClient.fetchSource(
            SourceConfig(
                id = "custom_1",
                name = "Custom JSON",
                tier = 3,
                url = server.url("/custom.json").toString(),
                connectorType = ConnectorType.CUSTOM_JSON,
                customMappingJson = Json.encodeToString(customMapping),
            ),
        )
        assertEquals(1, customResult.items.size)
        assertEquals("https://example.org/custom-post", customResult.items.first().canonicalUrl)
        assertEquals("Fast local inference.", customResult.items.first().snippet400)
    }

    @Test
    fun `model downloader supports http range resume and sha256 verification`() = runTest {
        val fullPayload = "0123456789ABCDEF".toByteArray()
        val expectedSha = UrlCanonicalizer.sha256(String(fullPayload))
        val dir = tempFolder.newFolder("models")
        val partFile = File(dir, "test.litertlm.part")
        partFile.writeBytes(fullPayload.copyOfRange(0, 6)) // pre-seed 6 bytes for Range resume

        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 6-15/${fullPayload.size}")
                .setBody(String(fullPayload.copyOfRange(6, fullPayload.size))),
        )

        val spec = ModelSpec(
            id = "test-model",
            displayName = "Test Model",
            role = ModelRole.PRIMARY_SLM,
            fileName = "test.litertlm",
            huggingFaceRepo = "test/repo",
            downloadUrl = server.url("/test.litertlm").toString(),
            sizeBytes = fullPayload.size.toLong(),
            expectedSha256 = expectedSha,
        )

        val downloader = ModelDownloader()
        val events = downloader.downloadModel(spec, dir).toList()
        val recordedDownload = server.takeRequest()
        assertEquals("bytes=6-", recordedDownload.getHeader("Range"))

        val completed = events.last()
        assertEquals("Completed", completed.status)
        assertEquals(1f, completed.fraction)
        assertNotNull(completed.localFilePath)
        val finalFile = File(dir, "test.litertlm")
        assertTrue(finalFile.exists())
        assertFalse(partFile.exists())
        assertEquals(String(fullPayload), finalFile.readText())
    }
}
