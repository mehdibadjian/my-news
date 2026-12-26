package dev.signalengine.feature.ingestion

import dev.signalengine.core.aiedge.SequentialModelLifecycleManager
import dev.signalengine.core.aiedge.ThermalGovernor
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.PipelineProgress
import dev.signalengine.core.model.PipelineStage
import dev.signalengine.core.model.SyncRunRecord
import dev.signalengine.core.model.SyncStatus
import dev.signalengine.core.model.SyncTriggerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class SyncJobCoordinator(
    private val engine: SignalPipelineEngine,
    private val repository: SignalRepository,
    private val lifecycleManager: SequentialModelLifecycleManager,
    private val thermalGovernor: ThermalGovernor,
    private val coordinatorScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val stateMutex = Mutex()
    private var activeDeferred: Deferred<SyncRunRecord>? = null

    private val _progress = MutableStateFlow(PipelineProgress())
    val progress: StateFlow<PipelineProgress> = _progress.asStateFlow()

    suspend fun runSync(request: FetchRequest): SyncRunRecord {
        val existingJob = stateMutex.withLock {
            activeDeferred?.takeIf { it.isActive }
        }
        if (existingJob != null) {
            // Deduplicate concurrent triggers: attach to the running job and await its result.
            return existingJob.await()
        }

        val deferredToAwait: Deferred<SyncRunRecord> = stateMutex.withLock {
            val rechecked = activeDeferred?.takeIf { it.isActive }
            if (rechecked != null) {
                rechecked
            } else {
                val effectiveRequest = applyConflictRule(request)
                val warningMessage = buildDeviceWarning(effectiveRequest)
                val runId = UUID.randomUUID().toString()

                _progress.value = PipelineProgress(
                    runId = runId,
                    stage = PipelineStage.FETCHING_FEEDS,
                    triggerType = effectiveRequest.triggerType,
                    statusMessage = "Initializing sync pipeline…",
                    isRunning = true,
                    warningMessage = warningMessage,
                )

                var launched: Deferred<SyncRunRecord>? = null
                launched = coordinatorScope.async {
                    try {
                        engine.execute(
                            request = effectiveRequest,
                            runId = runId,
                            warningMessage = warningMessage,
                        ) { update ->
                            _progress.value = if (update.warningMessage == null && warningMessage != null) {
                                update.copy(warningMessage = warningMessage)
                            } else {
                                update
                            }
                        }
                    } finally {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            stateMutex.withLock {
                                if (activeDeferred === launched) {
                                    activeDeferred = null
                                }
                            }
                        }
                    }
                }
                activeDeferred = launched
                launched
            }
        }

        return try {
            deferredToAwait.await()
        } catch (ce: CancellationException) {
            val current = _progress.value
            if (current.isRunning) {
                _progress.value = current.copy(
                    stage = PipelineStage.CANCELLED,
                    statusMessage = "Sync cancelled.",
                    isRunning = false,
                )
            }
            SyncRunRecord(
                id = current.runId.ifBlank { UUID.randomUUID().toString() },
                triggerType = request.triggerType,
                startedAtEpochMs = System.currentTimeMillis(),
                status = SyncStatus.CANCELLED,
                errorMessage = ce.message ?: "Cancelled",
            )
        }
    }

    fun cancelActiveSync() {
        coordinatorScope.launch {
            val jobToCancel = stateMutex.withLock {
                activeDeferred.also { activeDeferred = null }
            }
            jobToCancel?.cancel(CancellationException("Sync cancelled by user"))
            runCatching { lifecycleManager.releaseAll() }
            val current = _progress.value
            if (current.isRunning) {
                _progress.value = current.copy(
                    stage = PipelineStage.CANCELLED,
                    statusMessage = "Sync cancelled cleanly.",
                    isRunning = false,
                )
            }
        }
    }

    private suspend fun applyConflictRule(request: FetchRequest): FetchRequest {
        if (request.triggerType != SyncTriggerType.SCHEDULED) {
            return request
        }
        val lastFull = runCatching { repository.getLastCompletedFullRun() }.getOrNull() ?: return request
        val finishedAtMs = lastFull.startedAtEpochMs + lastFull.durationMs.coerceAtLeast(0L)
        val elapsedMs = System.currentTimeMillis() - finishedAtMs
        return if (elapsedMs in 0..CONFLICT_WINDOW_MS) {
            request.copy(triggerType = SyncTriggerType.ONDEMAND_DELTA)
        } else {
            request
        }
    }

    private fun buildDeviceWarning(request: FetchRequest): String? {
        if (!request.overrideConstraints) return null
        val health = thermalGovernor.currentSnapshot()
        val warnings = buildList {
            if (health.lowBatteryWarning) {
                add("Low battery (${health.batteryPercent}%): on-device synthesis may drain battery.")
            }
            if (health.isThermalThrottled) {
                add("Device thermal status is ${health.thermalLabel}: inference may throttle or pause.")
            }
        }
        return warnings.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private companion object {
        const val CONFLICT_WINDOW_MS = 30L * 60L * 1000L
    }
}
