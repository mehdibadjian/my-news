package dev.signalengine.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.signalengine.app.ui.ExportDigestSheet
import dev.signalengine.app.ui.ModelManagerScreen
import dev.signalengine.app.ui.SourcesAndSettingsScreen
import dev.signalengine.app.ui.theme.SignalEngineTheme
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.model.DefaultModelCatalog
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.SyncTriggerType
import dev.signalengine.core.model.TechCategory
import dev.signalengine.core.model.WatchlistEntry
import dev.signalengine.core.model.WatchlistType
import dev.signalengine.feature.digest.ArchiveSearchScreen
import dev.signalengine.feature.digest.DigestFeedUiState
import dev.signalengine.feature.digest.DigestHomeScreen
import dev.signalengine.feature.digest.FeedGroupingMode
import dev.signalengine.feature.digest.ScoreBreakdownSheet
import dev.signalengine.feature.ragchat.RagChatScreen
import dev.signalengine.feature.sharing.DigestExportEngine
import dev.signalengine.feature.sharing.ShareIntentLauncher
import kotlinx.coroutines.launch

private enum class AppTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    DIGEST("digest", "Digest", Icons.Rounded.Bolt),
    ARCHIVE("archive", "Archive", Icons.Rounded.History),
    ASK_AI("rag_chat", "Ask AI", Icons.Rounded.AutoAwesome),
    MODELS("models", "Models", Icons.Rounded.Memory),
    SOURCES("sources", "Sources", Icons.Rounded.Tune),
}

class MainActivity : ComponentActivity() {

    private var pendingShortcutAction by mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        handleIncomingIntent(intent)

        val app = application as SignalEngineApp
        val container = app.container

        setContent {
            val darkThemeOverride by container.preferencesStore.darkThemeOverrideFlow
                .collectAsStateWithLifecycle(initialValue = null)

            SignalEngineTheme(darkThemeOverride = darkThemeOverride) {
                SignalEngineRoot(
                    app = app,
                    container = container,
                    pendingShortcutAction = pendingShortcutAction,
                    onConsumeShortcutAction = { pendingShortcutAction = null },
                )
            }
        }

