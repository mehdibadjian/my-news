package dev.signalengine.core.aiedge

import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.SlmClassificationOutput
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.roundToInt

object StructuredJsonValidator {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun parseOrNull(
        rawOutput: String,
        fallbackClusterId: String,
    ): SlmClassificationOutput? {
        val candidateJson = extractJsonObject(rawOutput) ?: return null
        val rootObj = runCatching {
            json.parseToJsonElement(candidateJson).jsonObject
        }.getOrNull() ?: return null

        val clusterId = rootObj.stringOrNull("cluster_id")
            ?.takeIf { it.isNotBlank() }
            ?: fallbackClusterId

        val category = TechCategory.fromStringOrDefault(rootObj.stringOrNull("category")).name
        val signalType = SignalType.fromStringOrDefault(rootObj.stringOrNull("signal_type")).name

        val rawImpact = rootObj["slm_impact_score"]?.let { elem ->
            val prim = elem as? JsonPrimitive
            prim?.intOrNull
                ?: prim?.contentOrNull?.toDoubleOrNull()?.roundToInt()
        } ?: 5
        val slmImpactScore = rawImpact.coerceIn(1, 10)

        val tags = rootObj["tags"]?.let { elem ->
            runCatching {
                elem.jsonArray.mapNotNull { item ->
                    (item as? JsonPrimitive)?.contentOrNull
                        ?.trim()
                        ?.lowercase(Locale.ROOT)
                        ?.takeIf { it.isNotBlank() }
                }
            }.getOrNull()
        }.orEmpty()
            .distinct()
            .take(5)

        val rawHeadline = rootObj.stringOrNull("clean_headline")?.trim().orEmpty()
        val rawTakeaway = rootObj.stringOrNull("takeaway")?.trim().orEmpty()

        if (rawHeadline.isBlank() && rawTakeaway.isBlank()) {
            return null
        }

        val cleanHeadline = capWords(
            text = rawHeadline.ifBlank { rawTakeaway },
            maxWords = 14,
        )
        val takeaway = capWords(
            text = rawTakeaway.ifBlank { cleanHeadline },
            maxWords = 28,
        )

        return SlmClassificationOutput(
            clusterId = clusterId,
            category = category,
            signalType = signalType,
            slmImpactScore = slmImpactScore,
            tags = tags,
            cleanHeadline = cleanHeadline,
            takeaway = takeaway,
        )
    }

