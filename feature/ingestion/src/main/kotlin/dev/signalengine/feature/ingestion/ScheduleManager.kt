package dev.signalengine.feature.ingestion

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.ScheduleConfig
import dev.signalengine.core.model.SyncTriggerType
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object ScheduleManager {
    const val UNIQUE_PERIODIC_WORK = "signal_engine_scheduled_digest"
    const val UNIQUE_ONDEMAND_WORK = "signal_engine_ondemand_sync"

    fun applySchedule(context: Context, config: ScheduleConfig) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!config.enabled) {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
            return
        }

        val initialDelayMs = computeInitialDelayMillis(
            targetHour = config.targetHour.coerceIn(0, 23),
            targetMinute = config.targetMinute.coerceIn(0, 59),
        )
        val repeatIntervalHours = config.cadence.hours.coerceAtLeast(1L)

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (config.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .setRequiresBatteryNotLow(config.chargingOrBatteryOk)
            .setRequiresDeviceIdle(config.requireIdle)
            .build()

        val inputData = SyncCoroutineWorker.buildInputData(
            FetchRequest(
                triggerType = SyncTriggerType.SCHEDULED,
                overrideConstraints = false,
            ),
        )

        val periodicRequest = PeriodicWorkRequestBuilder<SyncCoroutineWorker>(
            repeatIntervalHours,
            TimeUnit.HOURS,
        )
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
            .setInputData(inputData)
            .addTag(UNIQUE_PERIODIC_WORK)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest,
        )
    }

    fun enqueueOneTimeSync(context: Context, request: FetchRequest) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val oneTimeRequest = OneTimeWorkRequestBuilder<SyncCoroutineWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(SyncCoroutineWorker.buildInputData(request))
            .addTag(UNIQUE_ONDEMAND_WORK)
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_ONDEMAND_WORK,
            ExistingWorkPolicy.KEEP,
            oneTimeRequest,
        )
    }

    internal fun computeInitialDelayMillis(
        targetHour: Int,
        targetMinute: Int,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): Long {
        var nextRun = now
            .withHour(targetHour)
            .withMinute(targetMinute)
            .withSecond(0)
            .withNano(0)
        if (!nextRun.isAfter(now)) {
            nextRun = nextRun.plusDays(1)
        }
        return Duration.between(now, nextRun).toMillis().coerceAtLeast(60_000L)
    }
}
