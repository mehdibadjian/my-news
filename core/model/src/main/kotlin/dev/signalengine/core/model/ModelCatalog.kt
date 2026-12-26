package dev.signalengine.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ModelSpec(
    val id: String,
    val displayName: String,
    val role: ModelRole,
    val fileName: String,
    val huggingFaceRepo: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val expectedSha256: String? = null,
    val recommendedMinRamGb: Int = 6,
    val isDefault: Boolean = false,
    val description: String = "",
)

@Serializable
data class LocalModelState(
    val spec: ModelSpec,
    val localPath: String? = null,
    val isDownloaded: Boolean = false,
    val isActive: Boolean = false,
    val downloadProgress: Float = 0f,
    val preferredDelegate: HardwareDelegate = HardwareDelegate.AUTO,
)

@Serializable
data class BenchmarkResult(
    val modelId: String,
    val delegate: HardwareDelegate,
    val prefillTokensPerSec: Double,
    val decodeTokensPerSec: Double,
    val peakRamMb: Long,
    val projected24hDigestSec: Double,
    val validJsonRate: Double,
    val timestampEpochMs: Long,
)

object DefaultModelCatalog {
    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "gemma3-1b-it-int4",
            displayName = "Gemma 3 1B (int4)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "gemma3-1b-it-int4.litertlm",
            huggingFaceRepo = "litert-community/Gemma3-1B-IT",
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.litertlm",
            sizeBytes = 1_073_741_824L,
            recommendedMinRamGb = 6,
            isDefault = true,
            description = "Default 1B on-device SLM balanced for fast classification, structured JSON synthesis, and local RAG.",
        ),
        ModelSpec(
            id = "qwen3-0.6b-int4",
            displayName = "Qwen3 0.6B (int4)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "qwen3-0.6b-int4.litertlm",
            huggingFaceRepo = "litert-community/Qwen3-0.6B",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/qwen3-0.6b-int4.litertlm",
            sizeBytes = 614_465_536L,
            recommendedMinRamGb = 4,
            isDefault = false,
            description = "Compact 0.6B SLM optimized for low-RAM devices and rapid battery-friendly digest synthesis.",
        ),
        ModelSpec(
            id = "qwen2.5-1.5b-int4",
            displayName = "Qwen2.5 1.5B (int4)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "qwen2.5-1.5b-instruct-int4.litertlm",
            huggingFaceRepo = "litert-community/Qwen2.5-1.5B-Instruct",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/qwen2.5-1.5b-instruct-int4.litertlm",
            sizeBytes = 1_717_986_918L,
            recommendedMinRamGb = 8,
            isDefault = false,
            description = "Higher-capacity 1.5B instruction model for nuanced technical takeaways and deep-dive synthesis.",
        ),
        ModelSpec(
            id = "gemma4-e2b-it",
            displayName = "Gemma 4 E2B",
            role = ModelRole.PRIMARY_SLM,
            fileName = "gemma-4-E2B-it.litertlm",
            huggingFaceRepo = "litert-community/gemma-4-E2B-it-litert-lm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeBytes = 2_770_253_906L,
            recommendedMinRamGb = 12,
            isDefault = false,
            description = "High-precision E2B flagship edge model recommended for 12GB+ RAM devices.",
        ),
        ModelSpec(
            id = "functiongemma-270m",
            displayName = "FunctionGemma 270M",
            role = ModelRole.FAST_TRIAGE,
            fileName = "functiongemma-270m-it.litertlm",
            huggingFaceRepo = "litert-community/functiongemma-270m-it",
            downloadUrl = "https://huggingface.co/litert-community/functiongemma-270m-it/resolve/main/functiongemma-270m-it.litertlm",
            sizeBytes = 303_038_464L,
            recommendedMinRamGb = 4,
            isDefault = true,
            description = "Ultra-fast 270M model tuned for structured triage and pre-clustering JSON extraction.",
        ),
        ModelSpec(
            id = "embeddinggemma2-270m",
            displayName = "EmbeddingGemma 2 Text 270M",
            role = ModelRole.EMBEDDING,
            fileName = "embeddinggemma-300M_seq512_mixed-precision.tflite",
            huggingFaceRepo = "litert-community/embeddinggemma-300m",
            downloadUrl = "https://huggingface.co/litert-community/embeddinggemma-300m/resolve/main/embeddinggemma-300M_seq512_mixed-precision.tflite",
            sizeBytes = 173_015_040L,
            recommendedMinRamGb = 4,
            isDefault = true,
            description = "On-device text embedding model for semantic story clustering and local RAG retrieval.",
        ),
    )

    fun findById(id: String): ModelSpec? = models.firstOrNull { it.id == id }

    fun defaultForRole(role: ModelRole): ModelSpec? =
        models.firstOrNull { it.role == role && it.isDefault }
            ?: models.firstOrNull { it.role == role }
}
