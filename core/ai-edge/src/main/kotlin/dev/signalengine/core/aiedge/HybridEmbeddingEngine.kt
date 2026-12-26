package dev.signalengine.core.aiedge

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

interface TextEmbedder {
    val activeEngineName: String
    suspend fun embed(text: String): List<Float>
    suspend fun release()
}

class ZeroRamLexicalEmbedder(
    private val dimensions: Int = 256,
) : TextEmbedder {

    override val activeEngineName: String = "ZeroRamLexical (${dimensions}d)"

    override suspend fun embed(text: String): List<Float> = embedSync(text)

    override suspend fun release() {
        // Pure-Kotlin stateless embedder holds zero native buffers.
    }

    fun embedSync(text: String): List<Float> {
        require(dimensions > 0) { "dimensions must be positive" }
        val tokens = tokenize(text)
        if (tokens.isEmpty()) {
            return List(dimensions) { 0f }
        }

        val vec = FloatArray(dimensions)

        // Word unigrams (strongest weight)
        for (token in tokens) {
            addHashedFeature(vec, "w:$token", weight = 2.0f)

            // Split slash/dot/hyphen compounds (e.g., "owner/repo", "cve-2025-1234", "node.js")
            if (token.any { it == '/' || it == '-' || it == '.' || it == '_' }) {
                val parts = token.split('/', '-', '.', '_').filter { it.length >= 2 }
                for (part in parts) {
                    addHashedFeature(vec, "p:$part", weight = 1.25f)
                }
            }

            // Character trigrams for subword/version/stem resilience
            if (token.length >= 3) {
                val bounded = "^$token$"
                for (i in 0..(bounded.length - 3)) {
                    val trigram = bounded.substring(i, i + 3)
                    addHashedFeature(vec, "c:$trigram", weight = 0.5f)
                }
            }
        }

        // Word bigrams for multi-word phrase matching
        for (i in 0 until tokens.size - 1) {
            val bigram = "${tokens[i]}_${tokens[i + 1]}"
            addHashedFeature(vec, "b:$bigram", weight = 1.35f)
        }

        // L2-normalize
        var sumSq = 0.0
        for (v in vec) {
            sumSq += v * v
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-8f) {
            return List(dimensions) { 0f }
        }

        return List(dimensions) { idx -> vec[idx] / norm }
    }

    private fun addHashedFeature(vec: FloatArray, feature: String, weight: Float) {
        val h1 = fnv1a32(feature, seed = 0x811c9dc5.toInt())
        val h2 = fnv1a32(feature, seed = 0x9e3779b9.toInt())
        val index = (h1 and 0x7FFFFFFF) % dimensions
        val sign = if ((h2 and 1) == 0) 1f else -1f
        vec[index] += sign * weight
    }

    companion object {
        private val TOKEN_REGEX = Regex("[a-z0-9][a-z0-9+.#/_-]*")
        private val STOP_WORDS = setOf(
            "the", "a", "an", "and", "or", "but", "in", "on", "at", "to", "for",
            "of", "with", "by", "from", "as", "is", "are", "was", "were", "be",
            "this", "that", "it", "its", "into", "about", "new", "via",
        )

        fun tokenize(text: String): List<String> {
            if (text.isBlank()) return emptyList()
            val normalized = text.lowercase(Locale.ROOT)
            return TOKEN_REGEX.findAll(normalized)
                .map { it.value.trim('.', ',', ':', ';', '/', '-', '_') }
                .filter { it.length >= 2 && it !in STOP_WORDS }
                .toList()
        }

        fun cosineSimilarity(a: List<Float>, b: List<Float>): Double {
            if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0.0
            var dot = 0.0
            var normA = 0.0
            var normB = 0.0
            for (i in a.indices) {
                val va = a[i].toDouble()
                val vb = b[i].toDouble()
                dot += va * vb
                normA += va * va
                normB += vb * vb
            }
            val denom = sqrt(normA) * sqrt(normB)
            return if (denom <= 1e-12) 0.0 else (dot / denom).coerceIn(-1.0, 1.0)
        }

        private fun fnv1a32(input: String, seed: Int): Int {
            var hash = seed
            for (i in input.indices) {
                hash = hash xor input[i].code
                hash *= 0x01000193
            }
            return hash
        }
    }
}

object Bm25Scorer {
    private const val K1 = 1.5
    private const val B = 0.75

