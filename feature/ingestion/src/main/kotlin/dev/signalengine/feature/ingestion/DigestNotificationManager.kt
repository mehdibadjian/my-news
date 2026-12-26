package dev.signalengine.feature.ingestion

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.StoryCluster
import dev.signalengine.core.model.SyncTriggerType
import java.util.Locale

class DigestNotificationManager(
    private val context: Context,
) {
    private val appContext: Context = context.applicationContext
    private val systemNotificationManager: NotificationManager? =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    fun ensureChannels() {
        val manager = systemNotificationManager ?: return
        val progressChannel = NotificationChannel(
            CHANNEL_SYNC_PROGRESS,
            "Sync & Inference Progress",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Background feed ingestion and on-device SLM synthesis progress."
            setShowBadge(false)
        }

        val digestChannel = NotificationChannel(
            CHANNEL_DIGEST_READY,
            "Daily Digest Ready",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Notifications when a new SignalEngine technical digest is ready."
        }

        manager.createNotificationChannel(progressChannel)
        manager.createNotificationChannel(digestChannel)
    }

    fun buildForegroundInfo(
        runId: String,
        stageLabel: String,
        detail: String,
    ): ForegroundInfo {
        ensureChannels()
        val openPendingIntent = buildOpenDigestPendingIntent(requestCode = 100)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_SYNC_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("SignalEngine • $stageLabel")
            .setContentText(detail.ifBlank { "Run $runId in progress" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail.ifBlank { stageLabel }))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

        return ForegroundInfo(
            NOTIFICATION_ID_SYNC,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    fun postDigestReadyNotification(
        clusters: List<StoryCluster>,
        digestDate: String,
        emitTaskerBroadcast: Boolean,
    ) {
        ensureChannels()

        val sorted = clusters.sortedByDescending { it.finalScore }
        val top3 = sorted.take(3)
        val top10 = sorted.take(10)
        val markdownPayload = formatTopClustersMarkdown(top10, digestDate)
        val sharePayload = formatTopClustersPlainText(top10, digestDate)

        if (emitTaskerBroadcast) {
            val taskerIntent = Intent(ACTION_TASKER_DIGEST_READY).apply {
                putExtra(EXTRA_DIGEST_DATE, digestDate)
                putExtra(EXTRA_CLUSTER_COUNT, sorted.size)
                putStringArrayListExtra(
                    EXTRA_TOP_HEADLINES,
                    ArrayList(top3.map { it.cleanHeadline }),
                )
                putExtra(EXTRA_MARKDOWN_TEXT, markdownPayload)
            }
            appContext.sendBroadcast(taskerIntent)
        }

        if (!canPostNotifications()) return

        val headlineSummary = if (top3.isEmpty()) {
            "Your $digestDate digest sync is complete."
        } else {
            top3.first().cleanHeadline
        }

        val inboxStyle = NotificationCompat.InboxStyle()
            .setBigContentTitle("SignalEngine Digest • $digestDate")
            .setSummaryText("${sorted.size} synthesized technical signals")

        if (top3.isEmpty()) {
            inboxStyle.addLine("No new stories matched the 24h window.")
        } else {
            top3.forEachIndexed { index, cluster ->
                val scoreInt = cluster.finalScore.toInt()
                inboxStyle.addLine("${index + 1}. [$scoreInt] ${cluster.cleanHeadline}")
            }
        }

        val openPendingIntent = buildOpenDigestPendingIntent(requestCode = 200)
        val copyPendingIntent = PendingIntent.getBroadcast(
            appContext,
            201,
            Intent(appContext, DigestNotificationActionReceiver::class.java).apply {
                action = ACTION_COPY_MARKDOWN
                putExtra(EXTRA_MARKDOWN_TEXT, markdownPayload)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val sharePendingIntent = PendingIntent.getBroadcast(
            appContext,
            202,
            Intent(appContext, DigestNotificationActionReceiver::class.java).apply {
                action = ACTION_SHARE_TOP10
                putExtra(EXTRA_SHARE_TEXT, sharePayload)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(appContext, CHANNEL_DIGEST_READY)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Digest Ready • ${sorted.size} signals")
            .setContentText(headlineSummary)
            .setStyle(inboxStyle)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Open Digest", openPendingIntent)

        if (top10.isNotEmpty()) {
            builder.addAction(0, "Copy Markdown", copyPendingIntent)
            builder.addAction(0, "Share Top 10", sharePendingIntent)
        }

        NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_DIGEST, builder.build())
    }

    fun postMissedDigestNotification() {
        ensureChannels()
        if (!canPostNotifications()) return

        val runMissedIntent = PendingIntent.getBroadcast(
            appContext,
            301,
            Intent(appContext, DigestNotificationActionReceiver::class.java).apply {
                action = ACTION_RUN_MISSED_DIGEST
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openPendingIntent = buildOpenDigestPendingIntent(requestCode = 300)

        val notification = NotificationCompat.Builder(appContext, CHANNEL_DIGEST_READY)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Scheduled Digest Missed")
            .setContentText("Tap to run your 24h SignalEngine digest now.")
            .setAutoCancel(true)
            .setContentIntent(runMissedIntent)
            .addAction(0, "Run Missed Digest", runMissedIntent)
            .addAction(0, "Open App", openPendingIntent)
            .build()

        NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_MISSED, notification)
    }

    private fun buildOpenDigestPendingIntent(requestCode: Int): PendingIntent {
        val launchIntent = appContext.packageManager
            .getLaunchIntentForPackage(appContext.packageName)
            ?.apply {
                action = ACTION_OPEN_DIGEST
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            ?: Intent(ACTION_OPEN_DIGEST).apply {
                setPackage(appContext.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        return PendingIntent.getActivity(
            appContext,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun formatTopClustersMarkdown(
        clusters: List<StoryCluster>,
        digestDate: String,
    ): String {
        if (clusters.isEmpty()) {
            return "# SignalEngine Digest ($digestDate)\n\nNo new technical signals found."
        }
        return buildString {
            appendLine("# SignalEngine Digest ($digestDate)")
            appendLine()
            clusters.forEachIndexed { index, cluster ->
                val scoreStr = String.format(Locale.US, "%.1f", cluster.finalScore)
                val sources = cluster.sourceNames.joinToString(", ").ifBlank { "1 source" }
                appendLine(
                    "${index + 1}. **[${cluster.cleanHeadline}](${cluster.canonicalUrl})** " +
                        "— Score $scoreStr · ${cluster.primaryCategory.shortLabel} · $sources",
                )
                if (cluster.takeaway.isNotBlank()) {
                    appendLine("   > ${cluster.takeaway}")
                }
            }
        }.trimEnd()
    }

    private fun formatTopClustersPlainText(
        clusters: List<StoryCluster>,
        digestDate: String,
    ): String {
        if (clusters.isEmpty()) {
            return "SignalEngine Digest ($digestDate): No new signals."
        }
        return buildString {
            appendLine("SignalEngine Top ${clusters.size} ($digestDate)")
            appendLine()
            clusters.forEachIndexed { index, cluster ->
                appendLine("${index + 1}. ${cluster.cleanHeadline} (${cluster.finalScore.toInt()}/100)")
                if (cluster.takeaway.isNotBlank()) {
                    appendLine("   ${cluster.takeaway}")
                }
                appendLine("   ${cluster.canonicalUrl}")
            }
        }.trimEnd()
    }

    companion object {
        const val CHANNEL_SYNC_PROGRESS = "signal_sync_progress"
        const val CHANNEL_DIGEST_READY = "signal_digest_ready"

        const val NOTIFICATION_ID_SYNC = 4101
        const val NOTIFICATION_ID_DIGEST = 4102
        const val NOTIFICATION_ID_MISSED = 4103

        const val ACTION_OPEN_DIGEST = "dev.signalengine.ACTION_OPEN_DIGEST"
        const val ACTION_COPY_MARKDOWN = "dev.signalengine.ACTION_COPY_MARKDOWN"
        const val ACTION_SHARE_TOP10 = "dev.signalengine.ACTION_SHARE_TOP10"
        const val ACTION_RUN_MISSED_DIGEST = "dev.signalengine.ACTION_RUN_MISSED_DIGEST"
        const val ACTION_TASKER_DIGEST_READY = "dev.signalengine.ACTION_DIGEST_READY"

        const val EXTRA_MARKDOWN_TEXT = "extra_markdown_text"
        const val EXTRA_SHARE_TEXT = "extra_share_text"
        const val EXTRA_DIGEST_DATE = "extra_digest_date"
        const val EXTRA_CLUSTER_COUNT = "extra_cluster_count"
        const val EXTRA_TOP_HEADLINES = "extra_top_headlines"
    }
}

class DigestNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            DigestNotificationManager.ACTION_COPY_MARKDOWN -> {
                val markdown = intent.getStringExtra(DigestNotificationManager.EXTRA_MARKDOWN_TEXT)
                    ?.takeIf { it.isNotBlank() }
                    ?: return
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("SignalEngine Digest Markdown", markdown))
                Toast.makeText(context, "Digest Markdown copied to clipboard", Toast.LENGTH_SHORT).show()
            }

            DigestNotificationManager.ACTION_SHARE_TOP10 -> {
                val shareText = intent.getStringExtra(DigestNotificationManager.EXTRA_SHARE_TEXT)
                    ?.takeIf { it.isNotBlank() }
                    ?: return
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "SignalEngine Technical Digest")
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                val chooser = Intent.createChooser(sendIntent, "Share Top 10 Digest").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            }

            DigestNotificationManager.ACTION_RUN_MISSED_DIGEST -> {
                NotificationManagerCompat.from(context)
                    .cancel(DigestNotificationManager.NOTIFICATION_ID_MISSED)
                ScheduleManager.enqueueOneTimeSync(
                    context = context.applicationContext,
                    request = FetchRequest(
                        triggerType = SyncTriggerType.ONDEMAND_FULL,
                        overrideConstraints = true,
                    ),
                )
            }
        }
    }
}
