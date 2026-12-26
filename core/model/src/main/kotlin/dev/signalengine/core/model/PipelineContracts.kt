package dev.signalengine.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class PipelineStage(val label: String) {
    IDLE("Idle"),
    FETCHING_FEEDS("Fetching Feeds"),
    TRIAGE("Triaging Items"),
    CLUSTERING("Clustering Stories"),
    SLM_SYNTHESIS("On-Device SLM Synthesis"),
    SAVING("Saving Digest"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled"),
    THERMAL_PAUSED("Paused (Thermal)"),
    FAILED("Failed"),
}

@Serializable
data class PipelineProgress(
    val runId: String = "",
    val stage: PipelineStage = PipelineStage.IDLE,
    val triggerType: SyncTriggerType = SyncTriggerType.ONDEMAND_DELTA,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val statusMessage: String = "",
    val itemsFetched: Int = 0,
    val clustersProcessed: Int = 0,
    val totalClusters: Int = 0,
    val isRunning: Boolean = false,
    val warningMessage: String? = null,
    val errorMessage: String? = null,
)

@Serializable
data class ScheduleConfig(
    val enabled: Boolean = true,
    val cadence: ScheduleCadence = ScheduleCadence.EVERY_24H,
    val targetHour: Int = 6,
    val targetMinute: Int = 0,
    val wifiOnly: Boolean = true,
    val chargingOrBatteryOk: Boolean = true,
    val requireIdle: Boolean = false,
    val thermalSafeMode: Boolean = true,
    val emitTaskerBroadcast: Boolean = false,
)

@Serializable
data class FetchRequest(
    val triggerType: SyncTriggerType = SyncTriggerType.ONDEMAND_DELTA,
    val scopedCategory: TechCategory? = null,
    val scopedSourceIds: List<String> = emptyList(),
    val overrideConstraints: Boolean = true,
)

@Serializable
data class RagCitation(
    val clusterId: String,
    val headline: String,
    val canonicalUrl: String,
    val sourceNames: List<String> = emptyList(),
    val digestDate: String = "",
)

@Serializable
data class RagChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val citations: List<RagCitation> = emptyList(),
    val timestampEpochMs: Long = 0L,
    val isStreaming: Boolean = false,
)

@Serializable
data class CustomSourceMapping(
    val itemsPath: String = "",
    val titlePath: String = "",
    val urlPath: String = "",
    val summaryPath: String = "",
    val datePath: String = "",
)
