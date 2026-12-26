package com.sharyar.pulseshare

import android.content.Context
import com.sharyar.pulseshare.backup.GoogleBackupManager
import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.data.local.PulseDatabase
import com.sharyar.pulseshare.data.local.SettingsDataStore
import com.sharyar.pulseshare.data.remote.BackendApiClient
import com.sharyar.pulseshare.data.remote.SignalingSocketClient
import com.sharyar.pulseshare.data.repository.PulseRepository
import com.sharyar.pulseshare.files.ReceivedFileManager
import com.sharyar.pulseshare.hotspot.HotspotApkServer
import com.sharyar.pulseshare.location.LiveLocationManager
import com.sharyar.pulseshare.network.BluetoothTransportEngine
import com.sharyar.pulseshare.network.HybridConnectionManager
import com.sharyar.pulseshare.network.LanTransportEngine
import com.sharyar.pulseshare.tempvideo.TempVideoChannelManager
import com.sharyar.pulseshare.webrtc.TurnSettings
import com.sharyar.pulseshare.webrtc.WebRtcEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    private val initScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("AppContainer", "Async init error: ${t.message}", t)
        }
    )

    @Volatile
    private var cachedProfile: Triple<String, String, String> = Triple("", "", "")

    val crypto by lazy { CryptoManager(appContext) }
    val settingsStore by lazy { SettingsDataStore(appContext) }
    val database: PulseDatabase by lazy {
        PulseDatabase.getInstance(appContext, crypto.getOrCreateDatabasePassphrase())
    }

    val apiClient by lazy { BackendApiClient(crypto) { settingsStore.current().signalingBaseUrl } }
    val signaling by lazy { SignalingSocketClient(crypto, apiClient) { settingsStore.current().signalingBaseUrl } }

    val lanEngine by lazy {
        LanTransportEngine(appContext, crypto) { cachedProfile }
    }

    val btEngine by lazy {
        BluetoothTransportEngine(appContext, crypto, settingsStore)
    }

    val connectionManager by lazy {
        HybridConnectionManager(
            context = appContext,
            contactDao = database.contactDao(),
            transitionDao = database.networkTransitionDao(),
            settingsStore = settingsStore,
            apiClient = apiClient,
            signaling = signaling,
            lanEngine = lanEngine,
            btEngine = btEngine
        )
    }

    val webRtcEngine by lazy {
        WebRtcEngine(
            context = appContext,
            apiClient = apiClient,
            signaling = signaling,
            lanEngine = lanEngine,
            connectionManager = connectionManager,
            crypto = crypto,
            defaultStunProvider = { settingsStore.current().customStunUrl },
            customTurnProvider = {
                val s = settingsStore.current()
                TurnSettings(s.customTurnUrl, s.customTurnUsername, s.customTurnCredential)
            }
        )
    }

    val receivedFileManager by lazy { ReceivedFileManager(appContext, database.receivedFileDao()) }
    val hotspotApkServer by lazy { HotspotApkServer(appContext, lanEngine) }
    val locationManager by lazy { LiveLocationManager(appContext, signaling, lanEngine, btEngine) }
    val tempVideoManager by lazy { TempVideoChannelManager(appContext, lanEngine, signaling) }

    val backupManager by lazy {
        GoogleBackupManager(
            context = appContext,
            crypto = crypto,
            settingsStore = settingsStore,
            contactDao = database.contactDao(),
            messageDao = database.messageDao(),
            groupDao = database.groupDao(),
            callLogDao = database.callLogDao(),
            receivedFileDao = database.receivedFileDao(),
            backupDao = database.backupDao(),
            apiClient = apiClient
        )
    }

    val repository by lazy {
        PulseRepository(
            context = appContext,
            crypto = crypto,
            db = database,
            settingsStore = settingsStore,
            apiClient = apiClient,
            signaling = signaling,
            lanEngine = lanEngine,
            btEngine = btEngine,
            connectionManager = connectionManager,
            webRtcEngine = webRtcEngine,
            receivedFileManager = receivedFileManager,
            locationManager = locationManager,
            tempVideoManager = tempVideoManager,
            hotspotApkServer = hotspotApkServer
        )
    }

    private val enginesStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    fun startEngines() {
        if (!enginesStarted.compareAndSet(false, true)) return
        initScope.launch {
            launch {
                settingsStore.settingsFlow.collect { s ->
                    cachedProfile = Triple(s.username, s.displayName, s.bio)
                }
            }
            // Warm DB & Crypto off main thread
            database
            lanEngine.start()
            btEngine.start()
            connectionManager.start()
            repository.startRealtimePipelines()
            repository.attachHotspotServer(hotspotApkServer)
            signaling.start()
            runCatching { webRtcEngine.ensureInitialized() }
        }
    }
}
