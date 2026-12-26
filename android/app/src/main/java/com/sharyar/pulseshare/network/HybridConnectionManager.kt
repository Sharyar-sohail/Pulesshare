package com.sharyar.pulseshare.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.sharyar.pulseshare.data.local.ContactDao
import com.sharyar.pulseshare.data.local.NetworkTransitionDao
import com.sharyar.pulseshare.data.local.NetworkTransitionEntity
import com.sharyar.pulseshare.data.local.SettingsDataStore
import com.sharyar.pulseshare.data.remote.BackendApiClient
import com.sharyar.pulseshare.data.remote.SignalingSocketClient
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.NetworkMode
import com.sharyar.pulseshare.domain.model.PairingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

data class SelfNetworkSnapshot(
    val selectedMode: NetworkMode = NetworkMode.AUTO,
    val activeRoute: ConnectionType = ConnectionType.OFFLINE,
    val statusDetail: String = "Initializing...",
    val hasWifi: Boolean = false,
    val hasCellular: Boolean = false,
    val hasHotspotAp: Boolean = false,
    val hasBluetooth: Boolean = false,
    val signalingConnected: Boolean = false,
    val localEndpoints: List<String> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class LiveRouteNotification(
    val id: String,
    val peerId: String,
    val title: String,
    val message: String,
    val fromRoute: ConnectionType,
    val toRoute: ConnectionType,
    val latencyMs: Int?,
    val timestampMs: Long
)

/**
 * Evaluates actual verified device network paths and respects manual NetworkMode (AUTO, LAN, HOTSPOT, WAN).
 * Uses debounce hysteresis to prevent false/repeated LAN<->WAN transition alerts and pauses active
 * background polling to preserve battery and CPU on low-end phones.
 */
class HybridConnectionManager(
    private val context: Context,
    private val contactDao: ContactDao,
    private val transitionDao: NetworkTransitionDao,
    private val settingsStore: SettingsDataStore,
    private val apiClient: BackendApiClient,
    private val signaling: SignalingSocketClient,
    private val lanEngine: LanTransportEngine,
    private val btEngine: BluetoothTransportEngine
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("HybridConnectionManager", "Async error: ${t.message}", t)
        }
    )
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _selfNetwork = MutableStateFlow(SelfNetworkSnapshot())
    val selfNetwork: StateFlow<SelfNetworkSnapshot> = _selfNetwork

    private val _liveNotifications = MutableSharedFlow<LiveRouteNotification>(extraBufferCapacity = 32)
    val liveNotifications: SharedFlow<LiveRouteNotification> = _liveNotifications

    private val remotePresenceMap = ConcurrentHashMap<String, Triple<ConnectionType, Boolean, Long>>()
    private val remoteLatencyMap = ConcurrentHashMap<String, Int>()
    private val webrtcRouteMap = ConcurrentHashMap<String, Pair<ConnectionType, Int?>>()
    private val localMissCount = ConcurrentHashMap<String, Int>()
    private val lastNotifiedAtMs = ConcurrentHashMap<String, Long>()
    private val lastWanTunnelAttemptMs = ConcurrentHashMap<String, Long>()
    private val wanTunnelFailures = ConcurrentHashMap<String, Int>()
    private val lastTransitionMap = ConcurrentHashMap<String, Pair<ConnectionType, Long>>()
    private val lastTransitionLogAtMs = ConcurrentHashMap<String, Long>()
    @Volatile
    private var btWanBridgeActive: Boolean = false

    fun setBtWanBridgeActive(active: Boolean) {
        btWanBridgeActive = active
    }

    private var monitorJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var defaultCallback: ConnectivityManager.NetworkCallback? = null
    private val evalMutex = Mutex()
    private val evalPending = AtomicBoolean(false)
    @Volatile
    private var lastLinkSignature: String = ""
    @Volatile
    private var lastDefaultNet: Network? = null
    @Volatile
    private var lastReconnectTriggerMs: Long = 0L
    @Volatile
    var isAppInForeground: Boolean = true
    var onNetworkRestoredOrChanged: (() -> Unit)? = null
    var onWanTunnelNeeded: ((peerId: String) -> Unit)? = null

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        registerConnectivityCallback()
        scope.launch {
            signaling.connected.collect { wsUp ->
                if (wsUp) {
                    signaling.wanRelay.publishOwnPresence(_selfNetwork.value.activeRoute.name)
                    pingApprovedPeersOverWan()
                }
                evaluateAllRoutes()
            }
        }
        scope.launch {
            lanEngine.discoveredPeers.collect { evaluateAllRoutes() }
        }
        scope.launch {
            btEngine.connectedPeers.collect { evaluateAllRoutes() }
        }
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (true) {
                evaluateAllRoutes()
                if (signaling.connected.value) {
                    pingApprovedPeersOverWan()
                }
                delay(if (isAppInForeground) 12_000L else 30_000L)
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        defaultCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
    }

    fun onAppForegrounded() {
        isAppInForeground = true
        signaling.reconnectNow()
        scope.launch {
            if (signaling.connected.value) pingApprovedPeersOverWan()
            evaluateAllRoutes()
        }
    }

    fun onAppBackgrounded() {
        isAppInForeground = false
    }

    fun updateRemotePeerPresence(
        peerId: String,
        online: Boolean,
        reportedRoute: ConnectionType,
        latencyMs: Int? = null
    ) {
        remotePresenceMap[peerId] = Triple(reportedRoute, online, System.currentTimeMillis())
        if (latencyMs != null && latencyMs > 0) {
            remoteLatencyMap[peerId] = latencyMs
        }
        scope.launch { evaluateAllRoutes() }
    }

    fun updateWebRtcRoute(peerId: String, route: ConnectionType?, latencyMs: Int?) {
        if (route == null) {
            webrtcRouteMap.remove(peerId)
        } else {
            webrtcRouteMap[peerId] = route to latencyMs
        }
        scope.launch { evaluateAllRoutes() }
    }

    suspend fun pingApprovedPeersOverWan() {
        val contacts = contactDao.getAllOnce()
        val now = System.currentTimeMillis()
        val approved = contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }
        approved.forEach { c ->
            signaling.wanRelay.trackPeerPresence(c.peerId)
            signaling.sendSignal(
                type = "presence_ping",
                targetPeerId = c.peerId,
                payload = JSONObject().put("sentAtMs", now)
            )
        }
        if (approved.isNotEmpty() && signaling.connected.value) {
            signaling.wanRelay.publishOwnPresence(_selfNetwork.value.activeRoute.name)
        }
    }

    private fun triggerThrottledReconnect() {
        val now = System.currentTimeMillis()
        if (now - lastReconnectTriggerMs < 3000L) return
        lastReconnectTriggerMs = now
        if (!signaling.connected.value) {
            signaling.reconnectNow()
        }
        scope.launch {
            runCatching { lanEngine.probeSubnetForPeers() }
        }
        onNetworkRestoredOrChanged?.invoke()
    }

    private fun registerConnectivityCallback() {
        val defCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val netChanged = lastDefaultNet != network
                lastDefaultNet = network
                if (netChanged || !signaling.connected.value) {
                    triggerThrottledReconnect()
                }
                scope.launch { evaluateAllRoutes() }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (lastDefaultNet != null && lastDefaultNet != network) return
                val ipv4Sig = linkProperties.linkAddresses
                    .filter { it.address is java.net.Inet4Address }
                    .joinToString(",") { it.address.hostAddress.orEmpty() }
                if (ipv4Sig.isNotBlank() && ipv4Sig != lastLinkSignature) {
                    val hadPrev = lastLinkSignature.isNotBlank()
                    lastLinkSignature = ipv4Sig
                    if (hadPrev) {
                        triggerThrottledReconnect()
                    }
                    scope.launch { evaluateAllRoutes() }
                }
            }

            override fun onLost(network: Network) {
                if (lastDefaultNet != null && lastDefaultNet != network) return
                lastDefaultNet = null
                btEngine.triggerImmediateConnect()
                scope.launch {
                    delay(1200)
                    if (cm.activeNetwork != null && !signaling.connected.value) {
                        triggerThrottledReconnect()
                    }
                    evaluateAllRoutes()
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (lastDefaultNet == network) {
                    scope.launch { evaluateAllRoutes() }
                }
            }
        }
        defaultCallback = defCb
        runCatching { cm.registerDefaultNetworkCallback(defCb) }
    }

    suspend fun evaluateAllRoutes() {
        if (evalMutex.isLocked) {
            evalPending.set(true)
            return
        }
        evalMutex.withLock {
            do {
                evalPending.set(false)
                evaluateAllRoutesLocked()
            } while (evalPending.getAndSet(false))
        }
    }

    private suspend fun evaluateAllRoutesLocked() {
        val settings = settingsStore.current()
        val mode = settings.selectedNetworkMode
        val activeNet = cm.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val hasHotspotAp = lanEngine.isHotspotInterfaceActive()
        val hasBluetooth = btEngine.isBluetoothReady()
        val btPeers = btEngine.connectedPeers.value
        val wsOnline = signaling.connected.value
        val localEps = lanEngine.getLocalEndpoints()

        val prevSelf = _selfNetwork.value
        val (newSelfRoute, selfDetail) = when (mode) {
            NetworkMode.LAN -> when {
                hasWifi -> ConnectionType.LAN to "LAN mode active (${localEps.firstOrNull() ?: "Wi-Fi"})"
                else -> ConnectionType.FAILED to "LAN mode selected — Wi-Fi not connected"
            }

            NetworkMode.HOTSPOT -> when {
                hasHotspotAp -> ConnectionType.HOTSPOT to "Hotspot mode active (${localEps.firstOrNull() ?: "AP"})"
                else -> ConnectionType.FAILED to "Hotspot mode selected — Hotspot not active"
            }

            NetworkMode.BLUETOOTH -> when {
                hasBluetooth && btPeers.isNotEmpty() -> ConnectionType.BLUETOOTH to "Bluetooth connected (${btPeers.size} peer)"
                hasBluetooth -> ConnectionType.CONNECTING to "Bluetooth ready — waiting for paired peer"
                else -> ConnectionType.FAILED to "Bluetooth disabled or permission missing"
            }

            NetworkMode.WAN -> when {
                wsOnline -> ConnectionType.WAN to "WAN signaling connected"
                hasWifi || hasCellular -> ConnectionType.CONNECTING to "Connecting to WAN signaling..."
                else -> ConnectionType.OFFLINE to "WAN mode selected — no Internet connection"
            }

            NetworkMode.AUTO -> when {
                hasHotspotAp -> ConnectionType.HOTSPOT to "Hotspot subnet active"
                wsOnline && hasWifi -> ConnectionType.WAN to "Wi-Fi + WAN signaling active"
                hasWifi -> ConnectionType.LAN to "Wi-Fi LAN active"
                wsOnline && hasCellular -> ConnectionType.WAN to "Cellular WAN active"
                hasCellular -> ConnectionType.CONNECTING to "Connecting WAN signaling..."
                hasBluetooth && btPeers.isNotEmpty() -> ConnectionType.BLUETOOTH to "Bluetooth mesh active (${btPeers.size})"
                hasBluetooth -> ConnectionType.BLUETOOTH to "Bluetooth ready"
                else -> ConnectionType.OFFLINE to "Offline"
            }
        }

        _selfNetwork.value = SelfNetworkSnapshot(
            selectedMode = mode,
            activeRoute = newSelfRoute,
            statusDetail = selfDetail,
            hasWifi = hasWifi,
            hasCellular = hasCellular,
            hasHotspotAp = hasHotspotAp,
            hasBluetooth = hasBluetooth,
            signalingConnected = wsOnline,
            localEndpoints = localEps,
            updatedAtMs = System.currentTimeMillis()
        )

        if (prevSelf.activeRoute != newSelfRoute && wsOnline && settings.signalingBaseUrl.isNotBlank()) {
            apiClient.reportNetworkTransition(
                fromRoute = prevSelf.activeRoute.name,
                toRoute = newSelfRoute.name,
                latencyMs = null,
                qualityScore = when (newSelfRoute) {
                    ConnectionType.HOTSPOT, ConnectionType.LAN -> 95
                    ConnectionType.WAN -> 85
                    else -> 40
                },
                endpointHint = localEps.firstOrNull(),
                lanEndpoints = localEps
            )
        }

        val localPeers = lanEngine.discoveredPeers.value
        val contacts = contactDao.getAllOnce()
        val now = System.currentTimeMillis()
        val approved = contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }

        // Probe reachable local candidates concurrently instead of sequentially blocking per peer
        val localRtts = coroutineScope {
            approved.map { c ->
                async {
                    val prevRoute = runCatching { ConnectionType.valueOf(c.connectionType) }
                        .getOrDefault(ConnectionType.OFFLINE)
                    val lp = localPeers[c.peerId]
                    val rtt = if (lp != null && mode != NetworkMode.WAN) {
                        val measured = lanEngine.probePeerLatencyMs(lp.host, lp.tcpPort)
                        if (measured != null) {
                            localMissCount[c.peerId] = 0
                            measured
                        } else {
                            val misses = (localMissCount[c.peerId] ?: 0) + 1
                            localMissCount[c.peerId] = misses
                            if (misses < 2 && (prevRoute == ConnectionType.LAN || prevRoute == ConnectionType.HOTSPOT)) {
                                c.latencyMs ?: 12
                            } else null
                        }
                    } else null
                    c.peerId to rtt
                }
            }.awaitAll().toMap()
        }

        for (contact in approved) {
            val prevRoute = runCatching {
                ConnectionType.valueOf(contact.connectionType)
            }.getOrDefault(ConnectionType.OFFLINE)

            if (contact.peerId.startsWith("web_")) {
                val ip = contact.peerId.removePrefix("web_").replace('_', '.')
                val isRecent = (now - contact.lastSeenMs) < 600_000L // 10 minutes activity window
                val chosenRoute = if (isRecent) ConnectionType.LAN else ConnectionType.OFFLINE
                val routeDetail = if (isRecent) "Web Direct LAN ($ip)" else "Web PC Disconnected"
                val latency = if (isRecent) 4 else null
                val quality = if (isRecent) 98 else 0

                val routeChanged = prevRoute != chosenRoute || contact.activeRouteDetail != routeDetail
                if (routeChanged) {
                    val entity = contact.copy(
                        connectionType = chosenRoute.name,
                        activeRouteDetail = routeDetail,
                        latencyMs = latency,
                        qualityScore = quality,
                        lastSeenMs = if (isRecent) now else contact.lastSeenMs,
                        lastTransitionMessage = if (isRecent) "Web Direct LAN Connected" else "Web PC Offline",
                        lastTransitionAtMs = now
                    )
                    contactDao.upsert(entity)
                }
                continue
            }

            val localPeer = localPeers[contact.peerId]
            val btPeer = btPeers[contact.peerId]
            val localRtt = localRtts[contact.peerId]
            val rtcRoute = webrtcRouteMap[contact.peerId]
            val remotePres = remotePresenceMap[contact.peerId]
            val wanFreshnessWindowMs = if (btPeer != null) 25_000L else 180_000L
            val peerRecentlySeenOnWan = remotePres != null && remotePres.second && (now - remotePres.third < wanFreshnessWindowMs)

            if ((localPeer == null || localRtt == null) && mode != NetworkMode.LAN && mode != NetworkMode.HOTSPOT) {
                signaling.wanRelay.trackPeerPresence(contact.peerId)
                if (wsOnline && (!peerRecentlySeenOnWan || hasWifi)) {
                    val myIps = lanEngine.getLocalEndpoints()
                    if (!peerRecentlySeenOnWan || myIps.isNotEmpty()) {
                        signaling.sendSignal(
                            type = "presence_ping",
                            targetPeerId = contact.peerId,
                            payload = JSONObject()
                                .put("sentAtMs", now)
                                .put("endpoints", org.json.JSONArray(myIps))
                        )
                    }
                }
            }

            val (chosenRoute, routeDetail, latency, quality) = when (mode) {
                NetworkMode.LAN -> when {
                    !hasWifi -> Quad(ConnectionType.FAILED, "Wi-Fi disabled in LAN mode", null, 0)
                    localPeer != null && localRtt != null ->
                        Quad(ConnectionType.LAN, "LAN (${localPeer.host}:${localPeer.tcpPort})", localRtt, 96)
                    else -> Quad(ConnectionType.OFFLINE, "Peer not found on LAN", null, 0)
                }

                NetworkMode.HOTSPOT -> when {
                    !hasHotspotAp -> Quad(ConnectionType.FAILED, "Hotspot inactive", null, 0)
                    localPeer != null && localRtt != null ->
                        Quad(ConnectionType.HOTSPOT, "Hotspot (${localPeer.host}:${localPeer.tcpPort})", localRtt, 98)
                    else -> Quad(ConnectionType.OFFLINE, "Peer not connected to Hotspot", null, 0)
                }

                NetworkMode.BLUETOOTH -> when {
                    !hasBluetooth -> Quad(ConnectionType.FAILED, "Bluetooth disabled", null, 0)
                    btPeer != null ->
                        Quad(ConnectionType.BLUETOOTH, "Bluetooth (${btPeer.deviceAddress})", btPeer.latencyMs ?: 25, 82)
                    else -> Quad(ConnectionType.OFFLINE, "Peer not connected via Bluetooth", null, 0)
                }

                NetworkMode.WAN -> when {
                    !wsOnline && !(hasWifi || hasCellular) -> Quad(ConnectionType.OFFLINE, "No Internet", null, 0)
                    !wsOnline -> Quad(ConnectionType.CONNECTING, "Connecting WAN signaling...", null, 20)
                    rtcRoute?.first == ConnectionType.DIRECT_P2P -> {
                        wanTunnelFailures[contact.peerId] = 0
                        Quad(ConnectionType.DIRECT_P2P, "WebRTC Direct P2P (WAN)", rtcRoute.second, 90)
                    }
                    rtcRoute?.first == ConnectionType.RELAY -> {
                        wanTunnelFailures[contact.peerId] = 0
                        Quad(ConnectionType.RELAY, "TURN Relay (WAN)", rtcRoute.second, 70)
                    }
                    peerRecentlySeenOnWan -> {
                        val lastAttempt = lastWanTunnelAttemptMs[contact.peerId] ?: 0L
                        val fails = wanTunnelFailures[contact.peerId] ?: 0
                        val backoff = when (fails) {
                            0 -> 25_000L
                            1 -> 60_000L
                            2 -> 120_000L
                            else -> 300_000L
                        }
                        if (now - lastAttempt > backoff) {
                            lastWanTunnelAttemptMs[contact.peerId] = now
                            wanTunnelFailures[contact.peerId] = fails + 1
                            onWanTunnelNeeded?.invoke(contact.peerId)
                        }
                        Quad(ConnectionType.WAN, "WAN Encrypted Tunnel", remoteLatencyMap[contact.peerId], 86)
                    }
                    else -> Quad(ConnectionType.CONNECTING, "Searching Peer on WAN...", null, 30)
                }

                NetworkMode.AUTO -> when {
                    localPeer != null && localRtt != null && (localPeer.isHotspotSubnet || hasHotspotAp) ->
                        Quad(ConnectionType.HOTSPOT, "Hotspot (${localPeer.host})", localRtt, 98)
                    localPeer != null && localRtt != null ->
                        Quad(ConnectionType.LAN, "Local LAN (${localPeer.host})", localRtt, 96)
                    rtcRoute?.first == ConnectionType.DIRECT_P2P -> {
                        wanTunnelFailures[contact.peerId] = 0
                        Quad(ConnectionType.DIRECT_P2P, "WebRTC Direct P2P", rtcRoute.second, 90)
                    }
                    rtcRoute?.first == ConnectionType.RELAY -> {
                        wanTunnelFailures[contact.peerId] = 0
                        Quad(ConnectionType.RELAY, "TURN Relay Fallback", rtcRoute.second, 70)
                    }
                    wsOnline && peerRecentlySeenOnWan -> {
                        val lastAttempt = lastWanTunnelAttemptMs[contact.peerId] ?: 0L
                        val fails = wanTunnelFailures[contact.peerId] ?: 0
                        val backoff = when (fails) {
                            0 -> 25_000L
                            1 -> 60_000L
                            2 -> 120_000L
                            else -> 300_000L
                        }
                        if (now - lastAttempt > backoff) {
                            lastWanTunnelAttemptMs[contact.peerId] = now
                            wanTunnelFailures[contact.peerId] = fails + 1
                            onWanTunnelNeeded?.invoke(contact.peerId)
                        }
                        Quad(ConnectionType.WAN, "WAN Encrypted Tunnel", remoteLatencyMap[contact.peerId], 84)
                    }
                    btPeer != null ->
                        Quad(ConnectionType.BLUETOOTH, "Bluetooth (${btPeer.deviceAddress})", btPeer.latencyMs ?: 25, 80)
                    !wsOnline && btWanBridgeActive && btPeers.isNotEmpty() ->
                        Quad(ConnectionType.RELAY, "WAN via Bluetooth Bridge", 95, 72)
                    wsOnline ->
                        Quad(ConnectionType.CONNECTING, "Searching Peer on WAN...", null, 30)
                    hasWifi || hasCellular || newSelfRoute == ConnectionType.RECONNECTING ->
                        Quad(ConnectionType.CONNECTING, "Connecting WAN...", null, 20)
                    else ->
                        Quad(ConnectionType.OFFLINE, "Peer unreachable", null, 0)
                }
            }

            val latencyDiffSignificant = when {
                contact.latencyMs == null && latency == null -> false
                contact.latencyMs == null || latency == null -> true
                else -> abs(contact.latencyMs - latency) >= 25
            }

            val lastTransition = lastTransitionMap[contact.peerId] ?: (prevRoute to 0L)
            val isFlapDowngrade = (prevRoute == ConnectionType.DIRECT_P2P || prevRoute == ConnectionType.LAN || prevRoute == ConnectionType.HOTSPOT || prevRoute == ConnectionType.WAN || prevRoute == ConnectionType.BLUETOOTH) &&
                (chosenRoute == ConnectionType.CONNECTING || (chosenRoute == ConnectionType.OFFLINE && prevRoute != ConnectionType.OFFLINE)) ||
                ((prevRoute == ConnectionType.DIRECT_P2P || prevRoute == ConnectionType.LAN || prevRoute == ConnectionType.HOTSPOT) && chosenRoute == ConnectionType.WAN)
            val flapHoldDuration = if (prevRoute == ConnectionType.LAN || prevRoute == ConnectionType.HOTSPOT) 10_000L else 6_000L
            val effectiveRoute = if (isFlapDowngrade && (now - lastTransition.second < flapHoldDuration)) {
                prevRoute
            } else {
                chosenRoute
            }

            if (prevRoute != effectiveRoute) {
                lastTransitionMap[contact.peerId] = effectiveRoute to now
                val msg = formatTransitionMessage(contact.displayName, prevRoute, effectiveRoute)
                val lastNotif = lastNotifiedAtMs[contact.peerId] ?: 0L
                val isWanSubRouteSwitch = (prevRoute == ConnectionType.WAN && effectiveRoute == ConnectionType.DIRECT_P2P) ||
                    (prevRoute == ConnectionType.DIRECT_P2P && effectiveRoute == ConnectionType.WAN) ||
                    (prevRoute == ConnectionType.RELAY && effectiveRoute == ConnectionType.DIRECT_P2P) ||
                    (prevRoute == ConnectionType.DIRECT_P2P && effectiveRoute == ConnectionType.RELAY) ||
                    (prevRoute == ConnectionType.WAN && effectiveRoute == ConnectionType.RELAY) ||
                    (prevRoute == ConnectionType.RELAY && effectiveRoute == ConnectionType.WAN)
                val isTransientReconnect = isWanSubRouteSwitch ||
                    effectiveRoute == ConnectionType.CONNECTING ||
                    (prevRoute == ConnectionType.CONNECTING && effectiveRoute == ConnectionType.WAN) ||
                    ((prevRoute == ConnectionType.WAN && effectiveRoute == ConnectionType.LAN) && (now - (lastTransitionLogAtMs[contact.peerId] ?: 0L) < 120_000L)) ||
                    ((prevRoute == ConnectionType.LAN && effectiveRoute == ConnectionType.WAN) && (now - (lastTransitionLogAtMs[contact.peerId] ?: 0L) < 120_000L))
                val shouldNotify = !isTransientReconnect &&
                    (now - lastNotif > 90_000L) &&
                    !(prevRoute == ConnectionType.OFFLINE && effectiveRoute == ConnectionType.FAILED)

                val lastLog = lastTransitionLogAtMs[contact.peerId] ?: 0L
                if (!isTransientReconnect && (now - lastLog > 90_000L)) {
                    lastTransitionLogAtMs[contact.peerId] = now
                    transitionDao.insert(
                        NetworkTransitionEntity(
                            eventId = UUID.randomUUID().toString(),
                            peerId = contact.peerId,
                            peerName = contact.displayName,
                            fromRoute = prevRoute.name,
                            toRoute = effectiveRoute.name,
                            summary = msg,
                            latencyMs = latency,
                            routeDetail = routeDetail,
                            timestampMs = now
                        )
                    )
                }
                contactDao.upsert(
                    contact.copy(
                        connectionType = effectiveRoute.name,
                        activeRouteDetail = routeDetail,
                        latencyMs = latency,
                        qualityScore = quality,
                        lastTransitionMessage = msg,
                        lastTransitionAtMs = now,
                        lastSeenMs = if (effectiveRoute != ConnectionType.OFFLINE && effectiveRoute != ConnectionType.FAILED) now else contact.lastSeenMs
                    )
                )
                if (shouldNotify) {
                    lastNotifiedAtMs[contact.peerId] = now
                    _liveNotifications.emit(
                        LiveRouteNotification(
                            id = UUID.randomUUID().toString(),
                            peerId = contact.peerId,
                            title = contact.displayName,
                            message = msg,
                            fromRoute = prevRoute,
                            toRoute = effectiveRoute,
                            latencyMs = latency,
                            timestampMs = now
                        )
                    )
                }
            } else if (latencyDiffSignificant || contact.activeRouteDetail != routeDetail) {
                contactDao.upsert(
                    contact.copy(
                        activeRouteDetail = routeDetail,
                        latencyMs = latency,
                        qualityScore = quality
                    )
                )
            }
        }
    }

    private fun formatTransitionMessage(
        name: String,
        from: ConnectionType,
        to: ConnectionType
    ): String = when {
        to == ConnectionType.RECONNECTING -> "Connection lost — Reconnecting."
        to == ConnectionType.FAILED -> "Connection failed in selected mode."
        from == ConnectionType.OFFLINE || from == ConnectionType.RECONNECTING || from == ConnectionType.CONNECTING -> when (to) {
            ConnectionType.HOTSPOT -> "$name connected via Hotspot."
            ConnectionType.LAN -> "Connection restored — Connected via LAN."
            ConnectionType.RELAY -> "$name switched to Relay Connection."
            ConnectionType.WAN -> "$name online via WAN."
            else -> "Connection restored — Connected via ${to.label}."
        }
        to == ConnectionType.RELAY -> "$name switched to Relay Connection."
        to == ConnectionType.HOTSPOT && from != ConnectionType.HOTSPOT -> "$name connected via Hotspot."
        else -> "$name switched from ${from.label} to ${to.label}."
    }

    suspend fun getPeerEndpoints(peerId: String): List<String> {
        val list = mutableListOf<String>()
        val contact = contactDao.getById(peerId) ?: return emptyList()
        if (contact.lanEndpointsJson.isNotBlank()) {
            runCatching {
                val arr = org.json.JSONArray(contact.lanEndpointsJson)
                for (i in 0 until arr.length()) {
                    val ep = arr.optString(i)
                    if (ep.isNotBlank() && ep !in list) list.add(ep)
                }
            }
        }
        val detail = contact.activeRouteDetail
        val regex = Regex("""\b(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})(?::(\d+))?\b""")
        val match = regex.find(detail)
        if (match != null) {
            val ip = match.groupValues[1]
            val port = match.groupValues[2].takeIf { it.isNotBlank() } ?: LanTransportEngine.DEFAULT_TCP_PORT.toString()
            val ep = "$ip:$port"
            if (ep !in list) list.add(ep)
        }
        return list
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
