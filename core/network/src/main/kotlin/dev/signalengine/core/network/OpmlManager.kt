package dev.signalengine.core.network

import dev.signalengine.core.model.ConnectorType
import dev.signalengine.core.model.SourceConfig
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object OpmlManager {

    private val tierLabels = mapOf(
        1 to "Tier 1: OSS Discovery & Releases",
        2 to "Tier 2: Engineering Aggregators",
        3 to "Tier 3: Systems & Engineering Blogs",
        4 to "Tier 4: Research Papers & Benchmarks",
        5 to "Tier 5: Security & CVEs",
    )

    fun parseOpml(opmlXml: String): List<SourceConfig> {
        if (opmlXml.isBlank()) return emptyList()

        val doc = Jsoup.parse(opmlXml, "", Parser.xmlParser())
        val outlines = doc.select("outline[xmlUrl], outline[xmlurl]")
        val seenUrls = linkedSetOf<String>()
        val result = mutableListOf<SourceConfig>()

        for (outline in outlines) {
            val rawXmlUrl = outline.attr("xmlUrl")
                .ifBlank { outline.attr("xmlurl") }
                .trim()
            if (rawXmlUrl.isBlank()) continue

            val canonical = UrlCanonicalizer.canonicalize(rawXmlUrl)
            if (canonical.isBlank() || !seenUrls.add(canonical)) continue

            val title = outline.attr("title").trim()
                .ifBlank { outline.attr("text").trim() }
                .ifBlank { canonical }

            val parentCategoryText = findParentCategoryLabel(outline)
            val explicitTier = outline.attr("tier").toIntOrNull()
                ?: extractTierFromLabel(parentCategoryText)
            val tier = explicitTier?.coerceIn(1, 5)
                ?: inferTier(title = title, url = canonical, categoryLabel = parentCategoryText)

            val connectorType = inferConnectorType(
                rawType = outline.attr("type").trim(),
                explicitConnector = outline.attr("connectorType").trim(),
                url = canonical,
            )

            val trustWeight = outline.attr("trustWeight").toDoubleOrNull()
                ?.coerceIn(0.1, 3.0)
                ?: defaultTrustWeightForTier(tier)

            val idAttr = outline.attr("id").trim()
            val id = if (idAttr.isNotBlank()) {
                idAttr
            } else {
                val slug = title.lowercase()
                    .replace(Regex("[^a-z0-9]+"), "_")
                    .trim('_')
                    .take(24)
                    .ifBlank { "feed" }
                "opml_${slug}_${UrlCanonicalizer.sha256(canonical).take(6)}"
            }

            result += SourceConfig(
                id = id,
                name = title,
                tier = tier,
                url = rawXmlUrl,
                connectorType = connectorType,
                trustWeight = trustWeight,
                enabled = outline.attr("enabled").takeIf { it.isNotBlank() }?.toBooleanStrictOrNull() ?: true,
            )
        }

        return result
    }

    fun exportOpml(sources: List<SourceConfig>): String {
        val grouped = sources.groupBy { it.tier.coerceIn(1, 5) }.toSortedMap()
        val nowRfc = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC))

        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<opml version="2.0">""")
        sb.appendLine("""  <head>""")
        sb.appendLine("""    <title>SignalEngine Feed Subscriptions</title>""")
        sb.appendLine("""    <dateCreated>${escapeXml(nowRfc)}</dateCreated>""")
        sb.appendLine("""  </head>""")
        sb.appendLine("""  <body>""")

        for ((tier, tierSources) in grouped) {
            val groupLabel = tierLabels[tier] ?: "Tier $tier"
            sb.appendLine(
                """    <outline text="${escapeXml(groupLabel)}" title="${escapeXml(groupLabel)}">""",
            )
            for (source in tierSources) {
                val opmlType = when (source.connectorType) {
                    ConnectorType.ATOM -> "atom"
                    ConnectorType.RSS, ConnectorType.GITHUB_RELEASES -> "rss"
                    else -> "rss"
                }
                sb.append("      <outline")
                sb.append(""" type="${escapeXml(opmlType)}"""")
                sb.append(""" text="${escapeXml(source.name)}"""")
                sb.append(""" title="${escapeXml(source.name)}"""")
                sb.append(""" xmlUrl="${escapeXml(source.url)}"""")
                sb.append(""" id="${escapeXml(source.id)}"""")
                sb.append(""" tier="${source.tier}"""")
                sb.append(""" connectorType="${escapeXml(source.connectorType.name)}"""")
                sb.append(""" trustWeight="${source.trustWeight}"""")
                sb.append(""" enabled="${source.enabled}"""")
                sb.appendLine(" />")
            }
            sb.appendLine("""    </outline>""")
        }

        sb.appendLine("""  </body>""")
        sb.append("""</opml>""")
        return sb.toString()
    }

    private fun findParentCategoryLabel(outline: Element): String {
        val parent = outline.parent() ?: return ""
        if (!parent.tagName().equals("outline", ignoreCase = true)) return ""
        return parent.attr("title").ifBlank { parent.attr("text") }.trim()
    }

    private fun extractTierFromLabel(label: String): Int? {
        if (label.isBlank()) return null
        val match = Regex("Tier\\s*(\\d)", RegexOption.IGNORE_CASE).find(label)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun inferTier(title: String, url: String, categoryLabel: String): Int {
        val combined = "$title $url $categoryLabel".lowercase()
        return when {
            "security" in combined || "cve" in combined || "cisa" in combined ||
                "advisory" in combined || "projectzero" in combined || "osv" in combined -> 5
            "arxiv" in combined || "paper" in combined || "research" in combined ||
                "benchmark" in combined -> 4
            "github.com" in combined && "/releases" in combined -> 1
            "oss" in combined || "trending" in combined || "huggingface" in combined -> 1
            "news.ycombinator" in combined || "hacker-news" in combined ||
                "lobste.rs" in combined || "reddit.com" in combined -> 2
            else -> 3
        }
    }

    private fun inferConnectorType(
        rawType: String,
        explicitConnector: String,
        url: String,
    ): ConnectorType {
        if (explicitConnector.isNotBlank()) {
            ConnectorType.entries.firstOrNull {
                it.name.equals(explicitConnector, ignoreCase = true)
            }?.let { return it }
        }
        val lowerUrl = url.lowercase()
        return when {
            "github.com/" in lowerUrl && "/releases" in lowerUrl -> ConnectorType.GITHUB_RELEASES
            rawType.equals("atom", ignoreCase = true) || "atom" in lowerUrl -> ConnectorType.ATOM
            "hacker-news.firebaseio.com" in lowerUrl -> ConnectorType.FIREBASE_HN
            else -> ConnectorType.RSS
        }
    }

    private fun defaultTrustWeightForTier(tier: Int): Double = when (tier) {
        1 -> 1.20
        2 -> 1.10
        3 -> 1.15
        4 -> 1.05
        5 -> 1.30
        else -> 1.00
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
