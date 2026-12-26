package dev.signalengine.feature.widget

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SyncQuickSettingsTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenJob: Job? = null
    private var resetJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        applyIdleTileState(tile, subtitle = getString(R.string.tile_status_ready))

        listenJob?.cancel()
        listenJob = serviceScope.launch {
            val lastSyncEpochMs = fetchLastSyncEpochMs()
            val activeTile = qsTile ?: return@launch
            val subtitle = lastSyncEpochMs?.let { timestamp ->
                formatRelativeTimestamp(timestamp, System.currentTimeMillis())
            } ?: getString(R.string.tile_status_ready)
            applyIdleTileState(activeTile, subtitle = subtitle)
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val tile = qsTile ?: return

        resetJob?.cancel()
        tile.label = getString(R.string.tile_sync_tech_pulse_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_sync_pulse)
        tile.subtitle = getString(R.string.tile_status_syncing)
        tile.state = Tile.STATE_ACTIVE
        tile.updateTile()

        WidgetSyncContract.sendDeltaSyncBroadcast(this)

        resetJob = serviceScope.launch {
            delay(SYNCING_BADGE_HOLD_MS)
            val currentTile = qsTile ?: return@launch
            val refreshedSyncMs = fetchLastSyncEpochMs()
            val subtitle = refreshedSyncMs?.let { timestamp ->
                formatRelativeTimestamp(timestamp, System.currentTimeMillis())
            } ?: getString(R.string.tile_status_ready)
            applyIdleTileState(currentTile, subtitle = subtitle)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun applyIdleTileState(tile: Tile, subtitle: String) {
        tile.label = getString(R.string.tile_sync_tech_pulse_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_sync_pulse)
        tile.subtitle = subtitle
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private suspend fun fetchLastSyncEpochMs(): Long? {
        return try {
            withContext(Dispatchers.IO) {
                val repository = WidgetRepositoryProvider.get(this@SyncQuickSettingsTileService)
                repository.getLastCompletedRun()?.let { run ->
                    run.startedAtEpochMs + run.durationMs.coerceAtLeast(0L)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private companion object {
        const val SYNCING_BADGE_HOLD_MS = 1_500L
    }
}
