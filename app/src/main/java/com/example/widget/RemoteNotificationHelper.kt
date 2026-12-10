package com.example.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.model.ConnectionState
import com.example.model.RemoteCommand

object RemoteNotificationHelper {

    const val CHANNEL_ID = "universal_remote_controls"
    const val NOTIFICATION_ID = 1042

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Mini-Controle na Barra de Notificações",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Controles rápidos para sua Smart TV na barra de notificações."
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun showOrUpdate(
        context: Context,
        tvName: String?,
        connectionState: ConnectionState,
        irModeActive: Boolean,
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = tvName?.takeIf { it.isNotBlank() } ?: "Controle Remoto Universal"
        val subtitle = when {
            irModeActive -> "Modo Infravermelho (IR) ativo"
            connectionState == ConnectionState.CONNECTED -> "Conectado • Toque para comandos rápidos"
            else -> "TV desconectada • Toque para abrir"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_remote_notification)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                0,
                "Ligar",
                RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.POWER, 201),
            )
            .addAction(
                0,
                "Vol -",
                RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.VOLUME_DOWN, 202),
            )
            .addAction(
                0,
                "Mudo",
                RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.MUTE, 203),
            )
            .addAction(
                0,
                "Play",
                RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.PLAY_PAUSE, 204),
            )
            .addAction(
                0,
                "Vol +",
                RemoteActionReceiver.createCommandPendingIntent(context, RemoteCommand.VOLUME_UP, 205),
            )
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }
}
