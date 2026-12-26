package com.sharyar.pulseshare

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.sharyar.pulseshare.service.NotificationHelper
import com.sharyar.pulseshare.service.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration

class PulseShareApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("PulseShareApp", "Async app error: ${t.message}", t)
        }
    )

    override fun onCreate() {
        super.onCreate()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val logFile = java.io.File(filesDir, "crash_diagnostics.log")
                val sw = java.io.StringWriter()
                throwable.printStackTrace(java.io.PrintWriter(sw))
                val entry = "[${java.util.Date()}] Thread=${thread.name}\n$sw\n---\n"
                logFile.appendText(entry)
                if (logFile.length() > 256 * 1024) {
                    logFile.writeText(entry)
                }
                NotificationHelper.stopCallRingtone(this)
                stopService(android.content.Intent(this, com.sharyar.pulseshare.service.CallForegroundService::class.java))
            }
            prevHandler?.uncaughtException(thread, throwable)
        }
        runCatching {
            @Suppress("DEPRECATION")
            val prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(this)
            val osmConfig = Configuration.getInstance()
            osmConfig.load(this, prefs)
            osmConfig.userAgentValue = packageName
            val osmBase = java.io.File(filesDir, "osmdroid").apply { mkdirs() }
            val osmCache = java.io.File(cacheDir, "osmdroid_tiles").apply { mkdirs() }
            osmConfig.osmdroidBasePath = osmBase
            osmConfig.osmdroidTileCache = osmCache
            osmConfig.save(this, prefs)
        }
        NotificationHelper.ensureChannels(this)
        container = AppContainer(this)
        container.startEngines()
        SyncWorker.schedule(this)

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                runCatching {
                    stopService(android.content.Intent(this@PulseShareApp, com.sharyar.pulseshare.service.PulseSyncService::class.java))
                }
                container.startEngines()
                container.signaling.start()
                container.connectionManager.onAppForegrounded()
                appScope.launch {
                    container.repository.flushOfflineOutbox()
                    container.repository.syncPendingFromBackend()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                container.connectionManager.onAppBackgrounded()
                com.sharyar.pulseshare.service.PulseSyncService.ensureRunning(this@PulseShareApp)
            }
        })
    }
}
