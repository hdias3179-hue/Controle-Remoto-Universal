package com.example.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.session.RemoteSessionController
import com.example.model.RemoteCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles remote button taps dispatched from the Home Screen Widget and Notification mini-remote.
 */
class RemoteActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMOTE_COMMAND) return
        val cmdName = intent.getStringExtra(EXTRA_COMMAND) ?: return
        val command = runCatching { RemoteCommand.valueOf(cmdName) }.getOrNull() ?: return

        val pendingResult = goAsync()
        val controller = RemoteSessionController.getInstance(context)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                controller.dispatchCommand(command, triggerFeedback = true)
                RemoteHomeWidgetProvider.refreshAllWidgets(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_REMOTE_COMMAND = "com.example.ACTION_REMOTE_COMMAND"
        const val EXTRA_COMMAND = "extra_remote_command"

        fun createCommandPendingIntent(
            context: Context,
            command: RemoteCommand,
            requestCode: Int,
        ): PendingIntent {
            val intent = Intent(context, RemoteActionReceiver::class.java).apply {
                action = ACTION_REMOTE_COMMAND
                putExtra(EXTRA_COMMAND, command.name)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
