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
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    val savedHfToken by preferencesStore.huggingFaceTokenFlow.collectAsStateWithLifecycle(
        initialValue = "",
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
    var isLiveTestRunning by remember { mutableStateOf(false) }
    var liveTestResult by remember { mutableStateOf<DeviceBenchmarkRunner.LiveSanityCheckResult?>(null) }
    var liveTestError by remember { mutableStateOf<String?>(null) }
    var showHfTokenEditor by remember { mutableStateOf(false) }
    var hfTokenInput by remember(savedHfToken) { mutableStateOf(savedHfToken) }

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
                if (spec.role == ModelRole.EMBEDDING) {
                    preferencesStore.setActiveEmbeddingModelId(spec.id)
                } else {
                    preferencesStore.setActivePrimaryModelId(spec.id)
                }
                refreshTick++
                Toast.makeText(
                    context,
                    "Imported & activated ${spec.displayName}",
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

    val activeSpec = DefaultModelCatalog.findById(activePrimaryId)
        ?: DefaultModelCatalog.defaultForRole(ModelRole.PRIMARY_SLM)
    val activePath = remember(activeSpec, refreshTick) {
        activeSpec?.let { modelStorageManager.resolveLocalModelPath(it.id) }
    }
    val activeDelegate = delegatesMap[activePrimaryId] ?: HardwareDelegate.AUTO
    val activeModelDownloaded = activePath != null

    // Ignore stale fallback-era benchmarks (>50k t/s was pure Kotlin heuristic fallback, not real SLM).
    val realBenchmark = lastBenchmark?.takeIf { it.prefillTokensPerSec < 50_000.0 }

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
                            text = "Real LiteRT-LM Runtime • Open Hugging Face Models",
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

            item(key = "live_llm_test_card") {
                LiveLlmTestCard(
                    activeSpec = activeSpec,
                    activeModelDownloaded = activeModelDownloaded,
                    activeDelegate = activeDelegate,
                    isRunning = isLiveTestRunning,
                    result = liveTestResult,
                    errorMessage = liveTestError,
                    onRunTest = {
                        if (isLiveTestRunning || activeSpec == null || !activeModelDownloaded) return@LiveLlmTestCard
                        isLiveTestRunning = true
                        liveTestError = null
                        scope.launch {
                            runCatching {
                                benchmarkRunner.runLiveSanityCheck(
                                    modelId = activeSpec.id,
                                    modelPath = activePath,
                                    delegate = activeDelegate,
                                )
                            }.onSuccess { res ->
                                liveTestResult = res
                            }.onFailure { err ->
                                liveTestError = err.message ?: "LiteRT-LM inference failed"
                            }
                            isLiveTestRunning = false
                        }
                    },
                )
            }

            item(key = "benchmark_card") {
                BenchmarkSectionCard(
                    activeSpec = activeSpec,
                    activeModelDownloaded = activeModelDownloaded,
                    activeDelegate = activeDelegate,
                    lastBenchmark = realBenchmark,
                    isRunning = isBenchmarkRunning,
                    onRunBenchmark = {
                        if (isBenchmarkRunning || activeSpec == null || !activeModelDownloaded) return@BenchmarkSectionCard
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
                                    err.message ?: "Benchmark failed",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            isBenchmarkRunning = false
                        }
                    },
                )
            }

            item(key = "hf_token_card") {
                HuggingFaceTokenCard(
                    hasSavedToken = savedHfToken.isNotBlank(),
                    expanded = showHfTokenEditor,
                    tokenInput = hfTokenInput,
                    onToggleExpanded = { showHfTokenEditor = !showHfTokenEditor },
                    onTokenChange = { hfTokenInput = it },
                    onSaveToken = {
                        scope.launch {
                            preferencesStore.setHuggingFaceToken(hfTokenInput)
                            showHfTokenEditor = false
                            Toast.makeText(
                                context,
                                if (hfTokenInput.isBlank()) "HF token cleared" else "HF token saved locally",
                                Toast.LENGTH_SHORT,
                            ).show()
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
                        text = "LiteRT-LM Catalog (${localModels.size})",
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
                                        bearerToken = savedHfToken.takeIf { it.isNotBlank() },
                                    ).collect { progress ->
                                        activeDownloads[state.spec.id] = progress
                                        if (progress.status == "Completed") {
                                            if (state.spec.role == ModelRole.EMBEDDING) {
                                                preferencesStore.setActiveEmbeddingModelId(state.spec.id)
                                            } else if (!activeModelDownloaded) {
                                                preferencesStore.setActivePrimaryModelId(state.spec.id)
                                            }
                                            refreshTick++
                                            downloadJobs.remove(state.spec.id)
                                            Toast.makeText(
                                                context,
                                                "${state.spec.displayName} downloaded & ready",
                                                Toast.LENGTH_SHORT,
                                            ).show()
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
private fun LiveLlmTestCard(
    activeSpec: ModelSpec?,
    activeModelDownloaded: Boolean,
    activeDelegate: HardwareDelegate,
    isRunning: Boolean,
    result: DeviceBenchmarkRunner.LiveSanityCheckResult?,
    errorMessage: String?,
    onRunTest: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Column {
                        Text(
                            text = "Live LiteRT-LM Verification",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (activeModelDownloaded) {
                                "Ready: ${activeSpec?.displayName} (${activeDelegate.displayName})"
                            } else {
                                "Download any OPEN .litertlm model below (e.g. Qwen3 0.6B)"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Button(
                    onClick = onRunTest,
                    enabled = activeModelDownloaded && !isRunning,
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Running")
                    } else {
                        Text("Test LLM")
                    }
                }
            }

            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (result != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${result.modelId} • ${result.activeDelegate.displayName} • ${result.latencyMs}ms (~${String.format(Locale.US, "%.1f", result.estimatedTokensPerSec)} t/s) • JSON ${if (result.validJson) "VALID" else "RAW"}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            text = result.rawOutput.take(450),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HuggingFaceTokenCard(
    hasSavedToken: Boolean,
    expanded: Boolean,
    tokenInput: String,
    onToggleExpanded: () -> Unit,
    onTokenChange: (String) -> Unit,
    onSaveToken: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = "Hugging Face Token (Optional)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (hasSavedToken) {
                                "Saved locally • unlocks gated Gemma 3 1B downloads"
                            } else {
                                "Not needed for OPEN models (Qwen3 / Gemma 4 E2B / EmbeddingGemma 2)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = onToggleExpanded) {
                    Text(if (expanded) "Hide" else if (hasSavedToken) "Edit" else "Add")
                }
            }

            if (expanded) {
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = onTokenChange,
                    label = { Text("hf_… read token (stored only on-device)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Button(onClick = onSaveToken) {
                        Text("Save Token")
                    }
                }
            }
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
                            text = "10-Item On-Device Benchmark",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (activeModelDownloaded) {
                                "${activeSpec?.displayName ?: "SLM"} • ${activeDelegate.displayName}"
                            } else {
                                "Requires a downloaded .litertlm model"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Button(
                    onClick = onRunBenchmark,
                    enabled = activeModelDownloaded && !isRunning,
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
                        Text("Benchmark")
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
    val isLiveActive = state.isActive && state.isDownloaded

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isLiveActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        border = BorderStroke(
            width = if (isLiveActive) 1.5.dp else 1.dp,
            color = if (isLiveActive) {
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

                Spacer(modifier = Modifier.width(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isLiveActive) {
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
                    } else if (state.isDownloaded) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "READY",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (spec.requiresHfToken) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                            },
                        ) {
                            Text(
                                text = if (spec.requiresHfToken) "HF TOKEN" else "OPEN",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (spec.requiresHfToken) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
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
                            maxLines = 4,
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

            // Clean 2-button actions row so labels never clip or wrap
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
                            text = if (isDownloading) "Pause" else "Download",
                            maxLines = 1,
                        )
                    }
                    OutlinedButton(
                        onClick = onSideLoadClick,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Side-load", maxLines = 1)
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
