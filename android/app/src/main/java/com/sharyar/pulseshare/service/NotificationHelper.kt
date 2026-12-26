package com.sharyar.pulseshare.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.sharyar.pulseshare.MainActivity
import java.util.Collections

object NotificationHelper {
    const val CHANNEL_BG_STATUS = "pulseshare_silent_v7"
    const val CHANNEL_SYNC = "pulseshare_sync_v7"
    const val CHANNEL_MESSAGES = "pulseshare_messages_v2"
    const val CHANNEL_CALLS = "pulseshare_calls_v2"
    const val CHANNEL_NETWORK = "pulseshare_network"

    private var activeRingtone: Ringtone? = null
    private var outgoingToneGen: ToneGenerator? = null
    private var outgoingToneThread: Thread? = null
    private val ringbackLock = Any()
    @Volatile
    private var outgoingToneActive = false
    @Volatile
    private var lastBellAtMs = 0L
    private val activeCallNotifIds = Collections.synchronizedSet(mutableSetOf<Int>())

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Purge previous channels that may have had higher importance or status-bar icons
        val oldChannelIds = listOf(
            "pulseshare_bg_status", "pulseshare_sync",
            "pulseshare_bg_status_v2", "pulseshare_sync_v2",
            "pulseshare_bg_status_v3", "pulseshare_sync_v3",
            "pulseshare_bg_status_v4", "pulseshare_sync_v4",
            "pulseshare_silent_v5", "pulseshare_sync_v5",
            "pulseshare_silent_v6", "pulseshare_sync_v6"
        )
        for (oldId in oldChannelIds) {
            runCatching { nm.deleteNotificationChannel(oldId) }
        }

        val msgSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val msgAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val channels = listOf(
            NotificationChannel(CHANNEL_BG_STATUS, "PulseShare Background Service", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
            NotificationChannel(CHANNEL_SYNC, "Active Transfers & Hotspot", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
            NotificationChannel(CHANNEL_MESSAGES, "Messages, Friend Requests & Screen Share", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(msgSound, msgAttrs)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 200, 100, 200)
            },
            NotificationChannel(CHANNEL_CALLS, "Incoming Calls", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            },
            NotificationChannel(CHANNEL_NETWORK, "Live Network Transitions", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            }
        )
        channels.forEach { nm.createNotificationChannel(it) }
    }

