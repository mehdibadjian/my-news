package dev.signalengine.feature.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.signalengine.core.database.SignalDatabase
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.core.model.StoryCluster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_WIDGET_CLUSTERS = 5
private const val EXTRA_CLUSTER_ID = "extra_cluster_id"

class SignalDigestWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = loadWidgetSnapshot(context)
        provideContent {
            GlanceTheme {
                SignalDigestWidgetContent(
                    clusters = snapshot.clusters,
                    lastSyncEpochMs = snapshot.lastSyncEpochMs,
                )
            }
        }
    }

    private suspend fun loadWidgetSnapshot(context: Context): WidgetSnapshot {
        return try {
            withContext(Dispatchers.IO) {
                val repository = WidgetRepositoryProvider.get(context)
                val topClusters = repository.observeLatestClusters(limit = MAX_WIDGET_CLUSTERS).first()
                val lastRun = repository.getLastCompletedRun()
                val lastSyncEpochMs = lastRun?.let { run ->
                    run.startedAtEpochMs + run.durationMs.coerceAtLeast(0L)
                }
                WidgetSnapshot(
                    clusters = topClusters,
                    lastSyncEpochMs = lastSyncEpochMs,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            WidgetSnapshot(clusters = emptyList(), lastSyncEpochMs = null)
        }
    }

    private data class WidgetSnapshot(
        val clusters: List<StoryCluster>,
        val lastSyncEpochMs: Long?,
    )
}

internal object WidgetRepositoryProvider {
    @Volatile
    private var repository: SignalRepository? = null

    fun get(context: Context): SignalRepository {
        return repository ?: synchronized(this) {
            repository ?: SignalRepository(
                SignalDatabase.create(context.applicationContext),
            ).also { repository = it }
        }
    }
}

class SignalDigestWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SignalDigestWidget()
}

class DeltaSyncActionCallback : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        WidgetSyncContract.sendDeltaSyncBroadcast(context)
    }
}

object SignalWidgetUpdater {
    suspend fun refreshAll(context: Context) {
        SignalDigestWidget().updateAll(context)
    }
}

@Composable
private fun SignalDigestWidgetContent(
    clusters: List<StoryCluster>,
    lastSyncEpochMs: Long?,
) {
    val context = LocalContext.current
    val widgetSize = LocalSize.current
    val maxHeadlines = visibleHeadlineCount(widgetSize.height)
    val visibleClusters = clusters.take(maxHeadlines)
    val compactHeadlines = maxHeadlines >= 5 || widgetSize.height < 180.dp

    val syncStatusText = lastSyncEpochMs?.let { timestamp ->
        "Synced ${formatRelativeTimestamp(timestamp, System.currentTimeMillis())}"
    } ?: context.getString(R.string.widget_not_synced)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        WidgetHeader(
            title = context.getString(R.string.widget_digest_title),
            syncStatusText = syncStatusText,
            syncButtonLabel = context.getString(R.string.widget_sync_button),
            onHeaderClickIntent = createLaunchAppIntent(context),
        )

        Spacer(modifier = GlanceModifier.height(8.dp))

        if (visibleClusters.isEmpty()) {
            EmptyDigestState(
                message = context.getString(R.string.widget_empty_message),
                launchIntent = createLaunchAppIntent(context),
            )
        } else {
            Column(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
            ) {
                visibleClusters.forEachIndexed { index, cluster ->
                    DigestHeadlineRow(
                        cluster = cluster,
                        maxLines = if (compactHeadlines) 1 else 2,
                        launchIntent = createLaunchAppIntent(context, cluster.id),
                    )
                    if (index < visibleClusters.lastIndex) {
                        Spacer(modifier = GlanceModifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetHeader(
    title: String,
    syncStatusText: String,
    syncButtonLabel: String,
    onHeaderClickIntent: Intent,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(actionStartActivity(onHeaderClickIntent)),
        ) {
            Text(
                text = title,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Text(
                text = syncStatusText,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        }

        Spacer(modifier = GlanceModifier.width(8.dp))

        Row(
            modifier = GlanceModifier
                .background(GlanceTheme.colors.primaryContainer)
                .cornerRadius(14.dp)
                .clickable(actionRunCallback<DeltaSyncActionCallback>())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_tile_sync_pulse),
                contentDescription = syncButtonLabel,
                modifier = GlanceModifier.size(14.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
            )
            Spacer(modifier = GlanceModifier.width(4.dp))
            Text(
                text = syncButtonLabel,
                style = TextStyle(
                    color = GlanceTheme.colors.onPrimaryContainer,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DigestHeadlineRow(
    cluster: StoryCluster,
    maxLines: Int,
    launchIntent: Intent,
) {
    val isHighSignal = cluster.finalScore >= 80.0
    val badgeBg = if (isHighSignal) {
        GlanceTheme.colors.primaryContainer
    } else {
        GlanceTheme.colors.secondaryContainer
    }
    val badgeFg = if (isHighSignal) {
        GlanceTheme.colors.onPrimaryContainer
    } else {
        GlanceTheme.colors.onSecondaryContainer
    }

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(12.dp)
            .clickable(actionStartActivity(launchIntent))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = GlanceModifier
                .background(badgeBg)
                .cornerRadius(8.dp)
                .padding(horizontal = 6.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = formatScoreBadge(cluster.finalScore),
                style = TextStyle(
                    color = badgeFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }

        Spacer(modifier = GlanceModifier.width(8.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = cluster.primaryCategory.shortLabel,
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
            )
            Text(
                text = cluster.cleanHeadline,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = maxLines,
            )
        }
    }
}

@Composable
private fun EmptyDigestState(
    message: String,
    launchIntent: Intent,
) {
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(12.dp)
            .clickable(actionStartActivity(launchIntent))
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 12.sp,
            ),
            maxLines = 3,
        )
    }
}

internal fun visibleHeadlineCount(height: Dp): Int = when {
    height < 190.dp -> 3
    height < 260.dp -> 4
    else -> 5
}

internal fun formatScoreBadge(score: Double): String {
    val safeScore = if (score.isFinite() && score > 0.0) score else 0.0
    return if (safeScore >= 10.0 || safeScore == 0.0) {
        safeScore.roundToInt().toString()
    } else {
        String.format(Locale.US, "%.1f", safeScore)
    }
}

internal fun formatRelativeTimestamp(
    timestampEpochMs: Long,
    nowEpochMs: Long = System.currentTimeMillis(),
): String {
    val deltaMs = (nowEpochMs - timestampEpochMs).coerceAtLeast(0L)
    return when {
        deltaMs < 60_000L -> "Just now"
        deltaMs < 3_600_000L -> "${deltaMs / 60_000L}m ago"
        deltaMs < 86_400_000L -> "${deltaMs / 3_600_000L}h ago"
        else -> "${deltaMs / 86_400_000L}d ago"
    }
}

internal fun createLaunchAppIntent(
    context: Context,
    clusterId: String? = null,
): Intent {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?: Intent(WidgetSyncContract.ACTION_OPEN_DIGEST).setPackage(context.packageName)
    return launchIntent.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (!clusterId.isNullOrBlank()) {
            putExtra(EXTRA_CLUSTER_ID, clusterId)
        }
    }
}
