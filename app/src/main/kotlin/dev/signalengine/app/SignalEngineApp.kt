package dev.signalengine.app

import android.app.Application
import dev.signalengine.core.database.AppPreferencesStore
import dev.signalengine.core.database.SignalRepository
import dev.signalengine.feature.ingestion.IngestionRuntimeProvider
import dev.signalengine.feature.ingestion.ScheduleManager
import dev.signalengine.feature.ingestion.SyncJobCoordinator
import dev.signalengine.feature.widget.SignalWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SignalEngineApp : Application(), IngestionRuntimeProvider {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notificationManager.ensureChannels()

        appScope.launch {
            runCatching {
                container.repository.seedDefaultSourcesIfEmpty()
                val schedule = container.preferencesStore.scheduleConfigFlow.first()
                ScheduleManager.applySchedule(this@SignalEngineApp, schedule)
            }
        }
    }

    override fun provideCoordinator(): SyncJobCoordinator = container.syncCoordinator

    override fun provideRepository(): SignalRepository = container.repository

    override fun providePreferences(): AppPreferencesStore = container.preferencesStore

    override fun onDigestUpdated() {
        appScope.launch {
            runCatching {
                SignalWidgetUpdater.refreshAll(this@SignalEngineApp)
            }
        }
    }
}
