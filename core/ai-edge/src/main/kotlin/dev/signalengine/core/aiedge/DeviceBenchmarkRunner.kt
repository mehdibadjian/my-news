package dev.signalengine.core.aiedge

import android.os.Debug
import dev.signalengine.core.model.BenchmarkResult
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.model.SignalType
import dev.signalengine.core.model.SlmPromptContract
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class DeviceBenchmarkRunner(
    private val lifecycleManager: SequentialModelLifecycleManager,
) {
    private val json = Json { encodeDefaults = true }

    private data class SyntheticItem(
        val clusterId: String,
        val title: String,
        val sources: List<String>,
        val metadata: String,
        val snippet: String,
        val metrics: VelocityMetrics,
    )

    data class LiveSanityCheckResult(
        val modelId: String,
        val activeDelegate: HardwareDelegate,
        val rawOutput: String,
        val latencyMs: Long,
        val estimatedTokensPerSec: Double,
        val validJson: Boolean,
    )

    suspend fun runLiveSanityCheck(
        modelId: String,
        modelPath: String?,
        delegate: HardwareDelegate,
    ): LiveSanityCheckResult {
        require(!modelPath.isNullOrBlank()) {
            "No local .litertlm model downloaded. Download an open model (e.g. Qwen3 0.6B) first."
        }
        val sample = syntheticSamples().first()
        val prompt = SlmPromptContract.buildClusterPrompt(
            clusterId = sample.clusterId,
            title = sample.title,
            sources = sample.sources,
            metadata = sample.metadata,
            snippet = sample.snippet,
        )

        var resolvedDelegate = delegate
        var rawText = ""
        val startNs = System.nanoTime()

        lifecycleManager.withSlmStage(modelPath, delegate) { runner ->
            check(runner.isModelLoaded()) {
                "LiteRT-LM failed to initialize $modelId (${runner.lastLoadErrorMessage() ?: "check device RAM / delegate"})."
            }
            resolvedDelegate = runner.activeDelegate()
            rawText = runner.generateRawCompletion(
                systemPrompt = SlmPromptContract.SYSTEM_PROMPT,
                userPrompt = prompt,
            ).getOrThrow()
        }

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val estTokens = (rawText.length / 4.0).coerceAtLeast(1.0)
        val tps = estTokens / (elapsedMs / 1000.0)
        val parsed = StructuredJsonValidator.parseOrNull(rawText, fallbackClusterId = sample.clusterId)

        return LiveSanityCheckResult(
            modelId = modelId,
            activeDelegate = resolvedDelegate,
            rawOutput = rawText.trim(),
            latencyMs = elapsedMs,
            estimatedTokensPerSec = tps,
            validJson = parsed != null,
        )
    }

    suspend fun runSynthetic10ItemBenchmark(
        modelId: String,
        modelPath: String?,
        delegate: HardwareDelegate,
    ): BenchmarkResult {
        require(!modelPath.isNullOrBlank()) {
            "Download a .litertlm model first to benchmark real LiteRT-LM inference."
        }

        val samples = syntheticSamples()
        var totalPromptTokens = 0.0
        var totalOutputTokens = 0.0
        var validCount = 0
        var peakRamMb = sampleMemoryMb()
        var resolvedDelegate = delegate

        val startNs = System.nanoTime()

        lifecycleManager.withSlmStage(modelPath, delegate) { runner ->
            check(runner.isModelLoaded()) {
                "LiteRT-LM failed to load $modelId (${runner.lastLoadErrorMessage() ?: "unavailable backend/RAM"})."
            }
            resolvedDelegate = runner.activeDelegate()

            for (sample in samples) {
                val prompt = SlmPromptContract.buildClusterPrompt(
                    clusterId = sample.clusterId,
                    title = sample.title,
                    sources = sample.sources,
                    metadata = sample.metadata,
                    snippet = sample.snippet,
                )
                totalPromptTokens += (prompt.length / 4.0).coerceAtLeast(16.0)

                val rawResult = runner.generateRawCompletion(
                    systemPrompt = SlmPromptContract.SYSTEM_PROMPT,
                    userPrompt = prompt,
                ).getOrElse { "" }
                totalOutputTokens += (rawResult.length / 4.0).coerceAtLeast(1.0)

                val parsed = StructuredJsonValidator.parseOrNull(rawResult, fallbackClusterId = sample.clusterId)
                if (parsed != null &&
                    TechCategory.entries.any { it.name == parsed.category } &&
                    SignalType.entries.any { it.name == parsed.signalType } &&
                    parsed.slmImpactScore in 1..10 &&
                    parsed.cleanHeadline.isNotBlank() &&
                    parsed.takeaway.isNotBlank()
                ) {
                    validCount++
                }

                val currentRam = sampleMemoryMb()
                if (currentRam > peakRamMb) peakRamMb = currentRam
            }
        }

        val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1_000_000L)
        val elapsedSec = elapsedNs / 1_000_000_000.0

        val prefillSec = (elapsedSec * 0.35).coerceAtLeast(0.001)
        val decodeSec = (elapsedSec * 0.65).coerceAtLeast(0.001)

        val prefillTokensPerSec = totalPromptTokens / prefillSec
        val decodeTokensPerSec = totalOutputTokens / decodeSec
        val projected24hDigestSec = (elapsedSec / samples.size.toDouble()) * 60.0
        val validJsonRate = validCount.toDouble() / samples.size.toDouble()

        return BenchmarkResult(
            modelId = modelId,
            delegate = resolvedDelegate,
            prefillTokensPerSec = prefillTokensPerSec,
            decodeTokensPerSec = decodeTokensPerSec,
            peakRamMb = peakRamMb,
            projected24hDigestSec = projected24hDigestSec,
            validJsonRate = validJsonRate,
            timestampEpochMs = System.currentTimeMillis(),
        )
    }

    private fun sampleMemoryMb(): Long {
        val runtime = Runtime.getRuntime()
        val jvmHeapBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val nativeHeapBytes = runCatching { Debug.getNativeHeapAllocatedSize() }
            .getOrDefault(0L)
            .coerceAtLeast(0L)
        return ((jvmHeapBytes + nativeHeapBytes) / (1024L * 1024L)).coerceAtLeast(1L)
    }

    private fun syntheticSamples(): List<SyntheticItem> = listOf(
        SyntheticItem(
            clusterId = "bench-1",
            title = "CVE-2026-1042: Critical RCE in OpenSSH ProxyJump Handling",
            sources = listOf("CISA KEV", "NVD", "Hacker News"),
            metadata = "cvss=9.8, kev=true",
            snippet = "A heap buffer overflow in OpenSSH client ProxyJump parsing allows remote code execution prior to authentication when connecting to malicious servers.",
            metrics = VelocityMetrics(cvssScore = 9.8, isCisaKev = true, cveIds = listOf("CVE-2026-1042"), hnScore = 410),
        ),
        SyntheticItem(
            clusterId = "bench-2",
            title = "LiteRT-LM 0.20.1 Adds Zero-Copy NPU KV-Cache Streaming",
            sources = listOf("GitHub Releases", "Hugging Face"),
            metadata = "tag=v0.20.1, stars=8400",
            snippet = "LiteRT-LM 0.20.1 introduces streaming KV-cache reuse on Qualcomm Hexagon NPU and Vulkan GPU backends for Gemma 3 and Qwen 3 models.",
            metrics = VelocityMetrics(githubStars = 8400, githubStarDelta24h = 320, latestReleaseTag = "v0.20.1", primaryLanguage = "C++"),
        ),
        SyntheticItem(
            clusterId = "bench-3",
            title = "PostgreSQL 19 Async I/O Subsystem Benchmarks on NVMe RAID",
            sources = listOf("Hacker News", "Lobsters"),
            metadata = "hnScore=285",
            snippet = "Linux io_uring integration in PostgreSQL 19 improves sequential scan and vacuum throughput by 2.4x under high concurrent OLAP workloads.",
            metrics = VelocityMetrics(hnScore = 285, hnComments = 94),
        ),
        SyntheticItem(
            clusterId = "bench-4",
            title = "Rust 1.94 Stabilizes Polonius Borrow Checker Diagnostics",
            sources = listOf("Rust Blog", "GitHub Releases"),
            metadata = "tag=1.94.0",
            snippet = "The Rust 1.94 release enables improved non-lexical lifetime analysis and faster incremental LLVM codegen across workspace crates.",
            metrics = VelocityMetrics(latestReleaseTag = "1.94.0", primaryLanguage = "Rust", hnScore = 512),
        ),
        SyntheticItem(
            clusterId = "bench-5",
            title = "Show HN: DuckLake — Zero-Copy Parquet Lakehouse in Embedded C++",
            sources = listOf("Hacker News", "GitHub Trending"),
            metadata = "stars=1920, delta24h=410",
            snippet = "DuckLake pairs DuckDB vectorized execution with atomic snapshot manifests over object storage without JVM dependencies.",
            metrics = VelocityMetrics(githubStars = 1920, githubStarDelta24h = 410, hnScore = 198, primaryLanguage = "C++"),
        ),
        SyntheticItem(
            clusterId = "bench-6",
            title = "arXiv: Sub-2-Bit Quantization for Edge Transformer Attention",
            sources = listOf("arXiv cs.LG", "Hugging Face Papers"),
            metadata = "hfLikes=184",
            snippet = "Researchers demonstrate mixed-precision 1.58-bit weight packing preserving 98.4% MMLU accuracy on 1B parameter mobile language models.",
            metrics = VelocityMetrics(hfLikes = 184, hfDownloads = 6400),
        ),
        SyntheticItem(
            clusterId = "bench-7",
            title = "eBPF Sockmap Deep Dive: Bypassing Kernel TCP Stack for Sidecars",
            sources = listOf("Lobsters", "Kubernetes Blog"),
            metadata = "hnScore=174",
            snippet = "How service mesh proxies cut p99 loopback latency by 47% using BPF_MAP_TYPE_SOCKHASH and kernel-space verdict redirection.",
            metrics = VelocityMetrics(hnScore = 174, hnComments = 39),
        ),
        SyntheticItem(
            clusterId = "bench-8",
            title = "MCP Server Sandbox: Capability-Based Permissions for Local Coding Agents",
            sources = listOf("GitHub Trending", "DevTools Weekly"),
            metadata = "stars=2300, delta24h=190",
            snippet = "An open-source Model Context Protocol runtime enforcing filesystem and network allowlists for autonomous IDE coding agents.",
            metrics = VelocityMetrics(githubStars = 2300, githubStarDelta24h = 190, primaryLanguage = "TypeScript"),
        ),
        SyntheticItem(
            clusterId = "bench-9",
            title = "RISC-V Vector 1.0 Silicon: Out-of-Order Core Pipeline Analysis",
            sources = listOf("Chips and Cheese", "Hacker News"),
            metadata = "hnScore=240",
            snippet = "Hardware microarchitecture measurements of dual-issue RVV 1.0 execution units, L2 cache bandwidth, and INT8 matrix throughput.",
            metrics = VelocityMetrics(hnScore = 240, hnComments = 67),
        ),
        SyntheticItem(
            clusterId = "bench-10",
            title = "Kotlin 2.4 Multiplatform Compose Compiler Stabilization",
            sources = listOf("Kotlin Blog", "Android Developers"),
            metadata = "tag=2.4.0",
            snippet = "Kotlin 2.4 refines K2 compiler incremental builds and Jetpack Compose strong skipping mode across Android and JVM targets.",
            metrics = VelocityMetrics(latestReleaseTag = "2.4.0", primaryLanguage = "Kotlin"),
        ),
    )
}
