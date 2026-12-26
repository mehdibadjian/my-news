package dev.signalengine.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.signalengine.core.aiedge.DeviceBenchmarkRunner
import dev.signalengine.core.aiedge.DeviceHealthSnapshot
import dev.signalengine.core.aiedge.ModelStorageManager
import dev.signalengine.core.aiedge.ThermalGovernor
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.model.BenchmarkResult
import dev.signalengine.core.model.DefaultModelCatalog
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.model.LocalModelState
import dev.signalengine.core.model.ModelRole
import dev.signalengine.core.model.ModelSpec
import dev.signalengine.core.network.DownloadProgress
import dev.signalengine.core.network.ModelDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelManagerScreen(
    preferencesStore: AppPreferencesStore,
    modelStorageManager: ModelStorageManager,
    modelDownloader: ModelDownloader,
    benchmarkRunner: DeviceBenchmarkRunner,
    thermalGovernor: ThermalGovernor,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val activePrimaryId by preferencesStore.activePrimaryModelIdFlow.collectAsStateWithLifecycle(
        initialValue = AppPreferencesStore.DEFAULT_PRIMARY_MODEL_ID,
    )
    val activeEmbeddingId by preferencesStore.activeEmbeddingModelIdFlow.collectAsStateWithLifecycle(
        initialValue = AppPreferencesStore.DEFAULT_EMBEDDING_MODEL_ID,
    )
    val lastBenchmark by preferencesStore.lastBenchmarkResultFlow.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val healthSnapshot by thermalGovernor.state.collectAsStateWithLifecycle()

    val delegatesFlow = remember {
        val flows = DefaultModelCatalog.models.map { spec ->
            preferencesStore.modelDelegateFlow(spec.id)
        }
        combine(flows) { values ->
            DefaultModelCatalog.models.mapIndexed { idx, spec -> spec.id to values[idx] }.toMap()
        }
    }
    val delegatesMap by delegatesFlow.collectAsStateWithLifecycle(initialValue = emptyMap())

    var refreshTick by remember { mutableIntStateOf(0) }
    val localModels = remember(activePrimaryId, activeEmbeddingId, delegatesMap, refreshTick) {
        modelStorageManager.listLocalModels(
            activePrimaryId = activePrimaryId,
            activeEmbeddingId = activeEmbeddingId,
            delegates = delegatesMap,
        )
    }

    val activeDownloads = remember { mutableStateMapOf<String, DownloadProgress>() }
    val downloadJobs = remember { mutableStateMapOf<String, Job>() }

    var safTargetSpec by remember { mutableStateOf<ModelSpec?>(null) }
    var isImportingSaf by remember { mutableStateOf(false) }
    var isBenchmarkRunning by remember { mutableStateOf(false) }

    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val spec = safTargetSpec ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        isImportingSaf = true
        scope.launch {
            val result = modelStorageManager.importFromSafUri(uri, spec.fileName)
            isImportingSaf = false
            result.onSuccess {
                refreshTick++
                Toast.makeText(
                    context,
                    "Imported ${spec.displayName} (${spec.fileName})",
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    "Import failed: ${err.message ?: "unknown error"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        thermalGovernor.currentSnapshot()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "BYOM & Edge AI",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "LiteRT-LM On-Device Models • Hardware Delegates",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "thermal_banner") {
                ThermalHealthBanner(snapshot = healthSnapshot)
            }

            item(key = "benchmark_card") {
                val activeSpec = DefaultModelCatalog.findById(activePrimaryId)
                    ?: DefaultModelCatalog.defaultForRole(ModelRole.PRIMARY_SLM)
                val activePath = activeSpec?.let { modelStorageManager.resolveLocalModelPath(it.id) }
                val activeDelegate = delegatesMap[activePrimaryId] ?: HardwareDelegate.AUTO

                BenchmarkSectionCard(
                    activeSpec = activeSpec,
                    activeModelDownloaded = activePath != null,
                    activeDelegate = activeDelegate,
                    lastBenchmark = lastBenchmark,
                    isRunning = isBenchmarkRunning,
                    onRunBenchmark = {
                        if (isBenchmarkRunning || activeSpec == null) return@BenchmarkSectionCard
                        isBenchmarkRunning = true
                        scope.launch {
                            runCatching {
                                val result = benchmarkRunner.runSynthetic10ItemBenchmark(
                                    modelId = activeSpec.id,
                                    modelPath = activePath,
                                    delegate = activeDelegate,
                                )
                                preferencesStore.saveBenchmarkResult(result)
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    "Benchmark failed: ${err.message ?: "error"}",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            isBenchmarkRunning = false
                        }
                    },
                )
            }

            item(key = "catalog_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Model Catalog (${localModels.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (isImportingSaf) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(
                                text = "Copying SAF model…",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            items(localModels, key = { it.spec.id }) { state ->
                val downloadProgress = activeDownloads[state.spec.id]
                val isDownloading = downloadJobs[state.spec.id]?.isActive == true

                ModelCatalogCard(
                    state = state,
                    downloadProgress = downloadProgress,
                    isDownloading = isDownloading,
                    onDownloadClick = {
                        if (isDownloading) {
                            downloadJobs[state.spec.id]?.cancel()
                            downloadJobs.remove(state.spec.id)
                            activeDownloads.remove(state.spec.id)
                        } else {
                            val job = scope.launch {
                                try {
                                    modelDownloader.downloadModel(
                                        spec = state.spec,
                                        destinationDir = modelStorageManager.modelsDir,
                                    ).collect { progress ->
                                        activeDownloads[state.spec.id] = progress
                                        if (progress.status == "Completed") {
                                            refreshTick++
                                            downloadJobs.remove(state.spec.id)
                                        } else if (progress.status == "Failed") {
                                            downloadJobs.remove(state.spec.id)
                                        }
                                    }
                                } catch (_: CancellationException) {
                                    activeDownloads.remove(state.spec.id)
                                }
                            }
                            downloadJobs[state.spec.id] = job
                        }
                    },
                    onSideLoadClick = {
                        safTargetSpec = state.spec
                        safLauncher.launch(arrayOf("*/*"))
                    },
                    onDeleteClick = {
                        val deleted = modelStorageManager.deleteModel(state.spec)
                        activeDownloads.remove(state.spec.id)
                        if (deleted) {
                            refreshTick++
                            Toast.makeText(
                                context,
                                "Removed ${state.spec.displayName}",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onSelectDelegate = { delegate ->
                        scope.launch {
                            preferencesStore.setModelDelegate(state.spec.id, delegate)
                        }
                    },
                    onSetActive = {
                        scope.launch {
                            when (state.spec.role) {
                                ModelRole.EMBEDDING ->
                                    preferencesStore.setActiveEmbeddingModelId(state.spec.id)
                                ModelRole.PRIMARY_SLM, ModelRole.FAST_TRIAGE ->
                                    preferencesStore.setActivePrimaryModelId(state.spec.id)
                            }
                            Toast.makeText(
                                context,
                                "${state.spec.displayName} set active",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ThermalHealthBanner(snapshot: DeviceHealthSnapshot) {
    val isWarning = snapshot.isThermalThrottled || snapshot.lowBatteryWarning
    val containerColor = when {
        snapshot.isThermalThrottled -> MaterialTheme.colorScheme.errorContainer
        snapshot.lowBatteryWarning -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
    }
    val contentColor = when {
        snapshot.isThermalThrottled -> MaterialTheme.colorScheme.onErrorContainer
        snapshot.lowBatteryWarning -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (isWarning) Icons.Rounded.WarningAmber else Icons.Rounded.Thermostat,
                contentDescription = null,
                tint = contentColor,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Device Health: ${snapshot.thermalLabel} Thermal",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
                Text(
                    text = buildString {
                        append("Battery ${snapshot.batteryPercent}%")
                        if (snapshot.isCharging) append(" (Charging)")
                        if (snapshot.isThermalThrottled) {
                            append(" • Thermal throttling active")
                        } else if (snapshot.lowBatteryWarning) {
                            append(" • Low battery warning")
                        } else {
                            append(" • Ready for on-device NPU/GPU inference")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.9f),
                )
            }
            Icon(
                imageVector = Icons.Rounded.BatteryChargingFull,
                contentDescription = null,
                tint = contentColor.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun BenchmarkSectionCard(
    activeSpec: ModelSpec?,
    activeModelDownloaded: Boolean,
    activeDelegate: HardwareDelegate,
    lastBenchmark: BenchmarkResult?,
    isRunning: Boolean,
    onRunBenchmark: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column {
                        Text(
                            text = "10-Item Synthetic Benchmark",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (activeModelDownloaded) {
                                "${activeSpec?.displayName ?: "SLM"} • ${activeDelegate.displayName}"
                            } else {
                                "Deterministic Fallback (no SLM file loaded)"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Button(
                    onClick = onRunBenchmark,
                    enabled = !isRunning,
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Running")
                    } else {
                        Text("Run Benchmark")
                    }
                }
            }

            if (lastBenchmark != null) {
                val validPct = (lastBenchmark.validJsonRate * 100.0).toInt()
                val formattedDate = remember(lastBenchmark.timestampEpochMs) {
                    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                        .format(Date(lastBenchmark.timestampEpochMs))
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${lastBenchmark.modelId} (${lastBenchmark.delegate.displayName})",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = formattedDate,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BenchmarkMetric("Prefill", String.format(Locale.US, "%.1f t/s", lastBenchmark.prefillTokensPerSec))
                            BenchmarkMetric("Decode", String.format(Locale.US, "%.1f t/s", lastBenchmark.decodeTokensPerSec))
                            BenchmarkMetric("Peak RAM", "${lastBenchmark.peakRamMb} MB")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BenchmarkMetric("Est. 24h Digest", String.format(Locale.US, "%.1f s", lastBenchmark.projected24hDigestSec))
                            BenchmarkMetric("Valid JSON", "$validPct%")
                            Spacer(modifier = Modifier.width(48.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BenchmarkMetric(label: String, value: String) {
    Column {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCatalogCard(
    state: LocalModelState,
    downloadProgress: DownloadProgress?,
    isDownloading: Boolean,
    onDownloadClick: () -> Unit,
    onSideLoadClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onSelectDelegate: (HardwareDelegate) -> Unit,
    onSetActive: () -> Unit,
) {
    val spec = state.spec
    val sizeLabel = remember(spec.sizeBytes) { formatByteSize(spec.sizeBytes) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (state.isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        border = BorderStroke(
            width = if (state.isActive) 1.5.dp else 1.dp,
            color = if (state.isActive) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = spec.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "${spec.role.displayName} • $sizeLabel • ${spec.recommendedMinRamGb}GB+ RAM",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (state.isActive) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "ACTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            if (spec.description.isNotBlank()) {
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Hardware Delegate selector for SLM / Triage models
            if (spec.role != ModelRole.EMBEDDING) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Hardware Delegate",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HardwareDelegate.entries.forEach { delegate ->
                            FilterChip(
                                selected = state.preferredDelegate == delegate,
                                onClick = { onSelectDelegate(delegate) },
                                label = { Text(delegate.displayName) },
                            )
                        }
                    }
                }
            }

            // Download progress if active or failed
            if (downloadProgress != null && (isDownloading || downloadProgress.status == "Failed")) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { downloadProgress.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = downloadProgress.errorMessage ?: downloadProgress.status,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (downloadProgress.status == "Failed") {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${formatByteSize(downloadProgress.downloadedBytes)} / ${formatByteSize(downloadProgress.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isDownloaded) {
                    Button(
                        onClick = onSetActive,
                        enabled = !state.isActive,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (state.isActive) "Active Model" else "Set Active", maxLines = 1)
                    }
                    OutlinedButton(onClick = onSideLoadClick) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "Replace via SAF",
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Replace", maxLines = 1)
                    }
                    IconButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete local model",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    Button(
                        onClick = onDownloadClick,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = if (isDownloading) Icons.Rounded.Close else Icons.Rounded.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isDownloading) "Pause" else "Download HF",
                            maxLines = 1,
                        )
                    }
                    OutlinedButton(onClick = onSideLoadClick) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Side-load", maxLines = 1)
                    }
                    if (!state.isActive) {
                        OutlinedButton(onClick = onSetActive) {
                            Text("Prefer", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f MB", mb)
    }
}
