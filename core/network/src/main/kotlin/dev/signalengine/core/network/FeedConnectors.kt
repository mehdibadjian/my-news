package dev.signalengine.core.network

import dev.signalengine.core.model.ConnectorType
import dev.signalengine.core.model.CustomSourceMapping
import dev.signalengine.core.model.RawItem
import dev.signalengine.core.model.SourceConfig
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class FeedFetchResult(
    val sourceId: String,
    val items: List<RawItem>,
    val notModified: Boolean = false,
    val newEtag: String? = null,
    val newLastModified: String? = null,
    val errorMessage: String? = null,
)

interface FeedConnector {
    suspend fun fetch(
        source: SourceConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): FeedFetchResult
}

class RssAtomConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        return when (val response = http.get(source.url, source.etag, source.lastModified)) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = response.message,
            )
            is HttpFetchResponse.Success -> {
                val items = parseFeed(response.body, source, nowMs)
                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = response.etag ?: source.etag,
                    newLastModified = response.lastModified ?: source.lastModified,
                )
            }
        }
    }

    internal fun parseFeed(body: String, source: SourceConfig, nowMs: Long): List<RawItem> {
        val doc = Jsoup.parse(body, source.url, Parser.xmlParser())
        val atomEntries = doc.select("feed > entry").ifEmpty { doc.select("entry") }
        val rssItems = doc.select("channel > item").ifEmpty { doc.select("item") }

        val elements = if (atomEntries.isNotEmpty()) atomEntries else rssItems
        val isAtom = atomEntries.isNotEmpty()
        val results = mutableListOf<RawItem>()
        val seenUrls = hashSetOf<String>()

        for (el in elements) {
            val rawTitle = el.selectFirst("title")?.text().orEmpty()
            val title = Jsoup.parse(rawTitle).text().trim()
            if (title.isBlank()) continue

            val rawLink = extractLink(el, isAtom, source.url)
            if (rawLink.isBlank()) continue
            val canonicalUrl = UrlCanonicalizer.canonicalize(rawLink)
            if (canonicalUrl.isBlank() || !seenUrls.add(canonicalUrl)) continue

            val rawSummary = if (isAtom) {
                el.selectFirst("content")?.text()
                    ?: el.selectFirst("summary")?.text()
                    ?: ""
            } else {
                el.selectFirst("content\\:encoded")?.text()
                    ?: el.selectFirst("description")?.text()
                    ?: el.selectFirst("summary")?.text()
                    ?: ""
            }

            val snippet = UrlCanonicalizer.truncateCleanSnippet(rawSummary.ifBlank { title })
            val dateText = (
                el.selectFirst("pubDate")?.text()
                    ?: el.selectFirst("published")?.text()
                    ?: el.selectFirst("updated")?.text()
                    ?: el.selectFirst("dc\\:date")?.text()
                ).orEmpty()
            val publishedAtMs = FeedDateParser.parseToEpochMs(dateText, nowMs)

            val author = (
                el.selectFirst("author > name")?.text()
                    ?: el.selectFirst("dc\\:creator")?.text()
                    ?: el.selectFirst("author")?.text()
                )?.trim()?.takeIf { it.isNotEmpty() }

            val tags = el.select("category").mapNotNull { cat ->
                cat.attr("term").ifBlank { cat.text() }.trim().takeIf { it.isNotEmpty() }
            }.distinct()

            val repoFullName = UrlCanonicalizer.extractGitHubRepo(canonicalUrl)
                ?: extractFirstGitHubRepoFromHtml(rawSummary)

            val releaseTag = if (source.connectorType == ConnectorType.GITHUB_RELEASES ||
                canonicalUrl.contains("github.com/", ignoreCase = true) && canonicalUrl.contains("/releases/tag/")
            ) {
                extractReleaseTag(canonicalUrl, el.selectFirst("id")?.text(), title)
            } else {
                null
            }

            val cveIds = UrlCanonicalizer.extractCveIds("$title $rawSummary")

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = snippet,
                publishedAtEpochMs = publishedAtMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    cveIds = cveIds,
                    repoFullName = repoFullName,
                    latestReleaseTag = releaseTag,
                ),
                author = author,
                rawTags = tags,
            )
        }
        return results
    }

    private fun extractLink(el: Element, isAtom: Boolean, baseUrl: String): String {
        if (isAtom) {
            val alternate = el.select("link[rel=alternate]").firstOrNull()?.attr("href")
            if (!alternate.isNullOrBlank()) return resolveRelativeUrl(alternate, baseUrl)
            val anyHref = el.select("link[href]").firstOrNull {
                val rel = it.attr("rel").lowercase()
                rel.isBlank() || rel == "alternate"
            }?.attr("href")
            if (!anyHref.isNullOrBlank()) return resolveRelativeUrl(anyHref, baseUrl)
        }
        val textLink = el.selectFirst("link")?.text()?.trim()
        if (!textLink.isNullOrBlank()) return resolveRelativeUrl(textLink, baseUrl)
        val hrefLink = el.selectFirst("link[href]")?.attr("href")?.trim()
        if (!hrefLink.isNullOrBlank()) return resolveRelativeUrl(hrefLink, baseUrl)
        val guid = el.selectFirst("guid")?.text()?.trim().orEmpty()
        if (guid.startsWith("http://", ignoreCase = true) || guid.startsWith("https://", ignoreCase = true)) {
            return guid
        }
        return ""
    }

    private fun extractReleaseTag(url: String, atomId: String?, title: String): String? {
        val tagFromUrl = Regex("/releases/tag/([^/?#]+)").find(url)?.groupValues?.getOrNull(1)
        if (!tagFromUrl.isNullOrBlank()) return tagFromUrl
        if (!atomId.isNullOrBlank() && atomId.contains("/")) {
            val candidate = atomId.substringAfterLast('/').trim()
            if (candidate.isNotBlank() && !candidate.equals("releases", ignoreCase = true)) {
                return candidate
            }
        }
        return Regex("\\b(v?\\d+\\.\\d+(?:\\.\\d+)?(?:[-+][A-Za-z0-9.]+)?)\\b")
            .find(title)?.groupValues?.getOrNull(1)
    }
}

class HackerNewsConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        val idsResponse = http.get(source.url, source.etag, source.lastModified)
        return when (idsResponse) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = idsResponse.message,
            )
            is HttpFetchResponse.Success -> {
                val storyIds = runCatching {
                    json.parseToJsonElement(idsResponse.body).jsonArray
                        .mapNotNull { it.jsonPrimitive.longOrNull }
                        .take(MAX_STORIES)
                }.getOrElse { e ->
                    return FeedFetchResult(
                        sourceId = source.id,
                        items = emptyList(),
                        errorMessage = "Invalid HN story list JSON: ${e.message}",
                    )
                }

                val baseUrl = source.url.substringBeforeLast('/')
                val semaphore = Semaphore(MAX_CONCURRENCY)
                val items = coroutineScope {
                    storyIds.map { storyId ->
                        async {
                            semaphore.withPermit {
                                fetchStory(baseUrl, storyId, source, nowMs)
                            }
                        }
                    }.awaitAll().filterNotNull()
                }

                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = idsResponse.etag ?: source.etag,
                    newLastModified = idsResponse.lastModified ?: source.lastModified,
                )
            }
        }
    }

    private suspend fun fetchStory(
        baseUrl: String,
        storyId: Long,
        source: SourceConfig,
        nowMs: Long,
    ): RawItem? {
        val itemResponse = http.get("$baseUrl/item/$storyId.json")
        if (itemResponse !is HttpFetchResponse.Success) return null

        return runCatching {
            val obj = json.parseToJsonElement(itemResponse.body).jsonObject
            if (obj["deleted"]?.jsonPrimitive?.content == "true" ||
                obj["dead"]?.jsonPrimitive?.content == "true"
            ) {
                return null
            }
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return null

            val rawUrl = obj["url"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "https://news.ycombinator.com/item?id=$storyId"
            val canonicalUrl = UrlCanonicalizer.canonicalize(rawUrl)

            val score = obj["score"]?.jsonPrimitive?.intOrNull ?: 0
            val comments = obj["descendants"]?.jsonPrimitive?.intOrNull ?: 0
            val author = obj["by"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val timeSec = obj["time"]?.jsonPrimitive?.longOrNull
            val publishedAtMs = if (timeSec != null && timeSec > 0L) timeSec * 1000L else nowMs

            val textHtml = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val snippet = if (textHtml.isNotBlank()) {
                UrlCanonicalizer.truncateCleanSnippet(textHtml)
            } else {
                "$score points · $comments comments on Hacker News"
            }

            RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = snippet,
                publishedAtEpochMs = publishedAtMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    hnScore = score,
                    hnComments = comments,
                    cveIds = UrlCanonicalizer.extractCveIds("$title $snippet"),
                    repoFullName = UrlCanonicalizer.extractGitHubRepo(canonicalUrl),
                ),
                author = author,
                rawTags = listOf("hacker-news"),
            )
        }.getOrNull()
    }

    companion object {
        private const val MAX_STORIES = 25
        private const val MAX_CONCURRENCY = 6
    }
}

class GitHubTrendingConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        return when (val response = http.get(source.url, source.etag, source.lastModified)) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = response.message,
            )
            is HttpFetchResponse.Success -> {
                val items = parseTrendingHtml(response.body, source, nowMs)
                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = response.etag ?: source.etag,
                    newLastModified = response.lastModified ?: source.lastModified,
                )
            }
        }
    }

    internal fun parseTrendingHtml(html: String, source: SourceConfig, nowMs: Long): List<RawItem> {
        val doc = Jsoup.parse(html, source.url)
        val rows = doc.select("article.Box-row")
        val results = mutableListOf<RawItem>()

        for (row in rows) {
            val href = row.selectFirst("h2 a[href]")?.attr("href")?.trim().orEmpty()
            if (href.isBlank()) continue
            val fullUrl = resolveRelativeUrl(href, "https://github.com")
            val canonicalUrl = UrlCanonicalizer.canonicalize(fullUrl)
            val repoFullName = UrlCanonicalizer.extractGitHubRepo(canonicalUrl)
                ?: href.trim('/').takeIf { it.contains('/') }
                ?: continue

            val description = row.selectFirst("p")?.text()?.trim().orEmpty()
            val primaryLanguage = row.selectFirst("[itemprop=programmingLanguage]")
                ?.text()?.trim()?.takeIf { it.isNotEmpty() }

            val totalStarsText = row.selectFirst("a[href$=/stargazers]")?.text().orEmpty()
            val totalStars = parseCompactInt(totalStarsText)

            val deltaText = row.selectFirst("span.d-inline-block.float-sm-right, span.float-sm-right")
                ?.text().orEmpty()
            val starDelta24h = parseCompactInt(deltaText)

            val snippet = UrlCanonicalizer.truncateCleanSnippet(
                buildString {
                    if (description.isNotBlank()) append(description)
                    if (primaryLanguage != null) {
                        if (isNotEmpty()) append(" · ")
                        append(primaryLanguage)
                    }
                    if (totalStars > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("$totalStars stars")
                    }
                    if (starDelta24h > 0) {
                        if (isNotEmpty()) append(" (+$starDelta24h today)")
                    }
                },
            )

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = repoFullName,
                snippet400 = snippet,
                publishedAtEpochMs = nowMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    githubStars = totalStars,
                    githubStarDelta24h = starDelta24h,
                    cveIds = UrlCanonicalizer.extractCveIds(description),
                    repoFullName = repoFullName,
                    primaryLanguage = primaryLanguage,
                ),
                rawTags = listOfNotNull(primaryLanguage, "github-trending"),
            )
        }
        return results
    }

    private fun parseCompactInt(text: String): Int {
        val digits = Regex("([\\d,]+)").find(text)?.groupValues?.getOrNull(1)
            ?.replace(",", "")
        return digits?.toIntOrNull() ?: 0
    }
}

class OpenSourceProjectsConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        return when (val response = http.get(source.url, source.etag, source.lastModified)) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = response.message,
            )
            is HttpFetchResponse.Success -> {
                val trimmed = response.body.trimStart()
                val items = if (trimmed.startsWith("<?xml") || trimmed.startsWith("<rss") || trimmed.startsWith("<feed")) {
                    RssAtomConnector(http).parseFeed(response.body, source, nowMs)
                } else {
                    parseHtmlCards(response.body, source, nowMs)
                }
                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = response.etag ?: source.etag,
                    newLastModified = response.lastModified ?: source.lastModified,
                )
            }
        }
    }

    internal fun parseHtmlCards(html: String, source: SourceConfig, nowMs: Long): List<RawItem> {
        val doc = Jsoup.parse(html, source.url)
        val cards = doc.select("article")
            .ifEmpty { doc.select(".project-card, .post-card, .card") }
            .ifEmpty { doc.select("main li") }

        val results = mutableListOf<RawItem>()
        val seen = hashSetOf<String>()

        for (card in cards) {
            val titleEl = card.selectFirst("h1, h2, h3, .title, a[href]") ?: continue
            val title = titleEl.text().trim()
            if (title.isBlank()) continue

            val linkHref = card.selectFirst("a[href]")?.absUrl("href")
                ?.takeIf { it.isNotBlank() }
                ?: card.selectFirst("a[href]")?.attr("href")?.let { resolveRelativeUrl(it, source.url) }
                ?: continue
            val canonicalUrl = UrlCanonicalizer.canonicalize(linkHref)
            if (canonicalUrl.isBlank() || !seen.add(canonicalUrl)) continue

            val ghLink = card.select("a[href*=github.com]")
                .firstOrNull()
                ?.let { it.absUrl("href").ifBlank { it.attr("href") } }
            val repoFullName = UrlCanonicalizer.extractGitHubRepo(canonicalUrl)
                ?: ghLink?.let { UrlCanonicalizer.extractGitHubRepo(it) }

            val summaryRaw = card.selectFirst("p, .description, .summary")?.text().orEmpty()
            val snippet = UrlCanonicalizer.truncateCleanSnippet(summaryRaw.ifBlank { title })
            val timeEl: Element? = card.selectFirst("time")
            val dateAttr = if (timeEl != null) {
                timeEl.attr("datetime").ifBlank { timeEl.text() }
            } else {
                ""
            }
            val publishedAt = FeedDateParser.parseToEpochMs(dateAttr, nowMs)

            val tags = card.select(".tag, .badge, a[rel=tag]")
                .mapNotNull { it.text().trim().takeIf(String::isNotEmpty) }
                .distinct()

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = snippet,
                publishedAtEpochMs = publishedAt,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    cveIds = UrlCanonicalizer.extractCveIds("$title $summaryRaw"),
                    repoFullName = repoFullName,
                ),
                rawTags = tags,
            )
        }
        return results
    }
}

class HuggingFaceConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        return when (val response = http.get(source.url, source.etag, source.lastModified)) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = response.message,
            )
            is HttpFetchResponse.Success -> {
                val items = if (source.url.contains("daily_papers", ignoreCase = true) ||
                    source.id.contains("paper", ignoreCase = true)
                ) {
                    parseDailyPapers(response.body, source, nowMs)
                } else {
                    parseTrendingModels(response.body, source, nowMs)
                }
                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = response.etag ?: source.etag,
                    newLastModified = response.lastModified ?: source.lastModified,
                )
            }
        }
    }

    internal fun parseTrendingModels(body: String, source: SourceConfig, nowMs: Long): List<RawItem> {
        val array = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val results = mutableListOf<RawItem>()

        for (element in array) {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: continue
            val modelId = obj["id"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["modelId"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: continue
            if (modelId.isBlank()) continue

            val canonicalUrl = UrlCanonicalizer.canonicalize("https://huggingface.co/$modelId")
            val likes = obj["likes"]?.jsonPrimitive?.intOrNull ?: 0
            val downloads = obj["downloads"]?.jsonPrimitive?.intOrNull ?: 0
            val pipelineTag = obj["pipeline_tag"]?.jsonPrimitive?.contentOrNull?.trim()
            val tags = runCatching {
                obj["tags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            }.getOrNull().orEmpty()

            val dateStr = obj["lastModified"]?.jsonPrimitive?.contentOrNull
                ?: obj["createdAt"]?.jsonPrimitive?.contentOrNull
                ?: ""
            val publishedAtMs = FeedDateParser.parseToEpochMs(dateStr, nowMs)

            val summaryParts = buildList {
                if (!pipelineTag.isNullOrBlank()) add("Task: $pipelineTag")
                add("$likes likes · $downloads downloads")
                if (tags.isNotEmpty()) add("Tags: ${tags.take(6).joinToString(", ")}")
            }.joinToString(" | ")

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = modelId,
                snippet400 = UrlCanonicalizer.truncateCleanSnippet(summaryParts),
                publishedAtEpochMs = publishedAtMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    hfLikes = likes,
                    hfDownloads = downloads,
                ),
                author = obj["author"]?.jsonPrimitive?.contentOrNull ?: modelId.substringBefore('/'),
                rawTags = (listOfNotNull(pipelineTag) + tags).distinct().take(10),
            )
        }
        return results
    }

    internal fun parseDailyPapers(body: String, source: SourceConfig, nowMs: Long): List<RawItem> {
        val array = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val results = mutableListOf<RawItem>()

        for (element in array) {
            val outer = runCatching { element.jsonObject }.getOrNull() ?: continue
            val paper = runCatching { outer["paper"]?.jsonObject }.getOrNull() ?: outer

            val paperId = paper["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val title = (outer["title"]?.jsonPrimitive?.contentOrNull
                ?: paper["title"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()
            if (title.isBlank()) continue

            val rawUrl = paper["url"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: outer["url"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: if (paperId.isNotBlank()) "https://huggingface.co/papers/$paperId" else ""
            if (rawUrl.isBlank()) continue
            val canonicalUrl = UrlCanonicalizer.canonicalize(rawUrl)

            val summary = (outer["summary"]?.jsonPrimitive?.contentOrNull
                ?: paper["summary"]?.jsonPrimitive?.contentOrNull).orEmpty()
            val upvotes = paper["upvotes"]?.jsonPrimitive?.intOrNull
                ?: outer["upvotes"]?.jsonPrimitive?.intOrNull
                ?: 0
            val publishedStr = (outer["publishedAt"]?.jsonPrimitive?.contentOrNull
                ?: paper["publishedAt"]?.jsonPrimitive?.contentOrNull).orEmpty()
            val publishedAtMs = FeedDateParser.parseToEpochMs(publishedStr, nowMs)

            val explicitGhUrl = paper["githubRepo"]?.jsonPrimitive?.contentOrNull
                ?: outer["githubRepo"]?.jsonPrimitive?.contentOrNull
                ?: paper["projectPage"]?.jsonPrimitive?.contentOrNull
            val githubRepo = explicitGhUrl?.let { UrlCanonicalizer.extractGitHubRepo(it) }
                ?: extractFirstGitHubRepoFromText(summary)

            val authorName = runCatching {
                paper["authors"]?.jsonArray?.firstOrNull()?.let { a ->
                    if (a is JsonObject) a["name"]?.jsonPrimitive?.contentOrNull else a.jsonPrimitive.contentOrNull
                }
            }.getOrNull()

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = UrlCanonicalizer.truncateCleanSnippet(summary.ifBlank { title }),
                publishedAtEpochMs = publishedAtMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    hfLikes = upvotes,
                    repoFullName = githubRepo,
                    cveIds = UrlCanonicalizer.extractCveIds("$title $summary"),
                ),
                author = authorName,
                rawTags = listOf("paper", "huggingface"),
            )
        }
        return results
    }
}

class SecurityAdvisoryConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        return when (val response = http.get(source.url, source.etag, source.lastModified)) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = response.message,
            )
            is HttpFetchResponse.Success -> {
                val items = parseSecurityJson(response.body, source, nowMs)
                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = response.etag ?: source.etag,
                    newLastModified = response.lastModified ?: source.lastModified,
                )
            }
        }
    }

    internal fun parseSecurityJson(body: String, source: SourceConfig, nowMs: Long): List<RawItem> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        if (root is JsonObject && root["vulnerabilities"] is JsonArray) {
            return parseCisaKev(root["vulnerabilities"]!!.jsonArray, source, nowMs)
        }
        if (root is JsonObject && root["vulns"] is JsonArray) {
            return parseOsvArray(root["vulns"]!!.jsonArray, source, nowMs)
        }
        if (root is JsonArray) {
            return parseOsvOrGhsaArray(root, source, nowMs)
        }
        return emptyList()
    }

    private fun parseCisaKev(vulns: JsonArray, source: SourceConfig, nowMs: Long): List<RawItem> {
        val parsed = vulns.mapNotNull { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val cveId = obj["cveID"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase()
                ?: return@mapNotNull null
            val vulnName = obj["vulnerabilityName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val vendor = obj["vendorProject"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val product = obj["product"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val description = obj["shortDescription"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val requiredAction = obj["requiredAction"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val dateAdded = obj["dateAdded"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val publishedAtMs = FeedDateParser.parseToEpochMs(dateAdded, nowMs)

            val canonicalUrl = UrlCanonicalizer.canonicalize("https://nvd.nist.gov/vuln/detail/$cveId")
            val title = buildString {
                append(cveId)
                if (vendor.isNotBlank() || product.isNotBlank()) {
                    append(" — ")
                    append(listOf(vendor, product).filter { it.isNotBlank() }.joinToString(" "))
                }
                if (vulnName.isNotBlank()) {
                    append(": ")
                    append(vulnName)
                }
            }
            val snippetRaw = buildString {
                if (description.isNotBlank()) append(description)
                if (requiredAction.isNotBlank()) {
                    if (isNotEmpty()) append(" ")
                    append("Required action: $requiredAction")
                }
            }

            RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = UrlCanonicalizer.truncateCleanSnippet(snippetRaw.ifBlank { title }),
                publishedAtEpochMs = publishedAtMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    isCisaKev = true,
                    cveIds = listOf(cveId),
                ),
                rawTags = listOfNotNull(
                    vendor.takeIf { it.isNotBlank() },
                    product.takeIf { it.isNotBlank() },
                    "cisa-kev",
                ),
            )
        }
        return parsed.sortedByDescending { it.publishedAtEpochMs }.take(MAX_ADVISORIES)
    }

    private fun parseOsvOrGhsaArray(array: JsonArray, source: SourceConfig, nowMs: Long): List<RawItem> {
        return parseOsvArray(array, source, nowMs)
    }

    private fun parseOsvArray(array: JsonArray, source: SourceConfig, nowMs: Long): List<RawItem> {
        val results = mutableListOf<RawItem>()
        for (elem in array.take(MAX_ADVISORIES)) {
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: continue
            val advisoryId = obj["ghsa_id"]?.jsonPrimitive?.contentOrNull
                ?: obj["id"]?.jsonPrimitive?.contentOrNull
                ?: continue
            val summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val details = (obj["details"]?.jsonPrimitive?.contentOrNull
                ?: obj["description"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()

            val htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["url"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: "https://osv.dev/vulnerability/$advisoryId"
            val canonicalUrl = UrlCanonicalizer.canonicalize(htmlUrl)

            val aliases = runCatching {
                obj["aliases"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
            }.getOrNull().orEmpty()
            val explicitCve = obj["cve_id"]?.jsonPrimitive?.contentOrNull
            val cveIds = (
                listOfNotNull(explicitCve) +
                    aliases +
                    UrlCanonicalizer.extractCveIds("$advisoryId $summary $details")
                )
                .flatMap { UrlCanonicalizer.extractCveIds(it) }
                .distinct()

            val cvssScore = runCatching {
                obj["cvss"]?.jsonObject?.get("score")?.jsonPrimitive?.doubleOrNull
            }.getOrNull()

            val publishedStr = (obj["published"]?.jsonPrimitive?.contentOrNull
                ?: obj["published_at"]?.jsonPrimitive?.contentOrNull
                ?: obj["modified"]?.jsonPrimitive?.contentOrNull).orEmpty()
            val publishedAtMs = FeedDateParser.parseToEpochMs(publishedStr, nowMs)

            val title = buildString {
                append(advisoryId)
                if (summary.isNotBlank()) append(": $summary")
            }

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = UrlCanonicalizer.truncateCleanSnippet(details.ifBlank { summary.ifBlank { title } }),
                publishedAtEpochMs = publishedAtMs,
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    cvssScore = cvssScore,
                    cveIds = cveIds,
                ),
                rawTags = listOfNotNull("advisory", advisoryId),
            )
        }
        return results
    }

    companion object {
        private const val MAX_ADVISORIES = 100
    }
}

class CustomSourceConnector(
    private val http: ConditionalHttpClient,
) : FeedConnector {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(source: SourceConfig, nowMs: Long): FeedFetchResult {
        val mapping = source.customMappingJson?.let { raw ->
            runCatching { json.decodeFromString<CustomSourceMapping>(raw) }.getOrNull()
        } ?: CustomSourceMapping()

        return when (val response = http.get(source.url, source.etag, source.lastModified)) {
            is HttpFetchResponse.NotModified -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                notModified = true,
                newEtag = source.etag,
                newLastModified = source.lastModified,
            )
            is HttpFetchResponse.Error -> FeedFetchResult(
                sourceId = source.id,
                items = emptyList(),
                errorMessage = response.message,
            )
            is HttpFetchResponse.Success -> {
                val items = when (source.connectorType) {
                    ConnectorType.CUSTOM_HTML, ConnectorType.HTML_ADAPTER ->
                        parseCustomHtml(response.body, source, mapping, nowMs)
                    else ->
                        parseCustomJson(response.body, source, mapping, nowMs)
                }
                FeedFetchResult(
                    sourceId = source.id,
                    items = items,
                    notModified = false,
                    newEtag = response.etag ?: source.etag,
                    newLastModified = response.lastModified ?: source.lastModified,
                )
            }
        }
    }

    internal fun parseCustomJson(
        body: String,
        source: SourceConfig,
        mapping: CustomSourceMapping,
        nowMs: Long,
    ): List<RawItem> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val itemsElement = if (mapping.itemsPath.isBlank()) root else traverseJsonPath(root, mapping.itemsPath)
        val array = itemsElement as? JsonArray ?: return emptyList()

        val results = mutableListOf<RawItem>()
        for (item in array) {
            val title = traverseJsonPath(item, mapping.titlePath.ifBlank { "title" })
                ?.asStringValue().orEmpty().trim()
            val rawUrl = traverseJsonPath(item, mapping.urlPath.ifBlank { "url" })
                ?.asStringValue().orEmpty().trim()
            if (title.isBlank() || rawUrl.isBlank()) continue

            val canonicalUrl = UrlCanonicalizer.canonicalize(resolveRelativeUrl(rawUrl, source.url))
            val summary = if (mapping.summaryPath.isNotBlank()) {
                traverseJsonPath(item, mapping.summaryPath)?.asStringValue().orEmpty()
            } else {
                traverseJsonPath(item, "summary")?.asStringValue()
                    ?: traverseJsonPath(item, "description")?.asStringValue()
                    ?: ""
            }
            val dateStr = if (mapping.datePath.isNotBlank()) {
                traverseJsonPath(item, mapping.datePath)?.asStringValue().orEmpty()
            } else {
                ""
            }

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = UrlCanonicalizer.truncateCleanSnippet(summary.ifBlank { title }),
                publishedAtEpochMs = FeedDateParser.parseToEpochMs(dateStr, nowMs),
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    cveIds = UrlCanonicalizer.extractCveIds("$title $summary"),
                    repoFullName = UrlCanonicalizer.extractGitHubRepo(canonicalUrl),
                ),
            )
        }
        return results
    }

    internal fun parseCustomHtml(
        body: String,
        source: SourceConfig,
        mapping: CustomSourceMapping,
        nowMs: Long,
    ): List<RawItem> {
        val doc = Jsoup.parse(body, source.url)
        val containerSelector = mapping.itemsPath.ifBlank { "article" }
        val elements = doc.select(containerSelector)
        val results = mutableListOf<RawItem>()

        for (el in elements) {
            val title = if (mapping.titlePath.isNotBlank()) {
                el.selectFirst(mapping.titlePath)?.text().orEmpty().trim()
            } else {
                el.selectFirst("h1, h2, h3, a")?.text().orEmpty().trim()
            }
            val linkEl: Element? = if (mapping.urlPath.isNotBlank()) {
                el.selectFirst(mapping.urlPath)
            } else {
                el.selectFirst("a[href]")
            }
            val rawUrl = if (linkEl != null) {
                linkEl.absUrl("href").ifBlank { linkEl.attr("href") }.trim()
            } else {
                ""
            }
            if (title.isBlank() || rawUrl.isBlank()) continue

            val canonicalUrl = UrlCanonicalizer.canonicalize(resolveRelativeUrl(rawUrl, source.url))
            val summary = if (mapping.summaryPath.isNotBlank()) {
                el.selectFirst(mapping.summaryPath)?.text().orEmpty()
            } else {
                el.selectFirst("p")?.text().orEmpty()
            }
            val dateEl: Element? = if (mapping.datePath.isNotBlank()) {
                el.selectFirst(mapping.datePath)
            } else {
                null
            }
            val dateText = if (dateEl != null) {
                dateEl.attr("datetime").ifBlank { dateEl.text() }
            } else {
                ""
            }

            results += RawItem(
                id = UrlCanonicalizer.sha256("${source.id}|$canonicalUrl"),
                sourceId = source.id,
                sourceName = source.name,
                canonicalUrl = canonicalUrl,
                canonicalUrlHash = UrlCanonicalizer.sha256(canonicalUrl),
                title = title,
                snippet400 = UrlCanonicalizer.truncateCleanSnippet(summary.ifBlank { title }),
                publishedAtEpochMs = FeedDateParser.parseToEpochMs(dateText, nowMs),
                fetchedAtEpochMs = nowMs,
                velocityMetrics = VelocityMetrics(
                    cveIds = UrlCanonicalizer.extractCveIds("$title $summary"),
                    repoFullName = UrlCanonicalizer.extractGitHubRepo(canonicalUrl),
                ),
            )
        }
        return results
    }

    private fun traverseJsonPath(element: JsonElement, path: String): JsonElement? {
        if (path.isBlank()) return element
        var current: JsonElement? = element
        for (segment in path.split('.').filter { it.isNotBlank() }) {
            current = when (val c = current) {
                is JsonObject -> c[segment]
                is JsonArray -> segment.toIntOrNull()?.let { idx -> c.getOrNull(idx) }
                else -> null
            }
            if (current == null) return null
        }
        return current
    }

    private fun JsonElement.asStringValue(): String? = when (this) {
        is JsonPrimitive -> contentOrNull
        else -> null
    }
}

