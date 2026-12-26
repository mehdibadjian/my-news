package dev.signalengine.feature.ingestion

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.SyncStatus
import dev.signalengine.core.model.SyncTriggerType
import dev.signalengine.core.model.TechCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

interface IngestionRuntimeProvider {
    fun provideCoordinator(): SyncJobCoordinator
    fun provideRepository(): SignalRepository
    fun providePreferences(): AppPreferencesStore
    fun onDigestUpdated()
}

class SyncCoroutineWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val notificationManager = DigestNotificationManager(appContext)

    override suspend fun doWork(): Result {
        val provider = applicationContext as? IngestionRuntimeProvider
            ?: return Result.failure()

        val request = parseFetchRequest(inputData)
        val coordinator = provider.provideCoordinator()
        val repository = provider.provideRepository()
        val preferences = provider.providePreferences()

        trySetForeground(
            runId = id.toString(),
            stageLabel = "Starting Sync",
            detail = "Preparing feed ingestion and on-device synthesis…",
        )

        val runRecord = coroutineScope {
            val progressWatcher = launch {
                coordinator.progress.collect { progress ->
                    if (progress.isRunning) {
                        val detail = progress.statusMessage.ifBlank {
                            "${progress.stage.label} (${progress.currentStep}/${progress.totalSteps})"
                        }
                        trySetForeground(
                            runId = progress.runId.ifBlank { id.toString() },
                            stageLabel = progress.stage.label,
                            detail = detail,
                        )
                    }
                }
            }

            try {
                coordinator.runSync(request)
            } catch (ce: CancellationException) {
                coordinator.cancelActiveSync()
                throw ce
            } finally {
                progressWatcher.cancel()
            }
        }

        return when (runRecord.status) {
            SyncStatus.COMPLETED -> {
                provider.onDigestUpdated()
                val scheduleConfig = runCatching { preferences.scheduleConfigFlow.first() }.getOrNull()
                val today = LocalDate.now().toString()
                val recentClusters = runCatching {
                    repository.getClustersSince(System.currentTimeMillis() - MILLIS_24H)
                        .filter { it.digestDate == today }
                }.getOrDefault(emptyList())

                if (request.triggerType == SyncTriggerType.SCHEDULED || runRecord.clustersCreated > 0) {
                    notificationManager.postDigestReadyNotification(
                        clusters = recentClusters,
                        digestDate = today,
                        emitTaskerBroadcast = scheduleConfig?.emitTaskerBroadcast == true,
                    )
                }
                Result.success()
            }

            SyncStatus.THERMAL_PAUSED -> {
                provider.onDigestUpdated()
                Result.retry()
            }

            SyncStatus.CANCELLED -> {
                provider.onDigestUpdated()
                Result.failure()
            }

            SyncStatus.FAILED, SyncStatus.RUNNING -> {
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    if (request.triggerType == SyncTriggerType.SCHEDULED) {
                        notificationManager.postMissedDigestNotification()
                    }
                    Result.failure()
                }
            }
        }
    }

    private suspend fun trySetForeground(
        runId: String,
        stageLabel: String,
        detail: String,
    ) {
        val foregroundInfo = notificationManager.buildForegroundInfo(
            runId = runId,
            stageLabel = stageLabel,
            detail = detail,
        )
        try {
            setForeground(foregroundInfo)
        } catch (_: ForegroundServiceStartNotAllowedException) {
            // Gracefully degrade if OS restricts FGS promotion from current background state.
        } catch (_: IllegalStateException) {
            // Safe fallback if WorkManager rejects foreground promotion.
        }
    }

    companion object {
        private const val KEY_FETCH_REQUEST_JSON = "fetch_request_json"
        private const val KEY_TRIGGER_TYPE = "trigger_type"
        private const val KEY_SCOPED_CATEGORY = "scoped_category"
        private const val KEY_SCOPED_SOURCE_IDS = "scoped_source_ids"
        private const val KEY_OVERRIDE_CONSTRAINTS = "override_constraints"
        private const val MAX_RETRY_ATTEMPTS = 2
        private const val MILLIS_24H = 86_400_000L

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun buildInputData(request: FetchRequest): Data {
            val builder = Data.Builder()
                .putString(KEY_FETCH_REQUEST_JSON, json.encodeToString(request))
                .putString(KEY_TRIGGER_TYPE, request.triggerType.name)
                .putBoolean(KEY_OVERRIDE_CONSTRAINTS, request.overrideConstraints)

            request.scopedCategory?.let {
                builder.putString(KEY_SCOPED_CATEGORY, it.name)
            }
            if (request.scopedSourceIds.isNotEmpty()) {
                builder.putStringArray(KEY_SCOPED_SOURCE_IDS, request.scopedSourceIds.toTypedArray())
            }
            return builder.build()
        }

        fun parseFetchRequest(data: Data): FetchRequest {
            val rawJson = data.getString(KEY_FETCH_REQUEST_JSON)
            if (!rawJson.isNullOrBlank()) {
                runCatching { return json.decodeFromString<FetchRequest>(rawJson) }
            }

            val triggerType = data.getString(KEY_TRIGGER_TYPE)
                ?.let { runCatching { SyncTriggerType.valueOf(it) }.getOrNull() }
                ?: SyncTriggerType.ONDEMAND_DELTA
            val scopedCategory = data.getString(KEY_SCOPED_CATEGORY)
                ?.let { runCatching { TechCategory.valueOf(it) }.getOrNull() }
            val scopedSources = data.getStringArray(KEY_SCOPED_SOURCE_IDS)
                ?.toList()
                .orEmpty()
            val overrideConstraints = data.getBoolean(KEY_OVERRIDE_CONSTRAINTS, true)

            return FetchRequest(
                triggerType = triggerType,
                scopedCategory = scopedCategory,
                scopedSourceIds = scopedSources,
                overrideConstraints = overrideConstraints,
            )
        }
    }
}
