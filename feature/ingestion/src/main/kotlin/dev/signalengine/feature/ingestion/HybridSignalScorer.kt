package dev.signalengine.feature.ingestion

import dev.signalengine.core.model.ScoreBreakdown
import dev.signalengine.core.model.VelocityMetrics
import dev.signalengine.core.model.WatchlistEntry
import dev.signalengine.core.model.WatchlistType
import java.util.Locale
import kotlin.math.ln
import kotlin.math.min

object HybridSignalScorer {

    private const val WEIGHT_CORROBORATION = 0.30
    private const val WEIGHT_VELOCITY = 0.25
    private const val WEIGHT_SLM_IMPACT = 0.30
    private const val WEIGHT_USER_AFFINITY = 0.15
    private const val CRITICAL_BONUS_POINTS = 15.0
    private const val CRITICAL_CVSS_THRESHOLD = 8.5

    fun score(
        sourceCount: Int,
        sourceTrustWeights: List<Double>,
        metrics: VelocityMetrics,
        slmImpactScore: Int,
        title: String,
        snippet: String,
        tags: List<String>,
        watchlist: List<WatchlistEntry>,
    ): ScoreBreakdown {
        val corroboration = computeCorroborationScore(sourceCount)
        val velocity = computeVelocityScore(metrics)
        val slmImpact = computeSlmImpactScore(slmImpactScore)
        val (affinity, matchedEntries) = computeUserAffinityScore(
            sourceTrustWeights = sourceTrustWeights,
            metrics = metrics,
            title = title,
            snippet = snippet,
            tags = tags,
            watchlist = watchlist,
        )
        val criticalBonus = if (metrics.isCisaKev || (metrics.cvssScore ?: 0.0) >= CRITICAL_CVSS_THRESHOLD) {
            CRITICAL_BONUS_POINTS
        } else {
            0.0
        }

        val rawFinal = (
            WEIGHT_CORROBORATION * corroboration +
                WEIGHT_VELOCITY * velocity +
                WEIGHT_SLM_IMPACT * slmImpact +
                WEIGHT_USER_AFFINITY * affinity +
                criticalBonus
            )
        val finalScore = rawFinal.coerceIn(0.0, 100.0)

        val reasoning = buildString {
            append("corroboration=${sourceCount.coerceAtLeast(0).coerceAtMost(4)}/4 (${corroboration.toInt()})")
            append(", velocity=${velocity.toInt()}")
            append(", impact=${slmImpactScore.coerceIn(1, 10)}/10 (${slmImpact.toInt()})")
            append(", affinity=${affinity.toInt()}")
            if (matchedEntries.isNotEmpty()) {
                append(" [watchlist: ${matchedEntries.joinToString(", ")}]")
            }
            if (criticalBonus > 0.0) {
                append(", critical=+${criticalBonus.toInt()}")
            }
        }

        return ScoreBreakdown(
            corroborationScore = corroboration,
            velocityScore = velocity,
            slmImpactScore = slmImpact,
            userAffinityScore = affinity,
            criticalBonus = criticalBonus,
            finalScore = finalScore,
            reasoning = reasoning,
        )
    }

    internal fun computeCorroborationScore(sourceCount: Int): Double {
        val bounded = min(sourceCount.coerceAtLeast(0), 4)
        return (bounded / 4.0) * 100.0
    }

    internal fun computeVelocityScore(metrics: VelocityMetrics): Double {
        val deltaNorm = logNormalize(metrics.githubStarDelta24h, saturationPoint = 1_000.0)
        val starsNorm = logNormalize(metrics.githubStars, saturationPoint = 30_000.0) * 0.65
        val hnNorm = logNormalize(metrics.hnScore, saturationPoint = 500.0)
        val hfNorm = logNormalize(metrics.hfLikes, saturationPoint = 300.0)

        // Smooth noisy-OR combination keeps each platform signal meaningful without saturating prematurely.
        val combined = 1.0 - (1.0 - deltaNorm) * (1.0 - starsNorm) * (1.0 - hnNorm) * (1.0 - hfNorm)
        return (combined * 100.0).coerceIn(0.0, 100.0)
    }

    internal fun computeSlmImpactScore(slmImpactScore: Int): Double {
        return (slmImpactScore.coerceIn(1, 10) / 10.0) * 100.0
    }

    private fun computeUserAffinityScore(
        sourceTrustWeights: List<Double>,
        metrics: VelocityMetrics,
        title: String,
        snippet: String,
        tags: List<String>,
        watchlist: List<WatchlistEntry>,
    ): Pair<Double, List<String>> {
        val validWeights = sourceTrustWeights.filter { it.isFinite() && it > 0.0 }
        val avgTrust = if (validWeights.isEmpty()) 1.0 else validWeights.average()
        // Map typical source trustWeight (0.8..1.5) smoothly to 0..60 baseline affinity.
        val trustBaseline = ((avgTrust / 1.5) * 60.0).coerceIn(0.0, 60.0)

        if (watchlist.isEmpty()) {
            return trustBaseline to emptyList()
        }

        val searchableText = buildString {
            append(title).append(' ')
            append(snippet).append(' ')
            if (tags.isNotEmpty()) append(tags.joinToString(" ")).append(' ')
            metrics.primaryLanguage?.let { append(it).append(' ') }
            metrics.repoFullName?.let { append(it).append(' ') }
            if (metrics.cveIds.isNotEmpty()) append(metrics.cveIds.joinToString(" "))
        }.lowercase(Locale.ROOT)

        val normalizedRepo = metrics.repoFullName?.trim()?.lowercase(Locale.ROOT)
        val normalizedTags = tags.map { it.trim().lowercase(Locale.ROOT) }.toSet()
        val normalizedCves = metrics.cveIds.map { it.trim().lowercase(Locale.ROOT) }

        var watchlistBoost = 0.0
        val matchedLabels = mutableListOf<String>()

        for (entry in watchlist) {
            val needle = entry.value.trim().lowercase(Locale.ROOT)
            if (needle.isEmpty()) continue

            val matched = when (entry.type) {
                WatchlistType.GITHUB_REPO -> {
                    normalizedRepo == needle ||
                        (normalizedRepo != null && normalizedRepo.endsWith("/$needle")) ||
                        searchableText.contains(needle)
                }
                WatchlistType.KEYWORD -> {
                    needle in normalizedTags || containsTerm(searchableText, needle)
                }
                WatchlistType.CVE_ECOSYSTEM -> {
                    normalizedCves.any { it == needle || it.startsWith(needle) } ||
                        containsTerm(searchableText, needle)
                }
            }

            if (matched) {
                val weightMultiplier = entry.boostWeight.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.5, 3.0) ?: 1.5
                watchlistBoost += 25.0 * weightMultiplier
                matchedLabels += entry.value.trim()
            }
        }

        val totalAffinity = (trustBaseline + watchlistBoost).coerceIn(0.0, 100.0)
        return totalAffinity to matchedLabels.distinct()
    }

    private fun logNormalize(value: Int, saturationPoint: Double): Double {
        if (value <= 0 || saturationPoint <= 0.0) return 0.0
        return (ln(1.0 + value.toDouble()) / ln(1.0 + saturationPoint)).coerceIn(0.0, 1.0)
    }

    private fun containsTerm(haystackLower: String, needleLower: String): Boolean {
        if (needleLower.length <= 3 && needleLower.all { it.isLetterOrDigit() }) {
            return Regex("\\b${Regex.escape(needleLower)}\\b").containsMatchIn(haystackLower)
        }
        return haystackLower.contains(needleLower)
    }
}
