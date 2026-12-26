package dev.signalengine.feature.digest

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.signalengine.core.aiedge.HybridEmbeddingEngine
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.network.GitHubRepoInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object ArchiveSearchRanker {
    private const val THIRTY_DAYS_MS = 30L * 86_400_000L
    private const val MIN_SEMANTIC_SIMILARITY = 0.14

    fun thirtyDayCutoffMs(nowMs: Long = System.currentTimeMillis()): Long =
        nowMs - THIRTY_DAYS_MS

    fun mergeAndRank(
        ftsHits: List<StoryCluster>,
        candidateEmbeddings: List<Pair<StoryCluster, List<Float>>>,
        queryEmbedding: List<Float>,
        useSemanticBoost: Boolean,
        cosineSimilarity: (List<Float>, List<Float>) -> Double,
        limit: Int = 50,
    ): List<StoryCluster> {
        if (!useSemanticBoost) {
            return ftsHits.take(limit)
        }

        val ftsRankById = HashMap<String, Double>(ftsHits.size)
        val ftsTotal = ftsHits.size.coerceAtLeast(1)
        ftsHits.forEachIndexed { index, cluster ->
            val rankScore = 1.0 - (index.toDouble() / ftsTotal) * 0.45
            ftsRankById[cluster.id] = rankScore
        }

        val candidateMap = LinkedHashMap<String, Pair<StoryCluster, Double>>()

        for (cluster in ftsHits) {
            val ftsScore = ftsRankById[cluster.id] ?: 0.5
            candidateMap[cluster.id] = cluster to (0.55 * ftsScore + (cluster.finalScore / 100.0) * 0.05)
        }

        if (queryEmbedding.isNotEmpty()) {
            for ((cluster, embedding) in candidateEmbeddings) {
                val sim = cosineSimilarity(queryEmbedding, embedding).coerceIn(0.0, 1.0)
                val ftsScore = ftsRankById[cluster.id]
                if (ftsScore != null) {
                    val combined = 0.55 * ftsScore + 0.45 * sim + (cluster.finalScore / 100.0) * 0.05
                    candidateMap[cluster.id] = cluster to combined
                } else if (sim >= MIN_SEMANTIC_SIMILARITY) {
                    val combined = 0.45 * sim + (cluster.finalScore / 100.0) * 0.05
                    candidateMap[cluster.id] = cluster to combined
                }
            }
        }

        return candidateMap.values
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveSearchScreen(
    repository: SignalRepository,
    embeddingEngine: HybridEmbeddingEngine,
    repoInspector: GitHubRepoInspector,
    onOpenUrl: (String) -> Unit,
    onShareStory: (StoryCluster) -> Unit,
    onWatchRepo: (String) -> Unit,
    watchedRepoNames: Set<String> = emptySet(),
    onToggleSave: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    var uiState by remember { mutableStateOf(ArchiveSearchUiState()) }
    var scoreBreakdownCluster by remember { mutableStateOf<StoryCluster?>(null) }
    var repoInspectTarget by remember { mutableStateOf<Pair<StoryCluster, String>?>(null) }

    LaunchedEffect(uiState.query, uiState.useSemanticBoost) {
        val currentQuery = uiState.query.trim()
        val semanticBoost = uiState.useSemanticBoost

        if (currentQuery.isNotEmpty()) {
            delay(180L)
        }

        uiState = uiState.copy(isSearching = true)

        val (results, totalCount) = withContext(Dispatchers.IO) {
            val cutoffMs = ArchiveSearchRanker.thirtyDayCutoffMs()
            val archivedPool = repository.getClustersSince(cutoffMs)
            val total = archivedPool.size

            if (currentQuery.isEmpty()) {
                val recent = archivedPool
                    .sortedWith(
                        compareByDescending<StoryCluster> { it.publishedAtEpochMs }
                            .thenByDescending { it.finalScore },
                    )
                    .take(60)
                return@withContext recent to total
            }

            val ftsHits = repository.searchFts5(currentQuery, limit = 50)
            if (!semanticBoost) {
                return@withContext ftsHits to total
            }

            val queryEmbedding = embeddingEngine.embed(currentQuery)
            val candidateEmbeddings = archivedPool.map { cluster ->
                val vec = if (cluster.embedding.isNotEmpty()) {
                    cluster.embedding
                } else {
                    embeddingEngine.embed(
                        "${cluster.cleanHeadline} ${cluster.takeaway} ${cluster.tags.joinToString(" ")}",
                    )
                }
                cluster to vec
            }

            val ranked = ArchiveSearchRanker.mergeAndRank(
                ftsHits = ftsHits,
                candidateEmbeddings = candidateEmbeddings,
                queryEmbedding = queryEmbedding,
                useSemanticBoost = true,
                cosineSimilarity = embeddingEngine::cosineSimilarity,
                limit = 50,
            )
            ranked to total
        }

        uiState = uiState.copy(
            results = results,
            isSearching = false,
            totalArchivedCount = totalCount,
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "30-Day Archive",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                            ),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OfflineBolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "Offline FTS5 + Vector • ${uiState.totalArchivedCount} stories",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            // Search input
            OutlinedTextField(
                value = uiState.query,
                onValueChange = { nextQuery ->
                    uiState = uiState.copy(query = nextQuery)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                placeholder = {
                    Text("Search headlines, CVEs, repos, tags offline...")
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(
                            onClick = { uiState = uiState.copy(query = "") },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )

            // Semantic Boost Toggle + Result Counter
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FilterChip(
                    selected = uiState.useSemanticBoost,
                    onClick = {
                        uiState = uiState.copy(useSemanticBoost = !uiState.useSemanticBoost)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text("Semantic Boost") },
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Text(
                        text = if (uiState.query.isBlank()) {
                            "Recent ${uiState.results.size}"
                        } else {
                            "${uiState.results.size} matches"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            if (uiState.isSearching) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            if (!uiState.isSearching && uiState.results.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = if (uiState.query.isBlank()) {
                                "No Archived Stories Yet"
                            } else {
                                "No Offline Matches Found"
                            },
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = if (uiState.query.isBlank()) {
                                "Stories synced over the past 30 days are indexed locally with SQLite FTS5 and vector embeddings for instant offline search."
                            } else {
                                "Try another keyword or enable Semantic Boost to match related technical concepts."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = uiState.results,
                        key = { it.id },
                    ) { cluster ->
                        SignalStoryCard(
                            cluster = cluster,
                            onScoreClick = { scoreBreakdownCluster = cluster },
                            onInspectRepoClick = { repoFullName ->
                                repoInspectTarget = cluster to repoFullName
                            },
                            onOpenUrl = onOpenUrl,
                            onToggleSave = {
                                coroutineScope.launch {
                                    if (onToggleSave != null) {
                                        onToggleSave(cluster.id)
                                    } else {
                                        withContext(Dispatchers.IO) {
                                            repository.toggleSaved(cluster.id)
                                        }
                                    }
                                    uiState = uiState.copy(
                                        results = uiState.results.map { item ->
                                            if (item.id == cluster.id) {
                                                item.copy(isSaved = !item.isSaved)
                                            } else {
                                                item
                                            }
                                        },
                                    )
                                }
                            },
                            onShare = { onShareStory(cluster) },
                        )
                    }
                }
            }
        }
    }

    scoreBreakdownCluster?.let { cluster ->
        ScoreBreakdownSheet(
            cluster = cluster,
            onOpenUrl = onOpenUrl,
            onDismiss = { scoreBreakdownCluster = null },
        )
    }

    repoInspectTarget?.let { (cluster, repoFullName) ->
        GitHubRepoQuickInspectSheet(
            cluster = cluster,
            repoFullName = repoFullName,
            repoInspector = repoInspector,
            isWatched = watchedRepoNames.any { it.equals(repoFullName, ignoreCase = true) },
            onOpenUrl = onOpenUrl,
            onWatchRepo = onWatchRepo,
            onDismiss = { repoInspectTarget = null },
        )
    }
}