class FeedIngestionClient(
    private val http: ConditionalHttpClient = ConditionalHttpClient(),
) {
    private val rssAtomConnector = RssAtomConnector(http)
    private val hackerNewsConnector = HackerNewsConnector(http)
    private val githubTrendingConnector = GitHubTrendingConnector(http)
    private val openSourceProjectsConnector = OpenSourceProjectsConnector(http)
    private val huggingFaceConnector = HuggingFaceConnector(http)
    private val securityAdvisoryConnector = SecurityAdvisoryConnector(http)
    private val customSourceConnector = CustomSourceConnector(http)

    suspend fun fetchSource(
        source: SourceConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): FeedFetchResult {
        val connector: FeedConnector = resolveConnector(source)
        return connector.fetch(source, nowMs)
    }

    private fun resolveConnector(source: SourceConfig): FeedConnector {
        val lowerId = source.id.lowercase()
        val lowerUrl = source.url.lowercase()

        return when (source.connectorType) {
            ConnectorType.RSS,
            ConnectorType.ATOM,
            ConnectorType.GITHUB_RELEASES,
            -> rssAtomConnector

            ConnectorType.FIREBASE_HN -> hackerNewsConnector

            ConnectorType.CUSTOM_JSON,
            ConnectorType.CUSTOM_HTML,
            -> customSourceConnector

            ConnectorType.HTML_ADAPTER -> when {
                lowerId == "gh_trending_daily" || "github.com/trending" in lowerUrl ->
                    githubTrendingConnector
                "oss_projects" in lowerId ||
                    "opensourceprojects.dev" in lowerUrl ||
                    "ossprojects.dev" in lowerUrl ->
                    openSourceProjectsConnector
                !source.customMappingJson.isNullOrBlank() ->
                    customSourceConnector
                else -> openSourceProjectsConnector
            }

            ConnectorType.JSON_API -> when {
                lowerId.startsWith("hf_") || "huggingface.co/api/" in lowerUrl ->
                    huggingFaceConnector
                lowerId == "cisa_kev" ||
                    lowerId == "osv_dev_advisories" ||
                    "cisa.gov" in lowerUrl ||
                    "osv.dev" in lowerUrl ||
                    "advisories" in lowerUrl ->
                    securityAdvisoryConnector
                !source.customMappingJson.isNullOrBlank() ->
                    customSourceConnector
                else -> securityAdvisoryConnector
            }
        }
    }
}