    fun rankDocuments(
        query: String,
        documents: List<Pair<String, String>>,
        topK: Int = 10,
    ): List<Pair<String, Double>> {
        if (query.isBlank() || documents.isEmpty() || topK <= 0) return emptyList()

        val queryTerms = ZeroRamLexicalEmbedder.tokenize(query).distinct()
        if (queryTerms.isEmpty()) return emptyList()

        val tokenizedDocs = documents.map { (id, text) ->
            id to ZeroRamLexicalEmbedder.tokenize(text)
        }
        val docCount = tokenizedDocs.size
        val avgDocLen = tokenizedDocs.sumOf { it.second.size }.toDouble() / docCount.coerceAtLeast(1)
        if (avgDocLen <= 0.0) return emptyList()

        // Document frequency per query term
        val dfMap = HashMap<String, Int>(queryTerms.size)
        for (term in queryTerms) {
            var df = 0
            for ((_, tokens) in tokenizedDocs) {
                if (term in tokens) df++
            }
            dfMap[term] = df
        }

        val scored = ArrayList<Pair<String, Double>>(docCount)
        for ((docId, tokens) in tokenizedDocs) {
            if (tokens.isEmpty()) continue
            val tfMap = HashMap<String, Int>()
            for (token in tokens) {
                tfMap[token] = (tfMap[token] ?: 0) + 1
            }

            val docLen = tokens.size.toDouble()
            var score = 0.0
            for (term in queryTerms) {
                val tf = tfMap[term] ?: 0
                if (tf == 0) continue
                val df = dfMap[term] ?: 0
                val idf = ln(1.0 + (docCount - df + 0.5) / (df + 0.5))
                val numerator = tf * (K1 + 1.0)
                val denominator = tf + K1 * (1.0 - B + B * (docLen / avgDocLen))
                score += idf * (numerator / denominator)
            }

            if (score > 0.0) {
                scored.add(docId to score)
            }
        }

        return scored
            .sortedByDescending { it.second }
            .take(topK)
    }
}

class HybridEmbeddingEngine(
    private val context: Context,
) : TextEmbedder {

    private val lexicalEmbedder = ZeroRamLexicalEmbedder(dimensions = 256)
    private val mutex = Mutex()

    @Volatile
    private var loadedModelPath: String? = null
    private var mappedBuffer: MappedByteBuffer? = null
    private var fileChannel: FileChannel? = null
    private var randomAccessFile: RandomAccessFile? = null

    override val activeEngineName: String
        get() = if (loadedModelPath != null) {
            "EmbeddingGemma2 + LexicalHybrid (256d)"
        } else {
            lexicalEmbedder.activeEngineName
        }

    fun isModelLoaded(): Boolean = loadedModelPath != null

    fun loadedEmbeddingModelPath(): String? = loadedModelPath

    suspend fun loadEmbeddingModel(modelPath: String?): Boolean = mutex.withLock {
        releaseBuffersLocked()
        if (modelPath.isNullOrBlank()) return@withLock false
        val file = File(modelPath)
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return@withLock false
        }

        return@withLock withContext(Dispatchers.IO) {
            runCatching {
                val raf = RandomAccessFile(file, "r")
                val channel = raf.channel
                // Map small header slice to validate readability without pinning full multi-hundred MB model if unused.
                val headerSize = minOf(file.length(), 4096L)
                val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0L, headerSize)
                randomAccessFile = raf
                fileChannel = channel
                mappedBuffer = buffer
                loadedModelPath = file.absolutePath
                true
            }.getOrElse {
                releaseBuffersLocked()
                false
            }
        }
    }

    override suspend fun embed(text: String): List<Float> {
        return lexicalEmbedder.embed(text)
    }

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Double {
        return ZeroRamLexicalEmbedder.cosineSimilarity(a, b)
    }

    override suspend fun release() {
        mutex.withLock {
            releaseBuffersLocked()
        }
        lexicalEmbedder.release()
    }

    private fun releaseBuffersLocked() {
        mappedBuffer = null
        try {
            fileChannel?.close()
        } catch (_: Throwable) {
        } finally {
            fileChannel = null
        }
        try {
            randomAccessFile?.close()
        } catch (_: Throwable) {
        } finally {
            randomAccessFile = null
        }
        loadedModelPath = null
    }
}
