package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.session.RemoteSessionController
import com.example.model.ConnectionState
import com.example.model.RemoteCommand

class RemoteHomeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val component = ComponentName(context, RemoteHomeWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateSingleWidget(context, manager, id)
                }
            }
        }

        fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val controller = RemoteSessionController.getInstance(context)
            val activeTv = controller.activeTv.value
            val connState = controller.connectionEvent.value.state
            val irActive = controller.irModeActive.value

            val title = activeTv?.name ?: "Controle Remoto"
            val statusText = when {
                irActive -> "Modo IR"
                connState == ConnectionState.CONNECTED -> "Conectado"
                connState == ConnectionState.CONNECTING -> "Conectando..."
                else -> "Desconectado"
            }

            val openAppIntent = PendingIntent.getActivity(
                context,
                100,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val views = RemoteViews(context.packageName, R.layout.widget_universal_remote).apply {
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_status, statusText)
                setOnClickPendingIntent(R.id.widget_header, openAppIntent)
                setOnClickPendingIntent(
                    R.id.widget_btn_power,
                    RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.POWER, 301),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_vol_down,
                    RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.VOLUME_DOWN, 302),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_mute,
                    RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.MUTE, 303),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_play,
                    RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.PLAY_PAUSE, 304),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_vol_up,
                    RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.VOLUME_UP, 305),
                )
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun requestPinWidget(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            val appWidgetManager = context.getSystemService(AppWidgetManager::class.java) ?: return false
            if (!appWidgetManager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, RemoteHomeWidgetProvider::class.java)
            return appWidgetManager.requestPinAppWidget(provider, null, null)
        }
    }
}