    fun buildForegroundNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String
    ): Notification {
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
        }
        return builder.build()
    }

    fun wakeUpScreen(context: Context, durationMs: Long = 20_000L) {
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching
            @Suppress("DEPRECATION")
            val flags = PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
            val wakeLock = pm.newWakeLock(flags, "pulseshare:incoming_call_wake")
            wakeLock.acquire(durationMs)
        }
    }

    fun wakeUpScreenBriefly(context: Context) {
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching
            @Suppress("DEPRECATION")
            val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
            val wakeLock = pm.newWakeLock(flags, "pulseshare:notification_wake")
            wakeLock.acquire(3500L)
        }
    }

    fun postAlert(
        context: Context,
        channelId: String,
        notifId: Int,
        title: String,
        text: String,
        playBell: Boolean = false,
        replyPeerId: String? = null,
        navigateTo: String? = null
    ) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val intent = Intent(context, MainActivity::class.java).apply {
            if (!navigateTo.isNullOrBlank()) putExtra("navigate_to", navigateTo)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val isHigh = channelId == CHANNEL_MESSAGES || channelId == CHANNEL_CALLS
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(if (isHigh) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)

        if (!replyPeerId.isNullOrBlank()) {
            builder.setCategory(NotificationCompat.CATEGORY_MESSAGE)
            val remoteInput = RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY_TEXT)
                .setLabel("Reply to $title")
                .build()
            val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_REPLY_MESSAGE
                putExtra(NotificationActionReceiver.EXTRA_PEER_ID, replyPeerId)
                putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
            }
            val mutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val replyPi = PendingIntent.getBroadcast(
                context,
                notifId + 77,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutFlag
            )
            val replyAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Reply",
                replyPi
            ).addRemoteInput(remoteInput).build()
            builder.addAction(replyAction)
        }
        runCatching { nm.notify(notifId, builder.build()) }
        if (isHigh || playBell) {
            wakeUpScreenBriefly(context)
        }
        // CHANNEL_MESSAGES already plays the system notification sound once via the channel;
        // only play manual bell for non-message channels, with a cooldown so it never repeats.
        if (playBell && channelId != CHANNEL_MESSAGES) {
            playNotificationBell(context)
        }
    }

    fun postIncomingCallNotification(
        context: Context,
        notifId: Int,
        title: String,
        text: String
    ) {
        ensureChannels(context)
        wakeUpScreen(context, 25_000L)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra("navigate_to", "calls")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answerIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_ANSWER_CALL
        }
        val answerPi = PendingIntent.getBroadcast(
            context,
            notifId + 101,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val declineIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_DECLINE_CALL
        }
        val declinePi = PendingIntent.getBroadcast(
            context,
            notifId + 102,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val callerName = text.removePrefix("From ").ifBlank { title }
        val callerPerson = androidx.core.app.Person.Builder()
            .setName(callerName)
            .setImportant(true)
            .build()
        val builder = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(callerPerson, declinePi, answerPi))
        activeCallNotifIds.add(notifId)
        runCatching { nm.notify(notifId, builder.build()) }.onFailure {
            val fallback = NotificationCompat.Builder(context, CHANNEL_CALLS)
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .addAction(android.R.drawable.sym_call_missed, "Decline", declinePi)
                .addAction(android.R.drawable.sym_action_call, "Answer", answerPi)
                .build()
            runCatching { nm.notify(notifId, fallback) }
        }
    }

    fun playNotificationBell(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastBellAtMs < 3000L) return
        lastBellAtMs = now
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val rt = RingtoneManager.getRingtone(context.applicationContext, uri)
            rt?.play()
            vibratePulse(context, longArrayOf(0, 180, 90, 180))
        }
    }

    @Synchronized
    fun startCallRingtone(context: Context) {
        runCatching {
            stopCallRingtone(context)
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val rt = RingtoneManager.getRingtone(context.applicationContext, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                rt?.isLooping = true
            }
            rt?.play()
            activeRingtone = rt
            vibratePulse(context, longArrayOf(0, 450, 350, 450), repeat = true)
        }
    }

    @Synchronized
    fun startOutgoingRingback() {
        stopOutgoingRingback()
        outgoingToneActive = true
        outgoingToneThread = Thread {
            try {
                val gen = synchronized(ringbackLock) {
                    if (!outgoingToneActive) null
                    else {
                        val g = runCatching { ToneGenerator(AudioManager.STREAM_RING, 50) }.getOrNull()
                            ?: runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 50) }.getOrNull()
                        outgoingToneGen = g
                        g
                    }
                }
                while (outgoingToneActive && gen != null) {
                    synchronized(ringbackLock) {
                        if (!outgoingToneActive || outgoingToneGen !== gen) return@synchronized
                        runCatching { gen.startTone(ToneGenerator.TONE_SUP_RINGTONE, 1000) }
                    }
                    for (i in 0 until 25) {
                        if (!outgoingToneActive) break
                        Thread.sleep(100)
                    }
                    synchronized(ringbackLock) {
                        if (outgoingToneGen === gen) {
                            runCatching { gen.stopTone() }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                synchronized(ringbackLock) {
                    runCatching {
                        outgoingToneGen?.stopTone()
                        outgoingToneGen?.release()
                    }
                    outgoingToneGen = null
                }
            }
        }.apply {
            isDaemon = true
            name = "PulseRingbackThread"
            start()
        }
    }

    @Synchronized
    fun stopOutgoingRingback() {
        outgoingToneActive = false
        val th = outgoingToneThread
        outgoingToneThread = null
        th?.interrupt()
        synchronized(ringbackLock) {
            runCatching {
                outgoingToneGen?.stopTone()
                outgoingToneGen?.release()
            }
            outgoingToneGen = null
        }
    }

    fun playBusyTone(context: Context, durationMs: Long = 2500L) {
        stopOutgoingRingback()
        Thread {
            val gen = runCatching { ToneGenerator(AudioManager.STREAM_RING, 70) }.getOrNull()
                ?: runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull()
            try {
                gen?.startTone(ToneGenerator.TONE_SUP_BUSY, durationMs.toInt())
                Thread.sleep(durationMs)
            } catch (_: Throwable) {
            } finally {
                runCatching {
                    gen?.stopTone()
                    gen?.release()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stopCallRingtone(context: Context? = null) {
        stopOutgoingRingback()
        runCatching {
            activeRingtone?.stop()
            activeRingtone = null
        }
        context?.let { ctx ->
            runCatching {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                synchronized(activeCallNotifIds) {
                    activeCallNotifIds.forEach { nm.cancel(it) }
                    activeCallNotifIds.clear()
                }
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
                vibrator.cancel()
            }
        }
    }

    private fun vibratePulse(context: Context, pattern: LongArray, repeat: Boolean = false) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, if (repeat) 0 else -1))
        }
    }
}
