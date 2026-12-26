package dev.signalengine.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SlmClassificationOutput(
    @SerialName("cluster_id")
    val clusterId: String = "",
    val category: String = "OSS_RELEASES",
    @SerialName("signal_type")
    val signalType: String = "DEEP_DIVE",
    @SerialName("slm_impact_score")
    val slmImpactScore: Int = 5,
    val tags: List<String> = emptyList(),
    @SerialName("clean_headline")
    val cleanHeadline: String = "",
    val takeaway: String = "",
)

object SlmPromptContract {
    val SYSTEM_PROMPT: String = """
        You are SignalEngine's on-device technical intelligence classifier and summarizer.
        Analyze the provided developer news cluster and output ONLY a single valid JSON object matching the schema below.
        Do not wrap the JSON in markdown code fences, and do not emit any commentary before or after the JSON.
        Rules:
        - category MUST be one of: OSS_RELEASES, AI_EDGE, LANG_FRAMEWORKS, SYSTEMS_CLOUD, SECURITY_CVE, DATA_DISTRIBUTED, DEVTOOLS_AGENTS, HARDWARE_SILICON.
        - signal_type MUST be one of: MAJOR_RELEASE, NEW_REPO, DEEP_DIVE, BENCHMARK, CRITICAL_CVE, RESEARCH.
        - slm_impact_score MUST be an integer from 1 to 10 reflecting concrete engineering impact, novelty, or urgency.
        - tags MUST be 2 to 5 concise lowercase technical tags (e.g. ["rust", "compiler", "wasm"]).
        - clean_headline MUST be factual, concise (<= 90 characters), and free of clickbait.
        - takeaway MUST be 1 to 2 crisp engineering sentences grounded strictly in the provided metadata and snippet. Never invent facts, numbers, or versions not present in the input.
    """.trimIndent()

    val JSON_SCHEMA_SPEC: String = """
        {
          "cluster_id": "string",
          "category": "OSS_RELEASES | AI_EDGE | LANG_FRAMEWORKS | SYSTEMS_CLOUD | SECURITY_CVE | DATA_DISTRIBUTED | DEVTOOLS_AGENTS | HARDWARE_SILICON",
          "signal_type": "MAJOR_RELEASE | NEW_REPO | DEEP_DIVE | BENCHMARK | CRITICAL_CVE | RESEARCH",
          "slm_impact_score": "integer (1..10)",
          "tags": ["string"],
          "clean_headline": "string",
          "takeaway": "string"
        }
    """.trimIndent()

    fun buildClusterPrompt(
        clusterId: String,
        title: String,
        sources: List<String>,
        metadata: String,
        snippet: String,
    ): String {
        val sourcesText = if (sources.isEmpty()) "unknown" else sources.joinToString(", ")
        val metadataText = metadata.ifBlank { "none" }
        val snippetText = snippet.ifBlank { title }
        return buildString {
            appendLine("Classify and summarize this technical story cluster into JSON.")
            appendLine("Schema:")
            appendLine(JSON_SCHEMA_SPEC)
            appendLine()
            appendLine("Input:")
            appendLine("cluster_id: $clusterId")
            appendLine("title: $title")
            appendLine("sources: $sourcesText")
            appendLine("metadata: $metadataText")
            appendLine("snippet: $snippetText")
            appendLine()
            append("Output valid JSON only:")
        }
    }
}
