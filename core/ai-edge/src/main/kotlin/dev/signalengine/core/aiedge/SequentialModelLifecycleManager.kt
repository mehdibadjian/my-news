package dev.signalengine.core.aiedge

import dev.signalengine.core.model.HardwareDelegate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class SequentialModelLifecycleManager(
    val embeddingEngine: HybridEmbeddingEngine,
    val slmRunner: LiteRtSlmRunner,
) {
    private val lifecycleMutex = Mutex()

    suspend fun <T> withEmbeddingStage(
        block: suspend (HybridEmbeddingEngine) -> T,
    ): T = lifecycleMutex.withLock {
        slmRunner.release()
        block(embeddingEngine)
    }

    suspend fun <T> withSlmStage(
        modelPath: String?,
        delegate: HardwareDelegate,
        block: suspend (LiteRtSlmRunner) -> T,
    ): T = lifecycleMutex.withLock {
        embeddingEngine.release()

        if (!modelPath.isNullOrBlank()) {
            val file = File(modelPath)
            if (file.exists() && file.isFile && file.length() > 0L) {
                val needsLoad = !slmRunner.isModelLoaded() ||
                    slmRunner.loadedModelPath() != file.absolutePath ||
                    (delegate != HardwareDelegate.AUTO && slmRunner.activeDelegate() != delegate)
                if (needsLoad) {
                    slmRunner.loadModel(file.absolutePath, delegate)
                }
            } else if (slmRunner.isModelLoaded()) {
                slmRunner.release()
            }
        } else if (slmRunner.isModelLoaded()) {
            slmRunner.release()
        }

        block(slmRunner)
    }

    suspend fun releaseAll() {
        lifecycleMutex.withLock {
            slmRunner.release()
            embeddingEngine.release()
        }
    }
}
