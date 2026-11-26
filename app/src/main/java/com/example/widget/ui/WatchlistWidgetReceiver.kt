package com.example.widget.ui

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.example.widget.worker.DaraeiWidgetSyncWorker

class WatchlistWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WatchlistWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        DaraeiWidgetSyncWorker.schedulePeriodicSync(context)
        DaraeiWidgetSyncWorker.enqueueImmediateSync(context)
    }
}
