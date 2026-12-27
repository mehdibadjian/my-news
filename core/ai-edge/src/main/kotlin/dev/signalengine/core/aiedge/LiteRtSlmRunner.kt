package dev.signalengine.core.aiedge

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.model.RagCitation
import dev.signalengine.core.model.SlmClassificationOutput
import dev.signalengine.core.model.SlmPromptContract
import dev.signalengine.core.model.VelocityMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

class LiteRtSlmRunner(private val context: Context) {

    private val appContext: Context = context.applicationContext
    private val singleThreadExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SignalEngine-LiteRT-LM").apply {
            isDaemon = true
        }
    }
    private val engineDispatcher: CoroutineDispatcher = singleThreadExecutor.asCoroutineDispatcher()
    private val engineMutex = Mutex()

    @Volatile
    private var activeEngine: Engine? = null

    @Volatile
    private var activeConversation: Conversation? = null

    @Volatile
    private var currentModelPath: String? = null

    @Volatile
    private var currentDelegate: HardwareDelegate = HardwareDelegate.CPU

    @Volatile
    private var lastLoadError: String? = null

    fun isModelLoaded(): Boolean = activeEngine != null

    fun loadedModelPath(): String? = currentModelPath

    fun activeDelegate(): HardwareDelegate = currentDelegate

    fun lastLoadErrorMessage(): String? = lastLoadError

    suspend fun loadModel(
        modelPath: String,
        delegate: HardwareDelegate = HardwareDelegate.AUTO,
    ): Result<HardwareDelegate> = engineMutex.withLock {
        withContext(engineDispatcher) {
            releaseInternal()
            lastLoadError = null

            val modelFile = File(modelPath)
            if (!modelFile.exists() || !modelFile.isFile || modelFile.length() <= 0L) {
                val msg = "Model file not found or empty: $modelPath"
                lastLoadError = msg
                return@withContext Result.failure(IllegalArgumentException(msg))
            }

            val cacheDir = File(appContext.cacheDir, "litertlm_cache").apply {
                if (!exists()) mkdirs()
            }

            val candidateOrder = when (delegate) {
                HardwareDelegate.AUTO -> listOf(HardwareDelegate.GPU, HardwareDelegate.CPU)
                HardwareDelegate.NPU -> listOf(HardwareDelegate.NPU, HardwareDelegate.GPU, HardwareDelegate.CPU)
                HardwareDelegate.GPU -> listOf(HardwareDelegate.GPU, HardwareDelegate.CPU)
                HardwareDelegate.CPU -> listOf(HardwareDelegate.CPU)
            }

            var lastError: Throwable? = null
            for (candidate in candidateOrder) {
                val backend = buildBackend(candidate)
                var candidateEngine: Engine? = null
                try {
                    val config = EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = backend,
                        cacheDir = cacheDir.absolutePath,
                    )
                    val engine = Engine(config)
                    candidateEngine = engine
                    engine.initialize()
                    // Store only after initialize() completes successfully.
                    activeEngine = engine
                    currentModelPath = modelFile.absolutePath
                    currentDelegate = candidate
                    lastLoadError = null
                    return@withContext Result.success(candidate)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    lastError = t
                    lastLoadError = "${candidate.displayName}: ${t.message ?: t.javaClass.simpleName}"
                    runCatching { candidateEngine?.close() }
                }
            }

            Result.failure(
                lastError ?: IllegalStateException("Failed to initialize LiteRT-LM engine for $modelPath"),
            )
        }
    }

    suspend fun generateRawCompletion(
        systemPrompt: String,
        userPrompt: String,
    ): Result<String> = engineMutex.withLock {
        withContext(engineDispatcher) {
            val engine = activeEngine ?: return@withContext Result.failure(
                IllegalStateException("LiteRT-LM engine is not loaded."),
            )
            var conversation: Conversation? = null
            try {
                conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemPrompt),
                        samplerConfig = SamplerConfig(
                            topK = 10,
                            topP = 0.95,
                            temperature = 0.2,
                        ),
                    ),
                )
                activeConversation = conversation
                val responseMessage = conversation.sendMessage(userPrompt)
                Result.success(responseMessage.toString())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                closeConversationOnce(conversation)
            }
        }
    }

    suspend fun classifyCluster(
        clusterId: String,
        title: String,
        sources: List<String>,
        metadata: String,
        snippet: String,
        metrics: VelocityMetrics,
    ): SlmClassificationOutput {
        val fallback = {
            DeterministicFallbackClassifier.classify(
                clusterId = clusterId,
                title = title,
                snippet = snippet,
                sources = sources,
                metrics = metrics,
            )
        }

        if (activeEngine == null) {
            return fallback()
        }

        return engineMutex.withLock {
            withContext(engineDispatcher) {
                val engine = activeEngine ?: return@withContext fallback()
                val prompt = SlmPromptContract.buildClusterPrompt(
                    clusterId = clusterId,
                    title = title,
                    sources = sources,
                    metadata = metadata,
                    snippet = snippet,
                )

                var conversation: Conversation? = null
                try {
                    conversation = engine.createConversation(
                        ConversationConfig(
                            systemInstruction = Contents.of(SlmPromptContract.SYSTEM_PROMPT),
                            samplerConfig = SamplerConfig(
                                topK = 10,
                                topP = 0.95,
                                temperature = 0.2,
                            ),
                        ),
                    )
                    activeConversation = conversation
                    val responseMessage = conversation.sendMessage(prompt)
                    val rawText = responseMessage.toString()
                    StructuredJsonValidator.parseOrNull(rawText, fallbackClusterId = clusterId)
                        ?: fallback()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    fallback()
                } finally {
                    closeConversationOnce(conversation)
                }
            }
        }
    }

    fun streamRagAnswer(
        question: String,
        contextSnippets: List<Pair<RagCitation, String>>,
    ): Flow<String> = flow {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isBlank()) {
            emit("Ask a technical question about your synced digest clusters to synthesize an answer.")
            return@flow
        }

        if (activeEngine == null) {
            emit(buildOfflineExtractiveSynthesis(trimmedQuestion, contextSnippets))
            return@flow
        }

        var emittedAny = false
        engineMutex.withLock {
            val engine = activeEngine
            if (engine == null) {
                emit(buildOfflineExtractiveSynthesis(trimmedQuestion, contextSnippets))
                return@withLock
            }

            val ragSystemPrompt = buildString {
                appendLine("You are SignalEngine's offline technical digest assistant.")
                appendLine("Answer the user's question concisely using ONLY the numbered digest context below.")
                appendLine("Cite sources inline with bracketed numbers like [1], [2].")
                append("If the context does not contain the answer, state clearly what is missing.")
            }

            val ragUserPrompt = buildString {
                appendLine("Digest Context:")
                if (contextSnippets.isEmpty()) {
                    appendLine("(No matching clusters found)")
                } else {
                    contextSnippets.forEachIndexed { index, (citation, snippet) ->
                        val ref = index + 1
                        val sources = if (citation.sourceNames.isEmpty()) "unknown" else citation.sourceNames.joinToString(", ")
                        appendLine("[$ref] ${citation.headline} (${sources}, ${citation.digestDate})")
                        appendLine(snippet.trim())
                        appendLine()
                    }
                }
                appendLine("Question: $trimmedQuestion")
                append("Concise grounded answer:")
            }

            var conversation: Conversation? = null
            try {
                conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(ragSystemPrompt),
                        samplerConfig = SamplerConfig(
                            topK = 20,
                            topP = 0.95,
                            temperature = 0.25,
                        ),
                    ),
                )
                activeConversation = conversation
                conversation.sendMessageAsync(ragUserPrompt).collect { chunk ->
                    val chunkText = chunk.toString()
                    if (chunkText.isNotEmpty()) {
                        emittedAny = true
                        emit(chunkText)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (!emittedAny) {
                    emit(buildOfflineExtractiveSynthesis(trimmedQuestion, contextSnippets))
                }
            } finally {
                closeConversationOnce(conversation)
            }
        }
    }.flowOn(engineDispatcher)

    suspend fun cancelActiveGeneration() {
        withContext(engineDispatcher) {
            runCatching {
                activeConversation?.cancelProcess()
            }
        }
    }

    suspend fun release() {
        cancelActiveGeneration()
        engineMutex.withLock {
            withContext(engineDispatcher) {
                releaseInternal()
            }
        }
    }

    private fun releaseInternal() {
        closeConversationOnce(activeConversation)
        val engineToClose = activeEngine
        activeEngine = null
        currentModelPath = null
        currentDelegate = HardwareDelegate.CPU
        if (engineToClose != null) {
            runCatching { engineToClose.close() }
        }
    }

    private fun closeConversationOnce(target: Conversation?) {
        val toClose = target ?: activeConversation ?: return
        if (activeConversation === toClose) {
            activeConversation = null
        } else if (target == null) {
            activeConversation = null
        }
        runCatching { toClose.close() }
    }

    private fun buildBackend(delegate: HardwareDelegate): Backend = when (delegate) {
        HardwareDelegate.CPU -> Backend.CPU()
        HardwareDelegate.GPU, HardwareDelegate.AUTO -> Backend.GPU()
        HardwareDelegate.NPU -> Backend.NPU(nativeLibraryDir = appContext.applicationInfo.nativeLibraryDir)
    }

    private fun buildOfflineExtractiveSynthesis(
        question: String,
        contextSnippets: List<Pair<RagCitation, String>>,
    ): String {
        if (contextSnippets.isEmpty()) {
            return "No matching stories were found in your local digest for \"$question\". Try syncing feeds or broadening your query."
        }

        return buildString {
            appendLine("Offline Digest Synthesis (deterministic retrieval):")
            appendLine()
            contextSnippets.take(4).forEachIndexed { idx, (citation, snippet) ->
                val ref = idx + 1
                val cleanSnippet = snippet.replace(Regex("\\s+"), " ").trim()
                    .let { if (it.length > 220) it.take(217).trimEnd() + "..." else it }
                val sourceLabel = citation.sourceNames.take(2).joinToString(", ").ifBlank { "Digest" }
                appendLine("• [$ref] ${citation.headline} ($sourceLabel, ${citation.digestDate}): $cleanSnippet")
            }
            appendLine()
            append("Load a local LiteRT-LM model in Settings to enable generative on-device synthesis.")
        }
    }
}
