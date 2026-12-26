package dev.signalengine.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import java.security.MessageDigest

object UrlCanonicalizer {
    private val trackingParams = setOf(
        "fbclid",
        "gclid",
        "ref",
        "source",
        "mc_cid",
        "mc_eid",
    )

    private val cveRegex = Regex("CVE-\\d{4}-\\d{4,7}", RegexOption.IGNORE_CASE)

    private val reservedGitHubPaths = setOf(
        "about",
        "apps",
        "blog",
        "collections",
        "contact",
        "customer-stories",
        "enterprise",
        "events",
        "explore",
        "features",
        "issues",
        "login",
        "marketplace",
        "new",
        "notifications",
        "orgs",
        "pricing",
        "pulls",
        "search",
        "security",
        "settings",
        "signup",
        "site",
        "sponsors",
        "team",
        "topics",
        "trending",
        "users",
    )

    private val validGitHubSegment = Regex("^[A-Za-z0-9_.-]+$")

    fun canonicalize(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""

        val parsed = trimmed.toHttpUrlOrNull() ?: return trimmed.substringBefore('#').trimEnd('/')
        val lowerScheme = parsed.scheme.lowercase()
        var lowerHost = parsed.host.lowercase()
        if (lowerHost == "www.github.com") {
            lowerHost = "github.com"
        }

        val cleanSegments = parsed.pathSegments
            .filter { it.isNotEmpty() }
            .toMutableList()

        if (lowerHost == "github.com" && cleanSegments.size >= 2) {
            val owner = cleanSegments[0]
            val repo = cleanSegments[1].removeSuffix(".git")
            if (owner.isNotEmpty() && repo.isNotEmpty() && owner.lowercase() !in reservedGitHubPaths) {
                cleanSegments[1] = repo
            }
        }

        val builder = parsed.newBuilder()
            .scheme(lowerScheme)
            .host(lowerHost)
            .fragment(null)

        // Remove default ports
        val isDefaultPort = (lowerScheme == "http" && parsed.port == 80) ||
            (lowerScheme == "https" && parsed.port == 443)
        if (isDefaultPort) {
            builder.port(if (lowerScheme == "https") 443 else 80)
        }

        // Rebuild path cleanly without trailing slash
        builder.encodedPath("/")
        for (segment in cleanSegments) {
            builder.addPathSegment(segment)
        }

        // Strip tracking query parameters
        val keptParams = mutableListOf<Pair<String, String?>>()
        for (i in 0 until parsed.querySize) {
            val name = parsed.queryParameterName(i)
            val lowerName = name.lowercase()
            if (!lowerName.startsWith("utm_") && lowerName !in trackingParams) {
                keptParams += name to parsed.queryParameterValue(i)
            }
        }
        builder.query(null)
        for ((name, value) in keptParams) {
            builder.addQueryParameter(name, value)
        }

        val built = builder.build().toString()
        return if (cleanSegments.isEmpty() && keptParams.isEmpty()) {
            built.trimEnd('/')
        } else if (keptParams.isEmpty()) {
            built.trimEnd('/')
        } else {
            built
        }
    }

    fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            val i = b.toInt() and 0xff
            if (i < 0x10) hex.append('0')
            hex.append(i.toString(16))
        }
        return hex.toString()
    }

    fun extractGitHubRepo(url: String): String? {
        val parsed = url.trim().toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase()
        if (host != "github.com" && host != "www.github.com") return null

        val segments = parsed.pathSegments.filter { it.isNotBlank() }
        if (segments.size < 2) return null

        val owner = segments[0]
        if (owner.lowercase() in reservedGitHubPaths) return null

        val repo = segments[1].removeSuffix(".git")
        if (owner.isBlank() || repo.isBlank()) return null
        if (!validGitHubSegment.matches(owner) || !validGitHubSegment.matches(repo)) return null

        return "$owner/$repo"
    }

    fun extractCveIds(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return cveRegex.findAll(text)
            .map { it.value.uppercase() }
            .distinct()
            .toList()
    }

    fun truncateCleanSnippet(rawHtmlOrText: String, maxChars: Int = 400): String {
        if (rawHtmlOrText.isBlank() || maxChars <= 0) return ""
        val plain = Jsoup.parse(rawHtmlOrText).text()
            .replace(Regex("\\s+"), " ")
            .trim()
        if (plain.length <= maxChars) return plain
        if (maxChars <= 1) return plain.take(maxChars)
        return plain.take(maxChars - 1).trimEnd() + "…"
    }
}
