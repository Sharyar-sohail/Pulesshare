package com.sharyar.pulseshare.service

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sharyar.pulseshare.PulseShareApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class PulseSyncService : Service() {
    private val serviceScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("PulseSyncService", "Service async error: ${t.message}", t)
        }
    )
    private var heartbeatJob: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        startSilentForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startSilentForeground()

        val app = applicationContext as? PulseShareApp
        app?.container?.startEngines()
        app?.container?.signaling?.start()

        if (heartbeatJob == null || heartbeatJob?.isActive == false) {
            heartbeatJob = serviceScope.launch {
                while (true) {
                    kotlinx.coroutines.delay(20_000L)
                    val currentApp = applicationContext as? PulseShareApp
                    val sig = currentApp?.container?.signaling
                    if (sig != null && !sig.connected.value) {
                        sig.reconnectNow()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Ensure background connectivity persists when swiped out of recents
        val app = applicationContext as? PulseShareApp
        app?.container?.startEngines()
        app?.container?.signaling?.reconnectNow()

        val restartIntent = Intent(applicationContext, PulseSyncRestartReceiver::class.java)
        val pending = PendingIntent.getBroadcast(
            applicationContext,
            1001,
            restartIntent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
        val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        am?.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1000, pending)
    }

    private fun startSilentForeground() {
        val ok = runCatching {
            val channelId = NotificationHelper.CHANNEL_BG_STATUS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                if (nm.getNotificationChannel(channelId) == null) {
                    val ch = android.app.NotificationChannel(
                        channelId,
                        "PulseShare Background Sync",
                        android.app.NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
            val notif = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("PulseShare")
                .setContentText("Background calls & messages ready")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setSilent(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                    }
                }
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } catch (_: Throwable) {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                }
            } else {
                startForeground(1001, notif)
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { stopSelf() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        heartbeatJob?.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun ensureRunning(context: Context) {
            runCatching {
                val app = context.applicationContext as? PulseShareApp
                app?.container?.startEngines()
                app?.container?.signaling?.start()
                val intent = Intent(context.applicationContext, PulseSyncService::class.java)
                runCatching {
                    androidx.core.content.ContextCompat.startForegroundService(context.applicationContext, intent)
                }
            }
        }
    }
}

class PulseSyncRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PulseSyncService.ensureRunning(context)
    }
}

class CallForegroundService : Service() {
    override fun onCreate() {
        super.onCreate()
        val notif = NotificationHelper.buildForegroundNotification(
            this,
            NotificationHelper.CHANNEL_CALLS,
            "PulseShare Call",
            "Encrypted P2P call session active"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Priority 1: CONNECTED_DEVICE is universally permitted on Android 14/15 without mic/cam background restrictions
            var started = false
            val baselineTypes = listOf(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
            for (t in baselineTypes) {
                try {
                    startForeground(1002, notif, t)
                    started = true
                    break
                } catch (_: Throwable) {
                }
            }
            if (!started) {
                runCatching { startForeground(1002, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            }
        } else {
            runCatching { startForeground(1002, notif) }
        }
    }

    private fun startSilentForeground() {
        val ok = runCatching {
            val channelId = NotificationHelper.CHANNEL_BG_STATUS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                if (nm.getNotificationChannel(channelId) == null) {
                    val ch = android.app.NotificationChannel(
                        channelId,
                        "PulseShare Background Sync",
                        android.app.NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
            val notif = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("PulseShare")
                .setContentText("Background calls & messages ready")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setSilent(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                    }
                }
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } catch (_: Throwable) {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                }
            } else {
                startForeground(1001, notif)
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { stopSelf() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { stopForeground(true) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val title = intent?.getStringExtra("title") ?: "Active PulseShare Call"
            val body = intent?.getStringExtra("body") ?: "Encrypted P2P media session running"
            val isScreenShare = intent?.getBooleanExtra("screenShare", false) == true
            val notif = NotificationHelper.buildForegroundNotification(
                this,
                NotificationHelper.CHANNEL_CALLS,
                title,
                body
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

                val candidateTypes = mutableListOf<Int>()
                if (isScreenShare) {
                    if (hasMic) candidateTypes.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    candidateTypes.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                }
                if (intent?.getBooleanExtra("video", false) == true && hasCam && hasMic) {
                    candidateTypes.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
                }
                if (hasMic) {
                    candidateTypes.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                }
                candidateTypes.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                candidateTypes.add(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

                var started = false
                for (t in candidateTypes) {
                    try {
                        startForeground(1002, notif, t)
                        started = true
                        break
                    } catch (_: Throwable) {
                        // Try next fallback type
                    }
                }
                if (!started) {
                    runCatching {
                        startForeground(1002, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                    }.onFailure {
                        runCatching { startForeground(1002, notif) }
                    }
                }
            } else {
                runCatching {
                    startForeground(1002, notif)
                }
            }
        } catch (e: Throwable) {
            android.util.Log.e("CallForegroundService", "startForeground failed safely: ${e.message}")
            runCatching { stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class LocationSharingService : Service() {
    override fun onCreate() {
        super.onCreate()
        val notif = NotificationHelper.buildForegroundNotification(
            this,
            NotificationHelper.CHANNEL_SYNC,
            "Live Location Sharing Active",
            "Tap to manage or stop location sharing"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val started = if (hasFine || hasCoarse) {
                runCatching {
                    startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                    true
                }.getOrElse {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                        } else {
                            startForeground(1003, notif)
                        }
                        true
                    }.getOrDefault(false)
                }
            } else {
                runCatching {
                    startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                    true
                }.getOrDefault(false)
            }
            if (!started) runCatching { stopSelf() } else {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                    } else {
                        startForeground(1003, notif)
                    }
                }
            }
        } else {
            runCatching { startForeground(1003, notif) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif = NotificationHelper.buildForegroundNotification(
            this,
            NotificationHelper.CHANNEL_SYNC,
            "Live Location Sharing Active",
            "Tap to manage or stop location sharing"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val started = if (hasFine || hasCoarse) {
                runCatching {
                    startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                    true
                }.getOrElse {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                        } else {
                            startForeground(1003, notif)
                        }
                        true
                    }.getOrDefault(false)
                }
            } else {
                runCatching {
                    startForeground(1003, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                    true
                }.getOrDefault(false)
            }
            if (!started) runCatching { stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun startSilentForeground() {
        val ok = runCatching {
            val channelId = NotificationHelper.CHANNEL_BG_STATUS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                if (nm.getNotificationChannel(channelId) == null) {
                    val ch = android.app.NotificationChannel(
                        channelId,
                        "PulseShare Background Sync",
                        android.app.NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
            val notif = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("PulseShare")
                .setContentText("Background calls & messages ready")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setSilent(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                    }
                }
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } catch (_: Throwable) {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                }
            } else {
                startForeground(1001, notif)
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { stopSelf() }
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { stopForeground(true) }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class HotspotShareService : Service() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        val notif = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_SYNC)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Hotspot App Sharing Active")
            .setContentText("Hosting PulseShare APK for offline guest install")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                startForeground(1004, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            }.onFailure {
                runCatching { startForeground(1004, notif) }
            }
        } else {
            runCatching { startForeground(1004, notif) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == NotificationActionReceiver.ACTION_STOP_HOTSPOT) {
            val app = applicationContext as? PulseShareApp
            app?.container?.hotspotApkServer?.stopSharing()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        NotificationHelper.ensureChannels(this)
        val stopIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_STOP_HOTSPOT
        }
        val stopPi = PendingIntent.getBroadcast(
            this,
            1004,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_SYNC)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Hotspot App Sharing Active")
            .setContentText("Hosting PulseShare APK for offline guest install")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Sharing", stopPi)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                }
            }
            .build()

        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    startForeground(1004, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                } catch (_: Throwable) {
                    startForeground(1004, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                }
            } else {
                startForeground(1004, notif)
            }
            true
        }.getOrDefault(false)
        if (!ok) runCatching { stopSelf() }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class TransferForegroundService : Service() {
    override fun onCreate() {
        super.onCreate()
        val notif = NotificationHelper.buildForegroundNotification(
            this,
            NotificationHelper.CHANNEL_SYNC,
            "P2P File Transfer",
            "High-speed direct transfer running"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                startForeground(1005, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            }.onFailure {
                runCatching {
                    startForeground(1005, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                }
            }
        } else {
            runCatching { startForeground(1005, notif) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra("title") ?: "P2P File Transfer"
        val body = intent?.getStringExtra("body") ?: "Transferring encrypted file..."
        val notif = NotificationHelper.buildForegroundNotification(
            this,
            NotificationHelper.CHANNEL_SYNC,
            title,
            body
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                startForeground(1005, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            }.onFailure {
                runCatching {
                    startForeground(1005, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                }
            }
        } else {
            runCatching { startForeground(1005, notif) }
        }
        return START_NOT_STICKY
    }

    private fun startSilentForeground() {
        val ok = runCatching {
            val channelId = NotificationHelper.CHANNEL_BG_STATUS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                if (nm.getNotificationChannel(channelId) == null) {
                    val ch = android.app.NotificationChannel(
                        channelId,
                        "PulseShare Background Sync",
                        android.app.NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
            val notif = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("PulseShare")
                .setContentText("Background calls & messages ready")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setSilent(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                    }
                }
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } catch (_: Throwable) {
                    startForeground(
                        1001,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                }
            } else {
                startForeground(1001, notif)
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { stopSelf() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { stopForeground(true) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? PulseShareApp ?: return Result.success()
        app.container.repository.flushOfflineOutbox()
        app.container.repository.syncPendingFromBackend()
        app.container.repository.resumePendingFileTransfers()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "pulseshare_bg_sync",
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            PulseSyncService.ensureRunning(context)
            SyncWorker.schedule(context)
        }
    }
}
