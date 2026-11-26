package com.example.widget.ui

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.worker.DaraeiWidgetSyncWorker

class PortfolioWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PortfolioWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        DaraeiWidgetSyncWorker.schedulePeriodicSync(context)
        DaraeiWidgetSyncWorker.enqueueImmediateSync(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val store = WidgetSelectionStore(context)
        appWidgetIds.forEach { store.removeWidgetTheme(it) }
    }
}
