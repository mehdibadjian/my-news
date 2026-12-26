package dev.signalengine.core.network

import dev.signalengine.core.model.VelocityMetrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class RepoInspectInfo(
    val repoFullName: String,
    val description: String,
    val primaryLanguage: String?,
    val license: String?,
    val totalStars: Int,
    val starDelta24h: Int,
    val latestReleaseTag: String?,
    val htmlUrl: String,
    val cloneUrl: String,
    val fetchedLive: Boolean,
)

class GitHubRepoInspector(
    private val http: ConditionalHttpClient = ConditionalHttpClient(),
) {
    private var apiBaseUrl: String = DEFAULT_GITHUB_API_BASE

    internal constructor(
        http: ConditionalHttpClient,
        apiBaseUrl: String,
    ) : this(http) {
        this.apiBaseUrl = apiBaseUrl.trimEnd('/')
    }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun inspect(
        repoFullName: String,
        fallbackMetrics: VelocityMetrics = VelocityMetrics(),
    ): RepoInspectInfo {
        val cleanRepo = normalizeRepoFullName(repoFullName)
        if (cleanRepo == null) {
            return fallbackInfo(repoFullName.trim(), fallbackMetrics)
        }

        val repoResponse = http.get("$apiBaseUrl/repos/$cleanRepo")
        if (repoResponse !is HttpFetchResponse.Success) {
            return fallbackInfo(cleanRepo, fallbackMetrics)
        }

        return try {
            val obj = json.parseToJsonElement(repoResponse.body).jsonObject
            val description = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val primaryLanguage = obj["language"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: fallbackMetrics.primaryLanguage
            val licenseObj = runCatching { obj["license"]?.jsonObject }.getOrNull()
            val license = licenseObj?.get("spdx_id")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() && it != "NOASSERTION" }
                ?: licenseObj?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: fallbackMetrics.license
            val totalStars = obj["stargazers_count"]?.jsonPrimitive?.intOrNull
                ?: fallbackMetrics.githubStars
            val htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull
                ?: "https://github.com/$cleanRepo"
            val cloneUrl = obj["clone_url"]?.jsonPrimitive?.contentOrNull
                ?: "https://github.com/$cleanRepo.git"

            val latestReleaseTag = fetchLatestReleaseTag(cleanRepo)
                ?: fallbackMetrics.latestReleaseTag

            RepoInspectInfo(
                repoFullName = obj["full_name"]?.jsonPrimitive?.contentOrNull ?: cleanRepo,
                description = description,
                primaryLanguage = primaryLanguage,
                license = license,
                totalStars = totalStars,
                starDelta24h = fallbackMetrics.githubStarDelta24h,
                latestReleaseTag = latestReleaseTag,
                htmlUrl = htmlUrl,
                cloneUrl = cloneUrl,
                fetchedLive = true,
            )
        } catch (_: Exception) {
            fallbackInfo(cleanRepo, fallbackMetrics)
        }
    }

    private suspend fun fetchLatestReleaseTag(cleanRepo: String): String? {
        val relResponse = http.get("$apiBaseUrl/repos/$cleanRepo/releases/latest")
        if (relResponse !is HttpFetchResponse.Success) return null
        return runCatching {
            val relObj = json.parseToJsonElement(relResponse.body).jsonObject
            relObj["tag_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun normalizeRepoFullName(input: String): String? {
        val trimmed = input.trim().trim('/')
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return UrlCanonicalizer.extractGitHubRepo(trimmed)
        }
        val parts = trimmed.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        if (owner.isBlank() || repo.isBlank()) return null
        return "$owner/$repo"
    }

    private fun fallbackInfo(
        repoFullName: String,
        fallbackMetrics: VelocityMetrics,
    ): RepoInspectInfo = RepoInspectInfo(
        repoFullName = repoFullName,
        description = "",
        primaryLanguage = fallbackMetrics.primaryLanguage,
        license = fallbackMetrics.license,
        totalStars = fallbackMetrics.githubStars,
        starDelta24h = fallbackMetrics.githubStarDelta24h,
        latestReleaseTag = fallbackMetrics.latestReleaseTag,
        htmlUrl = if (repoFullName.isNotBlank()) "https://github.com/$repoFullName" else "",
        cloneUrl = if (repoFullName.isNotBlank()) "https://github.com/$repoFullName.git" else "",
        fetchedLive = false,
    )

    private val kotlinx.serialization.json.JsonPrimitive.contentOrNull: String?
        get() = if (isString) content else content.takeIf { it != "null" }

    companion object {
        private const val DEFAULT_GITHUB_API_BASE = "https://api.github.com"
    }
}