    internal fun extractJsonObject(raw: String): String? {
        if (raw.isBlank()) return null

        // Strip common markdown fence markers if present, then perform balanced brace scan.
        val trimmed = raw.trim()
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false

        for (i in trimmed.indices) {
            val c = trimmed[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                continue
            }

            when (c) {
                '"' -> if (start >= 0) inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            return trimmed.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    internal fun capWords(text: String, maxWords: Int): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size <= maxWords) return words.joinToString(" ")
        return words.take(maxWords).joinToString(" ")
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}

object DeterministicFallbackClassifier {

    private val CATEGORY_KEYWORDS: Map<TechCategory, List<String>> = mapOf(
        TechCategory.SECURITY_CVE to listOf(
            "cve-", "cve", "cvss", "cisa", "kev", "vulnerability", "exploit", "zero-day", "0-day",
            "rce", "xss", "ssrf", "sqli", "privilege escalation", "supply chain", "advisory",
            "backdoor", "malware", "auth bypass", "sandbox escape", "memory corruption", "security",
        ),
        TechCategory.AI_EDGE to listOf(
            "llm", "gpt", "gemma", "qwen", "llama", "claude", "mistral", "deepseek", "transformer",
            "diffusion", "inference", "quantization", "int4", "gguf", "litert", "onnx", "vllm",
            "ollama", "huggingface", "hugging face", "embedding", "rag", "fine-tuning", "finetuning",
            "multimodal", "token", "weights", "neural", "benchmarking llm", "edge ai", "slm",
        ),
        TechCategory.DEVTOOLS_AGENTS to listOf(
            "agent", "agentic", "mcp", "model context protocol", "copilot", "cursor", "windsurf",
            "ide", "cli", "linter", "formatter", "debugger", "sdk", "devtools", "developer tool",
            "github action", "ci/cd", "workflow", "lsp", "tree-sitter", "terminal", "code review",
        ),
        TechCategory.HARDWARE_SILICON to listOf(
            "silicon", "chip", "soc", "risc-v", "riscv", "arm64", "snapdragon", "apple silicon",
            "blackwell", "nvidia", "cuda", "tpu", "npu", "fpga", "hardware", "wafer", "tsmc",
            "pcie", "memory bandwidth", "hbm", "microarchitecture", "cpu", "gpu",
        ),
        TechCategory.DATA_DISTRIBUTED to listOf(
            "postgres", "postgresql", "sqlite", "duckdb", "clickhouse", "redis", "kafka", "spark",
            "iceberg", "parquet", "raft", "paxos", "consensus", "distributed", "database", "sql",
            "storage engine", "lsm", "b-tree", "vector db", "sharding", "replication", "olap",
        ),
        TechCategory.LANG_FRAMEWORKS to listOf(
            "rust", "zig", "golang", "kotlin", "swift", "typescript", "python", "java", "c++",
            "cpp", "compiler", "llvm", "wasm", "webassembly", "cargo", "gradle", "next.js",
            "react", "compose", "framework", "runtime", "garbage collector", "type system", "borrow checker",
        ),
        TechCategory.SYSTEMS_CLOUD to listOf(
            "linux", "kernel", "ebpf", "kubernetes", "k8s", "docker", "container", "systemd",
            "cloud", "aws", "gcp", "azure", "terraform", "networking", "tcp", "quic", "http/3",
            "io_uring", "virtualization", "qemu", "microvm", "devops", "sre", "observability",
        ),
        TechCategory.OSS_RELEASES to listOf(
            "open-source", "open source", "github", "release", "released", "repository", "repo",
            "license", "mit license", "apache-2.0", "changelog", "milestone", "v1.", "v2.", "v3.",
        ),
    )

    private val KNOWN_TAGS: List<String> = listOf(
        "rust", "go", "kotlin", "python", "zig", "typescript", "swift", "java", "c++",
        "linux", "kernel", "ebpf", "k8s", "kubernetes", "docker", "wasm", "llvm",
        "llm", "gemma", "qwen", "llama", "litert", "onnx", "rag", "quantization", "int4",
        "mcp", "agent", "cli", "sdk", "cve", "security", "cisa", "supply-chain",
        "postgres", "sqlite", "duckdb", "clickhouse", "redis", "kafka", "iceberg", "raft",
        "cuda", "npu", "gpu", "riscv", "arm64", "silicon", "android", "compose", "github",
    )

    private val CLICKBAIT_PREFIXES = listOf(
        "show hn:", "ask hn:", "tell hn:", "launch hn:", "[pdf]", "[video]",
        "breaking:", "exclusive:", "urgent:", "new:", "psa:",
    )

    fun classify(
        clusterId: String,
        title: String,
        snippet: String,
        sources: List<String>,
        metrics: VelocityMetrics,
    ): SlmClassificationOutput {
        val combined = buildString {
            append(title).append(' ')
            append(snippet).append(' ')
            append(sources.joinToString(" ")).append(' ')
            metrics.repoFullName?.let { append(it).append(' ') }
            metrics.primaryLanguage?.let { append(it).append(' ') }
            metrics.latestReleaseTag?.let { append(it).append(' ') }
            if (metrics.cveIds.isNotEmpty()) append(metrics.cveIds.joinToString(" "))
        }.lowercase(Locale.ROOT)

        val category = inferCategory(combined, metrics)
        val signalType = inferSignalType(combined, category, metrics)
        val impactScore = computeImpactScore(signalType, metrics, sources.size)
        val tags = extractTags(combined, category, metrics)
        val cleanHeadline = cleanHeadline(title)
        val takeaway = buildTakeaway(title, snippet, sources, metrics, category, signalType)

        return SlmClassificationOutput(
            clusterId = clusterId,
            category = category.name,
            signalType = signalType.name,
            slmImpactScore = impactScore,
            tags = tags,
            cleanHeadline = cleanHeadline,
            takeaway = takeaway,
        )
    }

    private fun inferCategory(text: String, metrics: VelocityMetrics): TechCategory {
        if (metrics.isCisaKev || metrics.cvssScore != null || metrics.cveIds.isNotEmpty()) {
            return TechCategory.SECURITY_CVE
        }

        val scores = HashMap<TechCategory, Int>()
        for ((category, keywords) in CATEGORY_KEYWORDS) {
            var score = 0
            for (kw in keywords) {
                if (containsKeyword(text, kw)) {
                    score += if (kw.length >= 6) 2 else 1
                }
            }
            scores[category] = score
        }

        // Language metadata boost
        when (metrics.primaryLanguage?.lowercase(Locale.ROOT)) {
            "rust", "zig", "kotlin", "swift", "typescript", "go", "c++", "python" -> {
                scores[TechCategory.LANG_FRAMEWORKS] = (scores[TechCategory.LANG_FRAMEWORKS] ?: 0) + 2
            }
        }

        // GitHub release with no strong domain override leans OSS_RELEASES
        if (metrics.latestReleaseTag != null) {
            scores[TechCategory.OSS_RELEASES] = (scores[TechCategory.OSS_RELEASES] ?: 0) + 2
        }

        val best = scores.entries
            .filter { it.value > 0 }
            .maxByOrNull { it.value }
            ?.key

        return best ?: TechCategory.OSS_RELEASES
    }

    private fun inferSignalType(
        text: String,
        category: TechCategory,
        metrics: VelocityMetrics,
    ): SignalType {
        if (metrics.isCisaKev ||
            (metrics.cvssScore ?: 0.0) >= 7.0 ||
            metrics.cveIds.isNotEmpty() ||
            (category == TechCategory.SECURITY_CVE &&
                listOf("cve", "vulnerability", "exploit", "advisory", "rce", "zero-day")
                    .any { containsKeyword(text, it) })
        ) {
            return SignalType.CRITICAL_CVE
        }

        if (listOf("arxiv", "paper", "preprint", "pre-print", "researchers", "abstract", "technical report")
                .any { containsKeyword(text, it) }
        ) {
            return SignalType.RESEARCH
        }

        if (listOf("benchmark", "tokens/sec", "tok/s", "throughput", "latency", "speedup", "swe-bench", "mmlu", "evals")
                .any { containsKeyword(text, it) }
        ) {
            return SignalType.BENCHMARK
        }

        if (metrics.latestReleaseTag != null ||
            Regex("\\b(v\\d+\\.\\d+|release[ds]?|announcing\\s+.*\\d+\\.\\d+|general availability)\\b")
                .containsMatchIn(text)
        ) {
            return SignalType.MAJOR_RELEASE
        }

        if (text.contains("show hn") ||
            listOf("open-sourced", "open sourced", "introducing", "new project", "new library", "new framework")
                .any { containsKeyword(text, it) } ||
            (metrics.githubStarDelta24h >= 50 && metrics.latestReleaseTag == null)
        ) {
            return SignalType.NEW_REPO
        }

        return SignalType.DEEP_DIVE
    }

    private fun computeImpactScore(
        signalType: SignalType,
        metrics: VelocityMetrics,
        sourceCount: Int,
    ): Int {
        var score = when (signalType) {
            SignalType.CRITICAL_CVE -> 8
            SignalType.MAJOR_RELEASE -> 7
            SignalType.BENCHMARK -> 6
            SignalType.RESEARCH -> 6
            SignalType.NEW_REPO -> 6
            SignalType.DEEP_DIVE -> 5
        }

        if (metrics.isCisaKev || (metrics.cvssScore ?: 0.0) >= 9.0) score += 2
        if (metrics.githubStars >= 5_000 || metrics.githubStarDelta24h >= 500) score += 1
        if (metrics.hnScore >= 200 || metrics.hfLikes >= 100) score += 1
        if (sourceCount >= 2) score += 1

        return score.coerceIn(1, 10)
    }

    private fun extractTags(
        text: String,
        category: TechCategory,
        metrics: VelocityMetrics,
    ): List<String> {
        val found = LinkedHashSet<String>()

        metrics.primaryLanguage
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }
            ?.let { found.add(it) }

        if (metrics.cveIds.isNotEmpty() || metrics.isCisaKev) {
            found.add("cve")
        }

        for (tag in KNOWN_TAGS) {
            if (found.size >= 5) break
            if (containsKeyword(text, tag)) {
                found.add(tag)
            }
        }

        if (found.size < 2) {
            val fallbackTags = when (category) {
                TechCategory.OSS_RELEASES -> listOf("open-source", "release")
                TechCategory.AI_EDGE -> listOf("ai", "inference")
                TechCategory.LANG_FRAMEWORKS -> listOf("compiler", "framework")
                TechCategory.SYSTEMS_CLOUD -> listOf("systems", "cloud")
                TechCategory.SECURITY_CVE -> listOf("security", "advisory")
                TechCategory.DATA_DISTRIBUTED -> listOf("database", "distributed")
                TechCategory.DEVTOOLS_AGENTS -> listOf("devtools", "workflow")
                TechCategory.HARDWARE_SILICON -> listOf("hardware", "silicon")
            }
            for (ft in fallbackTags) {
                if (found.size >= 2) break
                found.add(ft)
            }
        }

        return found.take(5)
    }

    private fun cleanHeadline(rawTitle: String): String {
        var cleaned = rawTitle.trim()
        var changed = true
        while (changed) {
            changed = false
            val lower = cleaned.lowercase(Locale.ROOT)
            for (prefix in CLICKBAIT_PREFIXES) {
                if (lower.startsWith(prefix)) {
                    cleaned = cleaned.substring(prefix.length).trim()
                    changed = true
                }
            }
        }
        cleaned = cleaned
            .replace(Regex("!+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { rawTitle.trim().ifBlank { "Untitled Technical Signal" } }
        return StructuredJsonValidator.capWords(cleaned, maxWords = 14)
    }

    private fun buildTakeaway(
        title: String,
        snippet: String,
        sources: List<String>,
        metrics: VelocityMetrics,
        category: TechCategory,
        signalType: SignalType,
    ): String {
        val cleanSnippet = snippet
            .replace(Regex("\\s+"), " ")
            .trim()

        val firstSentence = cleanSnippet
            .split(Regex("(?<=[.!?])\\s+"))
            .firstOrNull { it.length >= 20 }
            ?.trim()

        val detailClause = buildList {
            metrics.latestReleaseTag?.takeIf { it.isNotBlank() }?.let { add("Release $it") }
            metrics.cvssScore?.let { add("CVSS $it") }
            if (metrics.isCisaKev) add("CISA KEV")
            if (metrics.githubStars > 0) add("${metrics.githubStars} GitHub stars")
            if (metrics.hnScore > 0) add("${metrics.hnScore} HN pts")
        }.joinToString(", ")

        val base = when {
            !firstSentence.isNullOrBlank() && detailClause.isNotBlank() ->
                "$firstSentence ($detailClause)."
            !firstSentence.isNullOrBlank() ->
                firstSentence
            detailClause.isNotBlank() ->
                "${signalType.displayName} in ${category.shortLabel}: ${cleanHeadline(title)} ($detailClause)."
            sources.isNotEmpty() ->
                "${signalType.displayName} reported by ${sources.take(2).joinToString(" & ")}: ${cleanHeadline(title)}."
            else ->
                "${signalType.displayName} in ${category.shortLabel}: ${cleanHeadline(title)}."
        }

        return StructuredJsonValidator.capWords(base, maxWords = 28)
    }

    private fun containsKeyword(text: String, keyword: String): Boolean {
        if (keyword.length <= 3 && keyword.all { it.isLetterOrDigit() }) {
            return Regex("\\b${Regex.escape(keyword)}\\b").containsMatchIn(text)
        }
        return text.contains(keyword)
    }
}
