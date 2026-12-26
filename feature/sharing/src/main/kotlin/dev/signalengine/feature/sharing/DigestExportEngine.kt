package dev.signalengine.feature.sharing

import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.TechCategory
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class DigestJsonSnapshot(
    val digestDate: String,
    val window: String = "24h",
    val modelId: String,
    val itemCount: Int,
    val clusters: List<StoryCluster>,
)

object DigestExportEngine {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun formatMessaging(
        clusters: List<StoryCluster>,
        title: String = "24h Tech & OSS Signal",
    ): String {
        val sb = StringBuilder()
        sb.appendLine("*$title*")
        if (clusters.isEmpty()) {
            sb.appendLine("_No high-signal items in this scope._")
            return sb.toString().trimEnd()
        }

        val grouped = groupByCategoryOrdered(clusters)
        grouped.forEach { (category, items) ->
            sb.appendLine()
            sb.appendLine("*[${category.displayName}]*")
            items.forEach { cluster ->
                val takeawayLine = normalizeSingleLine(cluster.takeaway)
                sb.appendLine("• *${cluster.cleanHeadline.trim()}*")
                sb.appendLine("  [${cluster.signalType.displayName}] • Score ${formatScore(cluster.finalScore)} • ${formatSourcesLabel(cluster.sourceCount)}")
                if (takeawayLine.isNotEmpty()) {
                    sb.appendLine("  $takeawayLine")
                }
                sb.appendLine("  ${cluster.canonicalUrl}")
            }
        }

        sb.appendLine()
        sb.append("_Generated 100% On-Device • Signal Engine_")
        return sb.toString().trimEnd()
    }

    fun formatSingleStoryMessaging(cluster: StoryCluster): String {
        val sb = StringBuilder()
        sb.appendLine("*${cluster.cleanHeadline.trim()}*")
        sb.appendLine(
            "${cluster.primaryCategory.shortLabel} • [${cluster.signalType.displayName}] • Score ${formatScore(cluster.finalScore)}"
        )

        val takeawayLine = normalizeSingleLine(cluster.takeaway)
        if (takeawayLine.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine(takeawayLine)
        }

        cluster.velocityMetrics.repoFullName?.takeIf { it.isNotBlank() }?.let { repo ->
            sb.appendLine("Repo: https://github.com/$repo")
        }

        val formattedTags = formatHashTags(cluster.tags)
        if (formattedTags.isNotEmpty()) {
            sb.appendLine(formattedTags)
        }

        sb.appendLine(cluster.canonicalUrl)
        return sb.toString().trimEnd()
    }

    fun formatMarkdown(
        clusters: List<StoryCluster>,
        digestDate: String,
        modelId: String,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("---")
        sb.appendLine("date: ${escapeYamlScalar(digestDate)}")
        sb.appendLine("window: 24h")
        sb.appendLine("model: ${escapeYamlScalar(modelId)}")
        sb.appendLine("item_count: ${clusters.size}")
        sb.appendLine("---")
        sb.appendLine()
        sb.appendLine("# Tech & OSS Signal Digest ($digestDate)")

        if (clusters.isEmpty()) {
            sb.appendLine()
            sb.appendLine("_No high-signal items matched this export scope._")
            return sb.toString().trimEnd() + "\n"
        }

        val grouped = groupByCategoryOrdered(clusters)
        grouped.forEach { (category, items) ->
            sb.appendLine()
            sb.appendLine("## ${category.displayName}")
            items.forEach { cluster ->
                sb.appendLine()
                sb.appendLine("### [${cluster.cleanHeadline.trim()}](${cluster.canonicalUrl})")
                sb.appendLine(
                    "- **Signal:** ${cluster.signalType.displayName} | **Score:** ${formatScore(cluster.finalScore)} | **Sources:** ${cluster.sourceCount}"
                )

                val repoFullName = cluster.velocityMetrics.repoFullName?.takeIf { it.isNotBlank() }
                if (repoFullName != null) {
                    sb.appendLine("- **Repo:** [$repoFullName](https://github.com/$repoFullName)")
                }
                sb.appendLine("- **Link:** ${cluster.canonicalUrl}")

                val takeaway = cluster.takeaway.trim()
                if (takeaway.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine("> $takeaway")
                }

                val hashTags = formatHashTags(cluster.tags)
                if (hashTags.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine(hashTags)
                }
            }
        }

        return sb.toString().trimEnd() + "\n"
    }

    fun formatJson(
        clusters: List<StoryCluster>,
        digestDate: String,
        modelId: String,
    ): String {
        val snapshot = DigestJsonSnapshot(
            digestDate = digestDate,
            window = "24h",
            modelId = modelId,
            itemCount = clusters.size,
            clusters = clusters,
        )
        return prettyJson.encodeToString(snapshot)
    }

    fun filterScope(
        allClusters: List<StoryCluster>,
        category: TechCategory? = null,
        topN: Int? = null,
    ): List<StoryCluster> {
        if (topN != null && topN <= 0) return emptyList()

        val filtered = if (category == null) {
            allClusters
        } else {
            allClusters.filter { it.primaryCategory == category }
        }

        val sorted = filtered.sortedByDescending { it.finalScore }
        return if (topN != null) {
            sorted.take(topN)
        } else {
            sorted
        }
    }

    private fun groupByCategoryOrdered(
        clusters: List<StoryCluster>,
    ): List<Pair<TechCategory, List<StoryCluster>>> {
        val byCategory = clusters.groupBy { it.primaryCategory }
        return TechCategory.entries.mapNotNull { category ->
            val items = byCategory[category]?.sortedByDescending { it.finalScore }
            if (items.isNullOrEmpty()) null else category to items
        }
    }

    private fun normalizeSingleLine(text: String): String =
        text.replace(Regex("\\s+"), " ").trim()

    private fun formatScore(score: Double): String =
        String.format(Locale.US, "%.1f", score)

    private fun formatSourcesLabel(count: Int): String =
        if (count == 1) "1 source" else "$count sources"

    private fun formatHashTags(tags: List<String>): String =
        tags.asSequence()
            .map { it.trim().removePrefix("#").replace(Regex("\\s+"), "-") }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" ") { "#$it" }

    private fun escapeYamlScalar(value: String): String {
        val trimmed = value.trim()
        val needsQuotes = trimmed.isEmpty() ||
            trimmed.contains(':') ||
            trimmed.contains('#') ||
            trimmed.contains('\n') ||
            trimmed.startsWith("\"") ||
            trimmed.startsWith("'")
        return if (needsQuotes) {
            "\"${trimmed.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        } else {
            trimmed
        }
    }
}
