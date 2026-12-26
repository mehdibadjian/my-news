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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.ConnectorType
import dev.signalengine.core.model.CustomSourceMapping
import dev.signalengine.core.model.ScheduleCadence
import dev.signalengine.core.model.ScheduleConfig
import dev.signalengine.core.model.SourceConfig
import dev.signalengine.core.model.SyncRunRecord
import dev.signalengine.core.model.SyncStatus
import dev.signalengine.core.model.WatchlistEntry
import dev.signalengine.core.model.WatchlistType
import dev.signalengine.core.network.OpmlManager
import dev.signalengine.feature.ingestion.ScheduleManager
import dev.signalengine.feature.sharing.ShareIntentLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

private enum class SettingsSection(val label: String) {
    SOURCES("Sources"),
    SCHEDULE("Schedule"),
    SIGNALS("Watchlist"),
    LOGS("Sync Log"),
}

private val TIER_NAMES = mapOf(
    1 to "Tier 1 • OSS Discovery & Releases",
    2 to "Tier 2 • Engineering Aggregators",
    3 to "Tier 3 • Systems & Deep-Dive Blogs",
    4 to "Tier 4 • Research Papers & Benchmarks",
    5 to "Tier 5 • Security Advisories & CVEs",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SourcesAndSettingsScreen(
    repository: SignalRepository,
    preferencesStore: AppPreferencesStore,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sources by repository.observeSources().collectAsStateWithLifecycle(initialValue = emptyList())
    val scheduleConfig by preferencesStore.scheduleConfigFlow.collectAsStateWithLifecycle(
        initialValue = ScheduleConfig(),
    )
    val watchlist by repository.observeWatchlist().collectAsStateWithLifecycle(initialValue = emptyList())
    val noiseBlocklist by preferencesStore.noiseBlocklistFlow.collectAsStateWithLifecycle(
        initialValue = AppPreferencesStore.DEFAULT_NOISE_BLOCKLIST,
    )
    val darkThemeOverride by preferencesStore.darkThemeOverrideFlow.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val syncRuns by repository.observeSyncRuns(30).collectAsStateWithLifecycle(initialValue = emptyList())

    var activeSection by remember { mutableStateOf(SettingsSection.SOURCES) }
    var showAddSourceDialog by remember { mutableStateOf(false) }

    val opmlImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val importResult = withContext(Dispatchers.IO) {
                runCatching {
                    val xml = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        .orEmpty()
                    val parsed = OpmlManager.parseOpml(xml)
                    if (parsed.isNotEmpty()) {
                        repository.upsertSources(parsed)
                    }
                    parsed.size
                }
            }
            importResult.onSuccess { count ->
                Toast.makeText(
                    context,
                    if (count > 0) "Imported $count sources from OPML" else "No valid OPML feeds found",
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    "OPML import failed: ${err.message ?: "error"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Sources & Automation",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "${sources.count { it.enabled }}/${sources.size} feeds active • ${watchlist.size} watchlist rules",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (activeSection == SettingsSection.SOURCES) {
                        IconButton(onClick = { showAddSourceDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Add custom source",
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                SettingsSection.entries.forEachIndexed { index, section ->
                    SegmentedButton(
                        selected = activeSection == section,
                        onClick = { activeSection = section },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = SettingsSection.entries.size,
                        ),
                        label = {
                            Text(
                                text = section.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }

            when (activeSection) {
                SettingsSection.SOURCES -> SourcesRegistrySection(
                    sources = sources,
                    onToggleSource = { source, enabled ->
                        scope.launch {
                            repository.upsertSource(source.copy(enabled = enabled))
                        }
                    },
                    onWeightChange = { source, weight ->
                        scope.launch {
                            repository.upsertSource(source.copy(trustWeight = weight))
                        }
                    },
                    onDeleteSource = { source ->
                        scope.launch {
                            repository.deleteSource(source.id)
                        }
                    },
                    onAddCustomClick = { showAddSourceDialog = true },
                    onImportOpmlClick = {
                        opmlImportLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                    },
                    onExportOpmlClick = {
                        val opmlXml = OpmlManager.exportOpml(sources)
                        ShareIntentLauncher.shareText(
                            context = context,
                            text = opmlXml,
                            subject = "SignalEngine OPML 2.0 Subscriptions",
                        )
                    },
                )

                SettingsSection.SCHEDULE -> ScheduleAutomationSection(
                    config = scheduleConfig,
                    darkThemeOverride = darkThemeOverride,
                    onUpdateSchedule = { updated ->
                        scope.launch {
                            preferencesStore.updateScheduleConfig(updated)
                            ScheduleManager.applySchedule(context, updated)
                        }
                    },
                    onUpdateTheme = { override ->
                        scope.launch {
                            preferencesStore.setDarkThemeOverride(override)
                        }
                    },
                )

                SettingsSection.SIGNALS -> WatchlistAndBlocklistSection(
                    watchlist = watchlist,
                    noiseBlocklist = noiseBlocklist,
                    onAddWatchlist = { type, value, weight ->
                        scope.launch {
                            repository.upsertWatchlist(
                                WatchlistEntry(
                                    id = "wl_${UUID.randomUUID()}",
                                    type = type,
                                    value = value.trim(),
                                    boostWeight = weight,
                                ),
                            )
                        }
                    },
                    onDeleteWatchlist = { id ->
                        scope.launch {
                            repository.deleteWatchlist(id)
                        }
                    },
                    onUpdateBlocklist = { updatedTerms ->
                        scope.launch {
                            preferencesStore.setNoiseBlocklist(updatedTerms)
                        }
                    },
                )

                SettingsSection.LOGS -> SyncAuditLogSection(syncRuns = syncRuns)
            }
        }
    }

    if (showAddSourceDialog) {
        AddCustomSourceDialog(
            onDismiss = { showAddSourceDialog = false },
            onSave = { source ->
                scope.launch {
                    repository.upsertSource(source)
                    showAddSourceDialog = false
                    Toast.makeText(context, "Added ${source.name}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

@Composable
private fun SourcesRegistrySection(
    sources: List<SourceConfig>,
    onToggleSource: (SourceConfig, Boolean) -> Unit,
    onWeightChange: (SourceConfig, Double) -> Unit,
    onDeleteSource: (SourceConfig) -> Unit,
    onAddCustomClick: () -> Unit,
    onImportOpmlClick: () -> Unit,
    onExportOpmlClick: () -> Unit,
) {
    val grouped = remember(sources) {
        (1..5).mapNotNull { tier ->
            val tierSources = sources.filter { it.tier == tier }.sortedBy { it.name }
            if (tierSources.isEmpty()) null else tier to tierSources
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "opml_actions") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Feed Management & OPML 2.0",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onAddCustomClick,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add Feed", maxLines = 1)
                        }
                        OutlinedButton(onClick = onImportOpmlClick) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Import", maxLines = 1)
                        }
                        OutlinedButton(onClick = onExportOpmlClick) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Export", maxLines = 1)
                        }
                    }
                }
            }
        }

        grouped.forEach { (tier, tierSources) ->
            item(key = "tier_header_$tier") {
                Text(
                    text = TIER_NAMES[tier] ?: "Tier $tier",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
            }
            items(tierSources, key = { it.id }) { source ->
                SourceRegistryCard(
                    source = source,
                    onToggle = { enabled -> onToggleSource(source, enabled) },
                    onWeightChange = { weight -> onWeightChange(source, weight) },
                    onDelete = { onDeleteSource(source) },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun SourceRegistryCard(
    source: SourceConfig,
    onToggle: (Boolean) -> Unit,
    onWeightChange: (Double) -> Unit,
    onDelete: () -> Unit,
) {
    var sliderValue by remember(source.id, source.trustWeight) {
        mutableStateOf(source.trustWeight.toFloat().coerceIn(0.5f, 2.0f))
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RssFeed,
                        contentDescription = null,
                        tint = if (source.enabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = source.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${source.connectorType.name} • ${source.url}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete source",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Switch(
                    checked = source.enabled,
                    onCheckedChange = onToggle,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Trust ${String.format(Locale.US, "%.2fx", sliderValue)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = sliderValue,
                    onValueChange = { raw ->
                        sliderValue = ((raw * 20f).roundToInt() / 20f).coerceIn(0.5f, 2.0f)
                    },
                    onValueChangeFinished = {
                        onWeightChange(sliderValue.toDouble())
                    },
                    valueRange = 0.5f..2.0f,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleAutomationSection(
    config: ScheduleConfig,
    darkThemeOverride: Boolean?,
    onUpdateSchedule: (ScheduleConfig) -> Unit,
    onUpdateTheme: (Boolean?) -> Unit,
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text(
                                text = "Scheduled Background Digest",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (config.enabled) "Active via WorkManager" else "Disabled (manual sync only)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(
                        checked = config.enabled,
                        onCheckedChange = { enabled ->
                            onUpdateSchedule(config.copy(enabled = enabled))
                            Toast.makeText(
                                context,
                                if (enabled) "Scheduled digest enabled" else "Scheduled digest paused",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Text(
                    text = "Cadence",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScheduleCadence.entries.forEach { cadence ->
                        FilterChip(
                            selected = config.cadence == cadence,
                            onClick = { onUpdateSchedule(config.copy(cadence = cadence)) },
                            label = { Text(cadence.label) },
                        )
                    }
                }

                // Target Time Stepper
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Target Window Start",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = String.format(Locale.US, "%02d:%02d local time", config.targetHour, config.targetMinute),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                val nextHour = (config.targetHour + 23) % 24
                                onUpdateSchedule(config.copy(targetHour = nextHour))
                            },
                        ) { Text("-1h") }
                        OutlinedButton(
                            onClick = {
                                val nextHour = (config.targetHour + 1) % 24
                                onUpdateSchedule(config.copy(targetHour = nextHour))
                            },
                        ) { Text("+1h") }
                        OutlinedButton(
                            onClick = {
                                val nextMin = (config.targetMinute + 15) % 60
                                onUpdateSchedule(config.copy(targetMinute = nextMin))
                            },
                        ) { Text("+15m") }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                ScheduleToggleRow(
                    title = "Wi-Fi Only",
                    subtitle = "Require unmetered network for scheduled sync",
                    checked = config.wifiOnly,
                    onCheckedChange = { onUpdateSchedule(config.copy(wifiOnly = it)) },
                )
                ScheduleToggleRow(
                    title = "Battery / Charging Guard",
                    subtitle = "Defer scheduled synthesis when battery is low",
                    checked = config.chargingOrBatteryOk,
                    onCheckedChange = { onUpdateSchedule(config.copy(chargingOrBatteryOk = it)) },
                )
                ScheduleToggleRow(
                    title = "Require Device Idle",
                    subtitle = "Run scheduled synthesis only while device is idle",
                    checked = config.requireIdle,
                    onCheckedChange = { onUpdateSchedule(config.copy(requireIdle = it)) },
                )
                ScheduleToggleRow(
                    title = "Thermal-Safe Mode",
                    subtitle = "Pause SLM inference if thermal status reaches Moderate+",
                    checked = config.thermalSafeMode,
                    onCheckedChange = { onUpdateSchedule(config.copy(thermalSafeMode = it)) },
                )
                ScheduleToggleRow(
                    title = "Tasker / Broadcast Hook",
                    subtitle = "Emit dev.signalengine.ACTION_DIGEST_READY on completion",
                    checked = config.emitTaskerBroadcast,
                    onCheckedChange = { onUpdateSchedule(config.copy(emitTaskerBroadcast = it)) },
                )
            }
        }

        // Theme Preference Card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                val themeOptions = listOf<Pair<Boolean?, String>>(
                    null to "System",
                    true to "Dark",
                    false to "Light",
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    themeOptions.forEachIndexed { index, (value, label) ->
                        SegmentedButton(
                            selected = darkThemeOverride == value,
                            onClick = { onUpdateTheme(value) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = themeOptions.size,
                            ),
                            label = { Text(label) },
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun ScheduleToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchlistAndBlocklistSection(
    watchlist: List<WatchlistEntry>,
    noiseBlocklist: List<String>,
    onAddWatchlist: (WatchlistType, String, Double) -> Unit,
    onDeleteWatchlist: (String) -> Unit,
    onUpdateBlocklist: (List<String>) -> Unit,
) {
    var watchType by remember { mutableStateOf(WatchlistType.GITHUB_REPO) }
    var watchValue by remember { mutableStateOf("") }
    var watchBoost by remember { mutableStateOf(1.5f) }
    var blockTermInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "watchlist_builder") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Visibility, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Signal Affinity Watchlist",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WatchlistType.entries.forEach { type ->
                            FilterChip(
                                selected = watchType == type,
                                onClick = { watchType = type },
                                label = { Text(type.name.replace('_', ' ')) },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = watchValue,
                        onValueChange = { watchValue = it },
                        label = {
                            Text(
                                when (watchType) {
                                    WatchlistType.GITHUB_REPO -> "owner/repo (e.g. google-ai-edge/LiteRT-LM)"
                                    WatchlistType.KEYWORD -> "Keyword (e.g. rust, eBPF, quantization)"
                                    WatchlistType.CVE_ECOSYSTEM -> "Ecosystem (e.g. openssl, kubernetes, npm)"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Boost ${String.format(Locale.US, "%.1fx", watchBoost)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        )
                        Slider(
                            value = watchBoost,
                            onValueChange = { watchBoost = ((it * 10f).roundToInt() / 10f).coerceIn(1.1f, 2.5f) },
                            valueRange = 1.1f..2.5f,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                if (watchValue.isNotBlank()) {
                                    onAddWatchlist(watchType, watchValue, watchBoost.toDouble())
                                    watchValue = ""
                                }
                            },
                            enabled = watchValue.isNotBlank(),
                        ) {
                            Text("Add")
                        }
                    }
                }
            }
        }

        if (watchlist.isNotEmpty()) {
            items(watchlist, key = { it.id }) { entry ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.value,
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${entry.type.name} • ${String.format(Locale.US, "%.1fx", entry.boostWeight)} score boost",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(onClick = { onDeleteWatchlist(entry.id) }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Remove watchlist entry",
                            )
                        }
                    }
                }
            }
        }

        item(key = "noise_blocklist") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Noise Blocklist (${noiseBlocklist.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        TextButton(
                            onClick = { onUpdateBlocklist(AppPreferencesStore.DEFAULT_NOISE_BLOCKLIST) },
                        ) {
                            Text("Reset Defaults")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = blockTermInput,
                            onValueChange = { blockTermInput = it },
                            label = { Text("Block phrase (e.g. sponsored)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val cleaned = blockTermInput.trim()
                                if (cleaned.isNotEmpty()) {
                                    onUpdateBlocklist(noiseBlocklist + cleaned)
                                    blockTermInput = ""
                                }
                            },
                            enabled = blockTermInput.isNotBlank(),
                        ) {
                            Text("Add")
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        noiseBlocklist.forEach { term ->
                            InputChip(
                                selected = false,
                                onClick = {
                                    onUpdateBlocklist(noiseBlocklist.filterNot { it == term })
                                },
                                label = { Text(term) },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove $term",
                                        modifier = Modifier.size(14.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun SyncAuditLogSection(syncRuns: List<SyncRunRecord>) {
    if (syncRuns.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "No Sync Runs Recorded Yet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Trigger a 24h fetch or delta sync to see pipeline telemetry and inference duration.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(syncRuns, key = { it.id }) { run ->
            val startedStr = remember(run.startedAtEpochMs) {
                SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault())
                    .format(Date(run.startedAtEpochMs))
            }
            val statusColor = when (run.status) {
                SyncStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
                SyncStatus.RUNNING -> MaterialTheme.colorScheme.primary
                SyncStatus.THERMAL_PAUSED -> MaterialTheme.colorScheme.tertiary
                SyncStatus.CANCELLED, SyncStatus.FAILED -> MaterialTheme.colorScheme.error
            }
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = run.triggerType.name,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = statusColor.copy(alpha = 0.16f),
                        ) {
                            Text(
                                text = run.status.name,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(
                        text = "$startedStr • ${run.durationMs / 1000.0}s • ${run.itemsIngested} items -> ${run.clustersCreated} clusters",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Model: ${run.modelId}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    run.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddCustomSourceDialog(
    onDismiss: () -> Unit,
    onSave: (SourceConfig) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var tier by remember { mutableIntStateOf(3) }
    var connectorType by remember { mutableStateOf(ConnectorType.RSS) }
    var trustWeight by remember { mutableDoubleStateOf(1.10) }

    var itemsPath by remember { mutableStateOf("") }
    var titlePath by remember { mutableStateOf("") }
    var urlPath by remember { mutableStateOf("") }
    var summaryPath by remember { mutableStateOf("") }

    val showMappingFields = connectorType == ConnectorType.CUSTOM_JSON ||
        connectorType == ConnectorType.CUSTOM_HTML ||
        connectorType == ConnectorType.HTML_ADAPTER

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Custom Source") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Source Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Feed or Endpoint URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Tier (1–5)", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..5).forEach { t ->
                        FilterChip(
                            selected = tier == t,
                            onClick = { tier = t },
                            label = { Text("T$t") },
                        )
                    }
                }

                Text("Connector Type", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ConnectorType.RSS,
                        ConnectorType.ATOM,
                        ConnectorType.GITHUB_RELEASES,
                        ConnectorType.CUSTOM_JSON,
                        ConnectorType.CUSTOM_HTML,
                    ).forEach { type ->
                        FilterChip(
                            selected = connectorType == type,
                            onClick = { connectorType = type },
                            label = { Text(type.name) },
                        )
                    }
                }

                if (showMappingFields) {
                    Text(
                        text = "Optional Field Selectors (JSON path or CSS selector)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = itemsPath,
                        onValueChange = { itemsPath = it },
                        label = { Text("Items path / CSS container") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = titlePath,
                        onValueChange = { titlePath = it },
                        label = { Text("Title path / selector") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = urlPath,
                        onValueChange = { urlPath = it },
                        label = { Text("URL path / selector") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = summaryPath,
                        onValueChange = { summaryPath = it },
                        label = { Text("Summary path / selector") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = name.trim()
                    val cleanUrl = url.trim()
                    if (cleanName.isNotEmpty() && cleanUrl.isNotEmpty()) {
                        val mappingJson = if (showMappingFields &&
                            listOf(itemsPath, titlePath, urlPath, summaryPath).any { it.isNotBlank() }
                        ) {
                            Json.encodeToString(
                                CustomSourceMapping(
                                    itemsPath = itemsPath.trim(),
                                    titlePath = titlePath.trim(),
                                    urlPath = urlPath.trim(),
                                    summaryPath = summaryPath.trim(),
                                ),
                            )
                        } else {
                            null
                        }
                        onSave(
                            SourceConfig(
                                id = "custom_${UUID.randomUUID().toString().take(8)}",
                                name = cleanName,
                                tier = tier,
                                url = cleanUrl,
                                connectorType = connectorType,
                                trustWeight = trustWeight,
                                enabled = true,
                                customMappingJson = mappingJson,
                            ),
                        )
                    }
                },
                enabled = name.isNotBlank() && url.isNotBlank(),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
