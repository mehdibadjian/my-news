package dev.signalengine.feature.widget

import android.content.Context
import android.content.Intent

object WidgetSyncContract {
    const val ACTION_TRIGGER_DELTA_SYNC = "dev.signalengine.ACTION_TRIGGER_DELTA_SYNC"
    const val ACTION_OPEN_DIGEST = "dev.signalengine.ACTION_OPEN_DIGEST"

    fun sendDeltaSyncBroadcast(context: Context) {
        val intent = Intent(ACTION_TRIGGER_DELTA_SYNC).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }
}
