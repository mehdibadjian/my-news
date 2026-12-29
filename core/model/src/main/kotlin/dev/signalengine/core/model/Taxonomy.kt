package dev.signalengine.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TechCategory(
    val displayName: String,
    val shortLabel: String,
    val description: String = "",
) {
    OSS_RELEASES(
        displayName = "Open-Source Releases & Emerging Repos",
        shortLabel = "OSS & Repos",
        description = "Trending GitHub repos, major OSS releases, changelogs, and self-hosted tools",
    ),
    AI_EDGE(
        displayName = "AI, LLMs & Machine Learning",
        shortLabel = "AI & ML",
        description = "Foundation models, open weights, inference engines, fine-tuning, and multimodal AI",
    ),
    DEVTOOLS_AGENTS(
        displayName = "Developer Tools, CLIs & Coding Agents",
        shortLabel = "DevTools & Agents",
        description = "Coding agents, MCP servers, IDEs, terminals, CI/CD, and engineering productivity",
    ),
    LANG_FRAMEWORKS(
        displayName = "Languages, Compilers & Runtimes",
        shortLabel = "Langs & Compilers",
        description = "Rust, Go, Python, Kotlin, Zig, C++, LLVM, WebAssembly, and type systems",
    ),
    WEB_FRONTEND(
        displayName = "Web, Browsers, TypeScript & UI",
        shortLabel = "Web & Frontend",
        description = "Browser engines, React, Next.js, TypeScript, CSS, WebGPU, and web standards",
    ),
    MOBILE_CLIENT(
        displayName = "Android, iOS & Cross-Platform Mobile",
        shortLabel = "Mobile",
        description = "Android, Jetpack Compose, Swift, iOS, Flutter, React Native, and mobile SDKs",
    ),
    SYSTEMS_CLOUD(
        displayName = "Linux, Kernel, OS & Low-Level Systems",
        shortLabel = "Linux & Systems",
        description = "Linux kernel, eBPF, filesystems, io_uring, virtualization, and OS internals",
    ),
    CLOUD_INFRA(
        displayName = "Cloud, Kubernetes & Networking",
        shortLabel = "Cloud & K8s",
        description = "Kubernetes, containers, AWS/GCP/Cloudflare, Terraform, DNS, QUIC, and SRE",
    ),
    DATA_DISTRIBUTED(
        displayName = "Databases, Data & Distributed Systems",
        shortLabel = "Databases & Data",
        description = "PostgreSQL, SQLite, DuckDB, ClickHouse, Kafka, Parquet, Raft, and storage engines",
    ),
    SECURITY_CVE(
        displayName = "Security, CVEs & Privacy",
        shortLabel = "Security & CVEs",
        description = "CISA KEV alerts, zero-days, supply-chain advisories, cryptography, and postmortems",
    ),
    HARDWARE_SILICON(
        displayName = "Hardware, Chips, Silicon & Robotics",
        shortLabel = "Hardware & Chips",
        description = "GPUs, NPUs, RISC-V, ARM, Apple Silicon, benchmarks, embedded boards, and robotics",
    ),
    RESEARCH_SCIENCE(
        displayName = "Research Papers, Benchmarks & Deep Dives",
        shortLabel = "Papers & Research",
        description = "Hugging Face Daily Papers, arXiv preprints, evaluations, and architecture studies",
    );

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
