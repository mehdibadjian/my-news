package dev.signalengine.app

import android.content.Context
import dev.signalengine.core.aiedge.DeviceBenchmarkRunner
import dev.signalengine.core.aiedge.HybridEmbeddingEngine
import dev.signalengine.core.aiedge.LiteRtSlmRunner
import dev.signalengine.core.aiedge.ModelStorageManager
import dev.signalengine.core.aiedge.SequentialModelLifecycleManager
import dev.signalengine.core.aiedge.ThermalGovernor
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.database.SignalDatabase
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.DefaultModelCatalog
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.network.ConditionalHttpClient
import dev.signalengine.core.network.FeedIngestionClient
import dev.signalengine.core.network.GitHubRepoInspector
import dev.signalengine.core.network.ModelDownloader
import dev.signalengine.feature.ingestion.DigestNotificationManager
import dev.signalengine.feature.ingestion.SignalPipelineEngine
import dev.signalengine.feature.ingestion.SyncJobCoordinator
import dev.signalengine.feature.ragchat.LocalDigestRetriever
import dev.signalengine.feature.ragchat.RagChatController
import kotlinx.coroutines.flow.first

class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val database: SignalDatabase = SignalDatabase.create(appContext)
    val repository: SignalRepository = SignalRepository(database)
    val preferencesStore: AppPreferencesStore = AppPreferencesStore(appContext)

    val httpClient: ConditionalHttpClient = ConditionalHttpClient()
    val feedClient: FeedIngestionClient = FeedIngestionClient(httpClient)
    val repoInspector: GitHubRepoInspector = GitHubRepoInspector(httpClient)
    val modelDownloader: ModelDownloader = ModelDownloader()

    val thermalGovernor: ThermalGovernor = ThermalGovernor(appContext)
    val embeddingEngine: HybridEmbeddingEngine = HybridEmbeddingEngine(appContext)
    val slmRunner: LiteRtSlmRunner = LiteRtSlmRunner(appContext)
    val lifecycleManager: SequentialModelLifecycleManager = SequentialModelLifecycleManager(
        embeddingEngine = embeddingEngine,
        slmRunner = slmRunner,
    )
    val modelStorageManager: ModelStorageManager = ModelStorageManager(appContext)
    val benchmarkRunner: DeviceBenchmarkRunner = DeviceBenchmarkRunner(lifecycleManager)

    val notificationManager: DigestNotificationManager = DigestNotificationManager(appContext)

    val pipelineEngine: SignalPipelineEngine = SignalPipelineEngine(
        repository = repository,
        preferencesStore = preferencesStore,
        feedClient = feedClient,
        lifecycleManager = lifecycleManager,
        modelStorageManager = modelStorageManager,
        thermalGovernor = thermalGovernor,
    )

    val syncCoordinator: SyncJobCoordinator = SyncJobCoordinator(
        engine = pipelineEngine,
        repository = repository,
        lifecycleManager = lifecycleManager,
        thermalGovernor = thermalGovernor,
    )

    val ragRetriever: LocalDigestRetriever = LocalDigestRetriever(
        repository = repository,
        embeddingEngine = embeddingEngine,
    )

    val ragController: RagChatController = RagChatController(
        retriever = ragRetriever,
        lifecycleManager = lifecycleManager,
        resolveModelConfig = { resolveActiveSlmConfig() },
    )

    suspend fun resolveActiveSlmConfig(): Triple<String, String?, HardwareDelegate> {
        val modelId = preferencesStore.activePrimaryModelIdFlow.first()
        val modelPath = modelStorageManager.resolveLocalModelPath(modelId)
        val delegate = preferencesStore.modelDelegateFlow(modelId).first()
        val displayName = if (modelPath != null) {
            val baseName = DefaultModelCatalog.findById(modelId)?.displayName ?: modelId
            "$baseName (${delegate.displayName})"
        } else {
            "Offline Extractive Fallback"
        }
        return Triple(displayName, modelPath, delegate)
    }
}
