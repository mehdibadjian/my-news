package dev.signalengine.feature.ragchat

import dev.signalengine.core.aiedge.SequentialModelLifecycleManager
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.model.RagChatMessage
import dev.signalengine.core.model.RagCitation
import dev.signalengine.core.model.StoryCluster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class RagChatUiState(
    val messages: List<RagChatMessage> = emptyList(),
    val isGenerating: Boolean = false,
    val activeModelLabel: String = "Offline Extractive Fallback",
    val errorMessage: String? = null,
)

class RagChatController(
    private val retriever: LocalDigestRetriever,
    private val lifecycleManager: SequentialModelLifecycleManager,
    private val resolveModelConfig: suspend () -> Triple<String, String?, HardwareDelegate>,
) {
    private val _state = MutableStateFlow(RagChatUiState())
    val state: StateFlow<RagChatUiState> = _state.asStateFlow()

    private var activeGenerationJob: Job? = null

    fun ask(scope: CoroutineScope, question: String) {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) return

        activeGenerationJob?.cancel()

        val nowMs = System.currentTimeMillis()
        val userMessage = RagChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = trimmedQuestion,
            timestampEpochMs = nowMs,
            isStreaming = false,
        )
        val assistantMessageId = UUID.randomUUID().toString()
        val assistantPlaceholder = RagChatMessage(
            id = assistantMessageId,
            isUser = false,
            text = "",
            citations = emptyList(),
            timestampEpochMs = nowMs + 1L,
            isStreaming = true,
        )

        _state.update { current ->
            current.copy(
                messages = current.messages + userMessage + assistantPlaceholder,
                isGenerating = true,
                errorMessage = null,
            )
        }

        val job = scope.launch {
            var resolvedCitations: List<RagCitation> = emptyList()
            val answerBuilder = StringBuilder()

            try {
                val (modelLabel, modelPath, delegate) = resolveModelConfig()
                val effectiveLabel = modelLabel.ifBlank { DEFAULT_MODEL_LABEL }
                _state.update { it.copy(activeModelLabel = effectiveLabel) }

                val scoredClusters = lifecycleManager.withEmbeddingStage {
                    retriever.retrieveRelevant(trimmedQuestion, topK = DEFAULT_TOP_K)
                }

                val contextPairs = scoredClusters.map { scored ->
                    val cluster = scored.cluster
                    val citation = cluster.toCitation()
                    citation to buildContextSnippet(cluster)
                }
                resolvedCitations = contextPairs.map { it.first }

                lifecycleManager.withSlmStage(modelPath, delegate) { runner ->
                    runner.streamRagAnswer(trimmedQuestion, contextPairs).collect { chunk ->
                        if (chunk.isNotEmpty()) {
                            answerBuilder.append(chunk)
                            val partialText = answerBuilder.toString()
                            updateAssistantMessage(assistantMessageId) { msg ->
                                msg.copy(
                                    text = partialText,
                                    citations = resolvedCitations,
                                    isStreaming = true,
                                )
                            }
                        }
                    }
                }

                val finalText = answerBuilder.toString().trim().ifEmpty {
                    if (resolvedCitations.isEmpty()) {
                        "No matching stories were found in your local digest for \"$trimmedQuestion\"."
                    } else {
                        "Found ${resolvedCitations.size} matching digest stories below."
                    }
                }

                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(
                        text = finalText,
                        citations = resolvedCitations,
                        isStreaming = false,
                    )
                }
                _state.update { it.copy(isGenerating = false, errorMessage = null) }
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    val partial = answerBuilder.toString().trim()
                    updateAssistantMessage(assistantMessageId) { msg ->
                        msg.copy(
                            text = if (partial.isNotEmpty()) partial else "Generation stopped.",
                            citations = resolvedCitations,
                            isStreaming = false,
                        )
                    }
                    _state.update { it.copy(isGenerating = false) }
                }
                throw ce
            } catch (t: Throwable) {
                val partial = answerBuilder.toString().trim()
                val errorText = t.message ?: "Unable to synthesize answer from local digest."
                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(
                        text = if (partial.isNotEmpty()) partial else "Offline synthesis encountered an error: $errorText",
                        citations = resolvedCitations,
                        isStreaming = false,
                    )
                }
                _state.update {
                    it.copy(
                        isGenerating = false,
                        errorMessage = errorText,
                    )
                }
            }
        }

        activeGenerationJob = job
        job.invokeOnCompletion {
            if (activeGenerationJob === job) {
                activeGenerationJob = null
            }
        }
    }

    fun cancel(scope: CoroutineScope) {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        scope.launch {
            runCatching {
                lifecycleManager.slmRunner.cancelActiveGeneration()
            }
        }
        _state.update { current ->
            current.copy(
                isGenerating = false,
                messages = current.messages.map { msg ->
                    if (msg.isStreaming) {
                        msg.copy(
                            text = msg.text.ifBlank { "Generation stopped." },
                            isStreaming = false,
                        )
                    } else {
                        msg
                    }
                },
            )
        }
    }

    fun clearChat() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _state.update { current ->
            current.copy(
                messages = emptyList(),
                isGenerating = false,
                errorMessage = null,
            )
        }
    }

    private fun updateAssistantMessage(
        messageId: String,
        transform: (RagChatMessage) -> RagChatMessage,
    ) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map { msg ->
                    if (msg.id == messageId) transform(msg) else msg
                },
            )
        }
    }

    private fun StoryCluster.toCitation(): RagCitation = RagCitation(
        clusterId = id,
        headline = cleanHeadline,
        canonicalUrl = canonicalUrl,
        sourceNames = sourceNames,
        digestDate = digestDate,
    )

    private fun buildContextSnippet(cluster: StoryCluster): String = buildString {
        append(cluster.takeaway.ifBlank { cluster.cleanHeadline })
        append(" | Category: ").append(cluster.primaryCategory.shortLabel)
        append(" | Signal: ").append(cluster.signalType.displayName)
        if (cluster.tags.isNotEmpty()) {
            append(" | Tags: ").append(cluster.tags.take(5).joinToString(", "))
        }
        if (cluster.velocityMetrics.cveIds.isNotEmpty()) {
            append(" | CVEs: ").append(cluster.velocityMetrics.cveIds.joinToString(", "))
        }
    }

    private companion object {
        const val DEFAULT_TOP_K = 5
        const val DEFAULT_MODEL_LABEL = "Offline Extractive Fallback"
    }
}
