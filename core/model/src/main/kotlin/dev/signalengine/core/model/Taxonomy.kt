package dev.signalengine.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TechCategory(
    val displayName: String,
    val shortLabel: String,
) {
    OSS_RELEASES("Open-Source Releases & Emerging Repos", "OSS Releases"),
    AI_EDGE("AI, LLMs & Edge Inference", "AI & Edge"),
    LANG_FRAMEWORKS("Languages, Compilers & Frameworks", "Langs & Frameworks"),
    SYSTEMS_CLOUD("Systems, Linux, Cloud & DevOps", "Systems & Cloud"),
    SECURITY_CVE("Security, CVEs & Supply Chain", "Security & CVEs"),
    DATA_DISTRIBUTED("Databases, Data & Distributed Systems", "Data & Distributed"),
    DEVTOOLS_AGENTS("Developer Tools & Agentic Workflows", "DevTools & Agents"),
    HARDWARE_SILICON("Hardware, Silicon & Edge Compute", "Hardware & Silicon");

    companion object {
        fun fromStringOrDefault(value: String?): TechCategory {
            val normalized = value?.trim()?.takeIf { it.isNotEmpty() } ?: return OSS_RELEASES
            return entries.firstOrNull { category ->
                category.name.equals(normalized, ignoreCase = true) ||
                    category.displayName.equals(normalized, ignoreCase = true) ||
                    category.shortLabel.equals(normalized, ignoreCase = true)
            } ?: OSS_RELEASES
        }
    }
}

@Serializable
enum class SignalType(val displayName: String) {
    MAJOR_RELEASE("Major Release"),
    NEW_REPO("New Repo"),
    DEEP_DIVE("Deep Dive"),
    BENCHMARK("Benchmark"),
    CRITICAL_CVE("Critical CVE"),
    RESEARCH("Research");

    companion object {
        fun fromStringOrDefault(value: String?): SignalType {
            val normalized = value?.trim()?.takeIf { it.isNotEmpty() } ?: return DEEP_DIVE
            return entries.firstOrNull { signal ->
                signal.name.equals(normalized, ignoreCase = true) ||
                    signal.displayName.equals(normalized, ignoreCase = true)
            } ?: DEEP_DIVE
        }
    }
}

@Serializable
enum class ConnectorType {
    RSS,
    ATOM,
    JSON_API,
    HTML_ADAPTER,
    FIREBASE_HN,
    GITHUB_RELEASES,
    CUSTOM_JSON,
    CUSTOM_HTML,
}

@Serializable
enum class WatchlistType {
    GITHUB_REPO,
    KEYWORD,
    CVE_ECOSYSTEM,
}

@Serializable
enum class SyncTriggerType {
    SCHEDULED,
    ONDEMAND_FULL,
    ONDEMAND_DELTA,
    ONDEMAND_SCOPED,
}

@Serializable
enum class SyncStatus {
    RUNNING,
    COMPLETED,
    CANCELLED,
    FAILED,
    THERMAL_PAUSED,
}

@Serializable
enum class HardwareDelegate(val displayName: String) {
    AUTO("Auto"),
    GPU("GPU"),
    NPU("NPU"),
    CPU("CPU"),
}

@Serializable
enum class ModelRole(val displayName: String) {
    PRIMARY_SLM("Primary 1B Classifier & Summarizer"),
    FAST_TRIAGE("Ultra-Fast Triage Worker"),
    EMBEDDING("Clustering & Local RAG Embeddings"),
}

@Serializable
enum class ScheduleCadence(
    val hours: Long,
    val label: String,
) {
    EVERY_6H(6L, "Every 6 Hours"),
    EVERY_12H(12L, "Every 12 Hours"),
    EVERY_24H(24L, "Every 24 Hours"),
    CUSTOM(24L, "Custom"),
}
