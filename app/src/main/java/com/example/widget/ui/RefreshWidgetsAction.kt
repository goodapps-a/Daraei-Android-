package com.example.widget.ui

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.worker.DaraeiWidgetSyncWorker

/**
 * Glance ActionCallback invoked when the user taps the manual refresh icon on either widget.
 */
class RefreshWidgetsAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        DaraeiWidgetSyncWorker.enqueueImmediateSync(context)
        val repository = DaraeiWidgetRepository(context)
        repository.syncFromBackend(forceIconRefresh = true)
    }
}
