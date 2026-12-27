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
    val requiresHfToken: Boolean = false,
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
            id = "qwen3-0.6b-int4",
            displayName = "Qwen3 0.6B",
            role = ModelRole.PRIMARY_SLM,
            fileName = "Qwen3-0.6B.litertlm",
            huggingFaceRepo = "litert-community/Qwen3-0.6B",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            sizeBytes = 613_722_264L,
            recommendedMinRamGb = 4,
            isDefault = true,
            requiresHfToken = false,
            description = "Open-download default 0.6B LiteRT-LM model for fast on-device classification, structured JSON synthesis, and offline RAG.",
        ),
        ModelSpec(
            id = "qwen3.5-0.8b-int8",
            displayName = "Qwen3.5 0.8B (int8)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "Qwen3.5-0.8B_int8.litertlm",
            huggingFaceRepo = "litert-community/Qwen3.5-0.8B",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3.5-0.8B/resolve/main/Qwen3.5-0.8B_int8.litertlm",
            sizeBytes = 964_657_152L,
            recommendedMinRamGb = 6,
            isDefault = false,
            requiresHfToken = false,
            description = "Open-download 0.8B LiteRT-LM model balancing compact memory footprint and sharper technical takeaways.",
        ),
        ModelSpec(
            id = "qwen3-1.7b-int4",
            displayName = "Qwen3 1.7B (int4)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            huggingFaceRepo = "litert-community/Qwen3-1.7B",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            sizeBytes = 977_184_032L,
            recommendedMinRamGb = 6,
            isDefault = false,
            requiresHfToken = false,
            description = "Open-download 1.7B int4 quantized SLM for higher-precision JSON classification and nuanced RAG Q&A.",
        ),
        ModelSpec(
            id = "qwen2.5-1.5b-int4",
            displayName = "Qwen2.5 1.5B (q8)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            huggingFaceRepo = "litert-community/Qwen2.5-1.5B-Instruct",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            sizeBytes = 1_597_922_856L,
            recommendedMinRamGb = 8,
            isDefault = false,
            requiresHfToken = false,
            description = "Open-download 1.5B instruction-tuned LiteRT-LM bundle with 4K KV context for deep-dive synthesis.",
        ),
        ModelSpec(
            id = "gemma4-e2b-it",
            displayName = "Gemma 4 E2B",
            role = ModelRole.PRIMARY_SLM,
            fileName = "gemma-4-E2B-it.litertlm",
            huggingFaceRepo = "litert-community/gemma-4-E2B-it-litert-lm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeBytes = 2_481_831_936L,
            recommendedMinRamGb = 12,
            isDefault = false,
            requiresHfToken = false,
            description = "Open-download flagship Gemma 4 E2B LiteRT-LM model (same bundle used in AI Edge Gallery) for 12GB+ RAM devices.",
        ),
        ModelSpec(
            id = "gemma3-1b-it-int4",
            displayName = "Gemma 3 1B (Q4)",
            role = ModelRole.PRIMARY_SLM,
            fileName = "Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm",
            huggingFaceRepo = "litert-community/Gemma3-1B-IT",
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm",
            sizeBytes = 584_417_280L,
            recommendedMinRamGb = 6,
            isDefault = false,
            requiresHfToken = true,
            description = "Gated Google Gemma 3 1B int4 bundle. Requires accepting the Gemma license on Hugging Face and pasting your HF token, or side-loading via SAF.",
        ),
        ModelSpec(
            id = "embeddinggemma2-270m",
            displayName = "EmbeddingGemma 2 Text 270M",
            role = ModelRole.EMBEDDING,
            fileName = "embeddinggemma-2-text-270m.litertlm",
            huggingFaceRepo = "litert-community/embeddinggemma-2-text-270m-litert-lm",
            downloadUrl = "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm",
            sizeBytes = 164_626_432L,
            recommendedMinRamGb = 4,
            isDefault = true,
            requiresHfToken = false,
            description = "Open-download on-device text embedding bundle matching AI Edge Gallery for semantic clustering and local RAG.",
        ),
    )

    fun findById(id: String): ModelSpec? = models.firstOrNull { it.id == id }

    fun defaultForRole(role: ModelRole): ModelSpec? =
        models.firstOrNull { it.role == role && it.isDefault }
            ?: models.firstOrNull { it.role == role }
}
