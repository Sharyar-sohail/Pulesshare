package com.sharyar.pulseshare.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.sharyar.pulseshare.MainActivity
import com.sharyar.pulseshare.PulseShareApp
import com.sharyar.pulseshare.domain.model.MessageType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? PulseShareApp ?: return
        val pending = goAsync()
        val scope = CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
                android.util.Log.e("NotificationAction", "Receiver async error: ${t.message}", t)
            }
        )

        when (intent.action) {
            ACTION_REPLY_MESSAGE -> {
                val peerId = intent.getStringExtra(EXTRA_PEER_ID).orEmpty()
                val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
                val replyText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_REPLY_TEXT)?.toString()?.trim().orEmpty()
                scope.launch {
                    try {
                        if (peerId.isNotBlank() && replyText.isNotBlank()) {
                            app.container.repository.sendDirectMessage(peerId, replyText, MessageType.TEXT)
                        }
                        if (notifId != 0) {
                            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                            nm.cancel(notifId)
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_ANSWER_CALL -> {
                scope.launch {
                    try {
                        NotificationHelper.stopCallRingtone(context)
                        app.container.webRtcEngine.acceptIncomingCall()
                        val open = Intent(context, MainActivity::class.java).apply {
                            putExtra("navigate_to", "calls")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        context.startActivity(open)
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_DECLINE_CALL -> {
                scope.launch {
                    try {
                        NotificationHelper.stopCallRingtone(context)
                        app.container.webRtcEngine.rejectIncomingCall()
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_STOP_HOTSPOT -> {
                scope.launch {
                    try {
                        app.container.hotspotApkServer.stopSharing()
                        context.stopService(Intent(context, HotspotShareService::class.java))
                        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.cancel(1004)
                    } finally {
                        pending.finish()
                    }
                }
            }

            else -> pending.finish()
        }
    }

    companion object {
        const val ACTION_REPLY_MESSAGE = "com.sharyar.pulseshare.ACTION_REPLY_MESSAGE"
        const val ACTION_ANSWER_CALL = "com.sharyar.pulseshare.ACTION_ANSWER_CALL"
        const val ACTION_DECLINE_CALL = "com.sharyar.pulseshare.ACTION_DECLINE_CALL"
        const val ACTION_STOP_HOTSPOT = "com.sharyar.pulseshare.ACTION_STOP_HOTSPOT"
        const val EXTRA_PEER_ID = "extra_peer_id"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
        const val KEY_REPLY_TEXT = "reply_text"
    }
}