        window?.decorView?.post {
            requestNotificationPermissionIfNeeded()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action == ACTION_SHORTCUT_SYNC || action == ACTION_SHORTCUT_RAG) {
            pendingShortcutAction = action
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isFinishing && !isDestroyed) {
            runCatching {
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    companion object {
        const val ACTION_SHORTCUT_SYNC = "dev.signalengine.ACTION_SHORTCUT_SYNC"
        const val ACTION_SHORTCUT_RAG = "dev.signalengine.ACTION_SHORTCUT_RAG"
    }
}

@Composable
private fun SignalEngineRoot(
    app: SignalEngineApp,
    container: AppContainer,
    pendingShortcutAction: String?,
    onConsumeShortcutAction: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: AppTab.DIGEST.route

    val clusters by container.repository.observeLatestClusters(150)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val sources by container.repository.observeSources()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val watchlist by container.repository.observeWatchlist()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val syncRuns by container.repository.observeSyncRuns(5)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val pipelineProgress by container.syncCoordinator.progress
        .collectAsStateWithLifecycle()
    val healthSnapshot by container.thermalGovernor.state
        .collectAsStateWithLifecycle()
    val activePrimaryModelId by container.preferencesStore.activePrimaryModelIdFlow
        .collectAsStateWithLifecycle(initialValue = AppPreferencesStore.DEFAULT_PRIMARY_MODEL_ID)

    var groupingMode by remember { mutableStateOf(FeedGroupingMode.TOP_OVERALL) }
    var selectedCategory by remember { mutableStateOf<TechCategory?>(null) }
    var showExportSheet by remember { mutableStateOf(false) }
    var citedClusterSheet by remember { mutableStateOf<StoryCluster?>(null) }

    val watchedRepoNames = remember(watchlist) {
        watchlist
            .filter { it.type == WatchlistType.GITHUB_REPO }
            .map { it.value }
            .toSet()
    }

    val activeModelDownloaded = remember(activePrimaryModelId, clusters.size, pipelineProgress.isRunning) {
        container.modelStorageManager.resolveLocalModelPath(activePrimaryModelId) != null
    }
    val activeModelLabel = remember(activePrimaryModelId, activeModelDownloaded) {
        if (activeModelDownloaded) {
            DefaultModelCatalog.findById(activePrimaryModelId)?.displayName ?: activePrimaryModelId
        } else {
            "Deterministic Engine"
        }
    }

    val lastSyncTimestampMs = remember(syncRuns) {
        syncRuns.firstOrNull { it.durationMs > 0L || it.clustersCreated > 0 }
            ?.let { it.startedAtEpochMs + it.durationMs.coerceAtLeast(0L) }
    }

    val thermalWarning = remember(healthSnapshot) {
        when {
            healthSnapshot.isThermalThrottled ->
                "Thermal status: ${healthSnapshot.thermalLabel}. On-device synthesis will pace safely."
            healthSnapshot.lowBatteryWarning ->
                "Battery at ${healthSnapshot.batteryPercent}% (unplugged)."
            else -> null
        }
    }

    val triggerFetch: (FetchRequest) -> Unit = { request ->
        scope.launch {
            container.syncCoordinator.runSync(request)
            app.onDigestUpdated()
        }
    }

    val watchRepo: (String) -> Unit = { repoFullName ->
        val trimmed = repoFullName.trim()
        if (trimmed.isNotEmpty()) {
            scope.launch {
                val id = "repo_${trimmed.lowercase().replace('/', '_')}"
                container.repository.upsertWatchlist(
                    WatchlistEntry(
                        id = id,
                        type = WatchlistType.GITHUB_REPO,
                        value = trimmed,
                        boostWeight = 1.6,
                    ),
                )
            }
        }
    }

    val navigateToTab: (AppTab) -> Unit = { tab ->
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(pendingShortcutAction) {
        when (pendingShortcutAction) {
            MainActivity.ACTION_SHORTCUT_SYNC -> {
                navigateToTab(AppTab.DIGEST)
                triggerFetch(
                    FetchRequest(
                        triggerType = SyncTriggerType.ONDEMAND_DELTA,
                        overrideConstraints = true,
                    ),
                )
                onConsumeShortcutAction()
            }
            MainActivity.ACTION_SHORTCUT_RAG -> {
                navigateToTab(AppTab.ASK_AI)
                onConsumeShortcutAction()
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = { navigateToTab(tab) },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            NavHost(
                navController = navController,
                startDestination = AppTab.DIGEST.route,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(AppTab.DIGEST.route) {
                    DigestHomeScreen(
                        uiState = DigestFeedUiState(
                            clusters = clusters,
                            groupingMode = groupingMode,
                            selectedCategory = selectedCategory,
                            progress = pipelineProgress,
                            lastSyncTimestampMs = lastSyncTimestampMs,
                            activeModelLabel = activeModelLabel,
                            thermalWarning = thermalWarning,
                        ),
                        sources = sources,
                        repoInspector = container.repoInspector,
                        onGroupingModeChange = { groupingMode = it },
                        onCategorySelect = { selectedCategory = it },
                        onTriggerFetch = triggerFetch,
                        onCancelFetch = { container.syncCoordinator.cancelActiveSync() },
                        onToggleSave = { clusterId ->
                            scope.launch {
                                container.repository.toggleSaved(clusterId)
                                app.onDigestUpdated()
                            }
                        },
                        onOpenUrl = { url -> ShareIntentLauncher.openUrl(context, url) },
                        onShareStory = { cluster ->
                            val formatted = DigestExportEngine.formatSingleStoryMessaging(cluster)
                            ShareIntentLauncher.shareText(
                                context = context,
                                text = formatted,
                                subject = cluster.cleanHeadline,
                            )
                        },
                        onExportDigest = { showExportSheet = true },
                        onWatchRepo = watchRepo,
                        watchedRepoNames = watchedRepoNames,
                    )
                }

                composable(AppTab.ARCHIVE.route) {
                    ArchiveSearchScreen(
                        repository = container.repository,
                        embeddingEngine = container.embeddingEngine,
                        repoInspector = container.repoInspector,
                        onOpenUrl = { url -> ShareIntentLauncher.openUrl(context, url) },
                        onShareStory = { cluster ->
                            val formatted = DigestExportEngine.formatSingleStoryMessaging(cluster)
                            ShareIntentLauncher.shareText(
                                context = context,
                                text = formatted,
                                subject = cluster.cleanHeadline,
                            )
                        },
                        onWatchRepo = watchRepo,
                        watchedRepoNames = watchedRepoNames,
                        onToggleSave = { clusterId ->
                            scope.launch {
                                container.repository.toggleSaved(clusterId)
                                app.onDigestUpdated()
                            }
                        },
                    )
                }

                composable(AppTab.ASK_AI.route) {
                    RagChatScreen(
                        controller = container.ragController,
                        onOpenUrl = { url -> ShareIntentLauncher.openUrl(context, url) },
                        onSelectCluster = { clusterId ->
                            scope.launch {
                                val found = container.repository.getClusterById(clusterId)
                                if (found != null) {
                                    citedClusterSheet = found
                                } else {
                                    navigateToTab(AppTab.DIGEST)
                                }
                            }
                        },
                    )
                }

                composable(AppTab.MODELS.route) {
                    ModelManagerScreen(
                        preferencesStore = container.preferencesStore,
                        modelStorageManager = container.modelStorageManager,
                        modelDownloader = container.modelDownloader,
                        benchmarkRunner = container.benchmarkRunner,
                        thermalGovernor = container.thermalGovernor,
                    )
                }

                composable(AppTab.SOURCES.route) {
                    SourcesAndSettingsScreen(
                        repository = container.repository,
                        preferencesStore = container.preferencesStore,
                    )
                }
            }
        }
    }

    if (showExportSheet) {
        ExportDigestSheet(
            clusters = clusters,
            activeModelId = if (activeModelDownloaded) activePrimaryModelId else "deterministic",
            initialCategory = selectedCategory,
            onDismiss = { showExportSheet = false },
        )
    }

    citedClusterSheet?.let { cluster ->
        ScoreBreakdownSheet(
            cluster = cluster,
            onOpenUrl = { url -> ShareIntentLauncher.openUrl(context, url) },
            onDismiss = { citedClusterSheet = null },
        )
    }
}
