package dev.signalengine.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.signalengine.core.model.FetchRequest
import dev.signalengine.core.model.SyncTriggerType
import dev.signalengine.feature.ingestion.ScheduleManager
import dev.signalengine.feature.widget.WidgetSyncContract

class WidgetSyncTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == WidgetSyncContract.ACTION_TRIGGER_DELTA_SYNC) {
            ScheduleManager.enqueueOneTimeSync(
                context = context.applicationContext,
                request = FetchRequest(
                    triggerType = SyncTriggerType.ONDEMAND_DELTA,
                    overrideConstraints = true,
                ),
            )
        }
    }
}