internal object FeedDateParser {
    private val rfcFormatters = listOf(
        DateTimeFormatter.RFC_1123_DATE_TIME,
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss zzz", Locale.US),
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.US),
        DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss Z", Locale.US),
    )

    private val localDateTimeFormatters = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),
    )

    fun parseToEpochMs(raw: String, fallbackMs: Long): Long {
        val text = raw.trim()
        if (text.isEmpty()) return fallbackMs

        // Try ISO Instant / Offset / Zoned
        runCatching { return Instant.parse(text).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(text).toInstant().toEpochMilli() }

        // Try RFC-822 / RFC-1123 variants
        for (formatter in rfcFormatters) {
            runCatching {
                return ZonedDateTime.parse(text, formatter).toInstant().toEpochMilli()
            }
        }

        // Try local datetime
        for (formatter in localDateTimeFormatters) {
            runCatching {
                return LocalDateTime.parse(text, formatter)
                    .toInstant(ZoneOffset.UTC)
                    .toEpochMilli()
            }
        }

        // Try date-only (e.g. CISA KEV dateAdded: yyyy-MM-dd)
        runCatching {
            return LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        }

        return fallbackMs
    }
}

private val JsonPrimitive.contentOrNull: String?
    get() = if (isString) content else content.takeIf { it != "null" }

private fun resolveRelativeUrl(rawUrl: String, baseUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return trimmed
    }
    if (trimmed.startsWith("//")) {
        return "https:$trimmed"
    }
    return runCatching {
        java.net.URI(baseUrl).resolve(trimmed).toString()
    }.getOrDefault(trimmed)
}

private fun extractFirstGitHubRepoFromHtml(rawHtml: String): String? {
    if (!rawHtml.contains("github.com", ignoreCase = true)) return null
    val doc = Jsoup.parse(rawHtml)
    for (link in doc.select("a[href*=github.com]")) {
        UrlCanonicalizer.extractGitHubRepo(link.attr("href"))?.let { return it }
    }
    return extractFirstGitHubRepoFromText(doc.text())
}

private fun extractFirstGitHubRepoFromText(text: String): String? {
    val match = Regex("https?://(?:www\\.)?github\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
        .find(text) ?: return null
    return UrlCanonicalizer.extractGitHubRepo(match.value)
}
