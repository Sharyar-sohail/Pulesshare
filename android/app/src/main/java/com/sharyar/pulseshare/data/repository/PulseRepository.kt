package com.sharyar.pulseshare.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.data.local.*
import com.sharyar.pulseshare.data.remote.BackendApiClient
import com.sharyar.pulseshare.data.remote.SignalPacket
import com.sharyar.pulseshare.data.remote.SignalingSocketClient
import com.sharyar.pulseshare.domain.model.*
import com.sharyar.pulseshare.files.ReceivedFileManager
import com.sharyar.pulseshare.hotspot.HotspotApkServer
import com.sharyar.pulseshare.hotspot.WebPortalListener
import com.sharyar.pulseshare.location.LiveLocationManager
import com.sharyar.pulseshare.network.DiscoveredLocalPeer
import com.sharyar.pulseshare.network.HybridConnectionManager
import com.sharyar.pulseshare.network.LanTransportEngine
import com.sharyar.pulseshare.network.LocalTransportEvent
import com.sharyar.pulseshare.service.NotificationHelper
import com.sharyar.pulseshare.tempvideo.TempVideoChannelManager
import com.sharyar.pulseshare.webrtc.WebRtcEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

data class AppNotificationItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val type: String,
    val title: String,
    val body: String,
    val peerId: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

data class RelayedWebServerInfo(
    val hostPeerId: String,
    val hostName: String,
    val securityPin: String,
    val serverUrl: String,
    val publicCommUrl: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

class PulseRepository(
    private val context: Context,
    private val crypto: CryptoManager,
    private val db: PulseDatabase,
    private val settingsStore: SettingsDataStore,
    private val apiClient: BackendApiClient,
    private val signaling: SignalingSocketClient,
    private val lanEngine: LanTransportEngine,
    private val btEngine: com.sharyar.pulseshare.network.BluetoothTransportEngine,
    private val connectionManager: HybridConnectionManager,
    private val webRtcEngine: WebRtcEngine,
    private val receivedFileManager: ReceivedFileManager,
    private val locationManager: LiveLocationManager,
    private val tempVideoManager: TempVideoChannelManager,
    private val hotspotApkServer: com.sharyar.pulseshare.hotspot.HotspotApkServer? = null
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("PulseRepository", "Repository async error: ${t.message}", t)
        }
    )

    private val seenEnvelopeIds = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    private val _incomingMessagePopup = MutableSharedFlow<Triple<String, String, String>>(extraBufferCapacity = 16)
    val incomingMessagePopup: SharedFlow<Triple<String, String, String>> = _incomingMessagePopup

    private val _typingPeers = MutableStateFlow<Map<String, Long>>(emptyMap())
    val typingPeers: StateFlow<Map<String, Long>> = _typingPeers

    private val _incomingPairingRequest = MutableStateFlow<ContactEntity?>(null)
    val incomingPairingRequest: StateFlow<ContactEntity?> = _incomingPairingRequest

    private val _notificationFeed = MutableStateFlow<List<AppNotificationItem>>(emptyList())
    val notificationFeed: StateFlow<List<AppNotificationItem>> = _notificationFeed

    private val _relayedWebServers = MutableStateFlow<List<RelayedWebServerInfo>>(emptyList())
    val relayedWebServers: StateFlow<List<RelayedWebServerInfo>> = _relayedWebServers

    private suspend fun announceWebServerOverBluetooth(peerIds: Set<String>) {
        val srv = hotspotApkServer ?: return
        val st = srv.state.value
        if (!st.active || peerIds.isEmpty()) return
        val me = crypto.getOrCreateIdentity()
        val settings = settingsStore.current()
        val frame = JSONObject().apply {
            put("type", "web_server_announce")
            put("hostPeerId", me.peerId)
            put("hostName", settings.displayName.ifBlank { settings.username.ifBlank { "PulseShare Host" } })
            put("securityPin", st.securityPin)
            put("serverUrl", st.serverUrl)
            put("publicCommUrl", st.publicCommUrl)
        }
        peerIds.forEach { pid -> btEngine.sendFrameToPeer(pid, frame) }
    }

    fun clearNotificationFeed() {
        _notificationFeed.value = emptyList()
    }

    private fun pushNotification(type: String, title: String, body: String, peerId: String? = null) {
        val item = AppNotificationItem(type = type, title = title, body = body, peerId = peerId)
        _notificationFeed.value = (listOf(item) + _notificationFeed.value).take(50)
    }

    private suspend fun buildAvatarThumbnailB64(): String? = runCatching {
        val uriStr = settingsStore.current().avatarUri
        if (uriStr.isBlank()) return null
        fun openAvatarStream(): java.io.InputStream? {
            return if (uriStr.startsWith("/")) {
                val f = java.io.File(uriStr)
                if (f.exists() && f.length() > 0) java.io.FileInputStream(f) else null
            } else {
                context.contentResolver.openInputStream(Uri.parse(uriStr))
            }
        }
        val boundsOpts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openAvatarStream()?.use { android.graphics.BitmapFactory.decodeStream(it, null, boundsOpts) }
        var sample = 1
        while (boundsOpts.outWidth / sample > 256 || boundsOpts.outHeight / sample > 256) {
            sample *= 2
        }
        val decodeOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = openAvatarStream()?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null
        val size = 96
        val scaled = android.graphics.Bitmap.createScaledBitmap(decoded, size, size, true)
        val baos = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, baos)
        if (scaled != decoded) scaled.recycle()
        decoded.recycle()
        android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
    }.getOrNull()

    private fun savePeerAvatarFromB64(peerId: String, b64: String?) {
        if (peerId.isBlank() || b64.isNullOrBlank()) return
        runCatching {
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > 256_000) return
            val dir = java.io.File(context.filesDir, "avatars").apply { mkdirs() }
            java.io.File(dir, "$peerId.jpg").writeBytes(bytes)
            com.sharyar.pulseshare.ui.components.AvatarSyncBus.version.value++
        }
    }

    fun broadcastProfileAvatarToContacts() {
        scope.launch {
            val me = crypto.getOrCreateIdentity()
            val settings = settingsStore.current()
            val avatarB64 = buildAvatarThumbnailB64()
            val payload = JSONObject().apply {
                put("type", "profile_sync")
                put("peerId", me.peerId)
                put("username", settings.username)
                put("displayName", settings.displayName)
                if (!avatarB64.isNullOrBlank()) put("avatarB64", avatarB64)
            }
            val approved = db.contactDao().observeAll().first().filter { it.pairingStatus == PairingStatus.APPROVED.name }
            approved.forEach { contact ->
                lanEngine.discoveredPeers.value[contact.peerId]?.let { lp ->
                    lanEngine.sendFrameToLocalPeer(lp, payload)
                }
                if (btEngine.connectedPeers.value.containsKey(contact.peerId)) {
                    btEngine.sendFrameToPeer(contact.peerId, payload)
                }
                signaling.sendSignal("profile_sync", targetPeerId = contact.peerId, payload = payload)
                signaling.wanRelay.publishRetainedRequest(
                    contact.peerId,
                    JSONObject().put("type", "profile_sync")
                        .put("targetPeerId", contact.peerId)
                        .put("timestamp", System.currentTimeMillis())
                        .put("payload", payload)
                )
            }
        }
    }

    fun dismissIncomingPairingRequest() {
        _incomingPairingRequest.value = null
    }

    private val _activeSixDigitCode = MutableStateFlow<Pair<String, Long>?>(null)
    val activeSixDigitCode: StateFlow<Pair<String, Long>?> = _activeSixDigitCode

    private val peerSendLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val pendingGroupFileHints = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private val pausedTransferIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val cancelledTransferIds = java.util.Collections.synchronizedSet(HashSet<String>())

    private var pendingCodePairingDeferred: kotlinx.coroutines.CompletableDeferred<Result<String>>? = null

    val contactsFlow: Flow<List<ContactEntity>> = db.contactDao().observeAll()
    val groupsFlow: Flow<List<GroupEntity>> = db.groupDao().observeAll()
    val allMessagesFlow: Flow<List<MessageEntity>> = db.messageDao().observeAll()
    val unreadIncomingCountFlow: Flow<Int> = db.messageDao().observeUnreadIncomingCount()
    val transfersFlow: Flow<List<FileTransferEntity>> = db.fileTransferDao().observeAll()
    val receivedFilesFlow: Flow<List<ReceivedFileEntity>> = db.receivedFileDao().observeAll()
    val transitionsFlow: Flow<List<NetworkTransitionEntity>> = db.networkTransitionDao().observeRecent()
    val callLogsFlow: Flow<List<CallLogEntity>> = db.callLogDao().observeAll()
    val backupHistoryFlow: Flow<List<BackupEntity>> = db.backupDao().observeAll()
    val pendingOutboxCountFlow: Flow<Int> = db.offlineOutboxDao().observePendingCount()

    fun observeConversation(conversationId: String): Flow<List<MessageEntity>> =
        db.messageDao().observeConversation(conversationId)

    private val pipelinesStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    fun startRealtimePipelines() {
        if (!pipelinesStarted.compareAndSet(false, true)) return
        scope.launch { runCatching { db.networkTransitionDao().pruneWanFlaps() } }
        connectionManager.onWanTunnelNeeded = { peerId ->
            val myId = crypto.getOrCreateIdentity().peerId
            if (myId < peerId && webRtcEngine.callSession.value.state == CallState.IDLE) {
                scope.launch {
                    runCatching { webRtcEngine.ensureDataChannelOpen(peerId) }
                }
            }
        }
        scope.launch {
            signaling.packets.collect { pkt -> runCatching { handleSignalPacket(pkt) } }
        }
        scope.launch {
            lanEngine.events.collect { ev -> runCatching { handleLocalTransportEvent(ev) } }
        }
        scope.launch {
            btEngine.events.collect { ev -> runCatching { handleBluetoothEvent(ev) } }
        }
        scope.launch {
            btEngine.connectedPeers.collect { peers ->
                if (peers.isNotEmpty()) {
                    val eps = lanEngine.getLocalEndpoints()
                    if (eps.isNotEmpty()) {
                        btEngine.broadcastWifiHandshake(eps, lanEngine.isHotspotInterfaceActive())
                    }
                    announceWebServerOverBluetooth(peers.keys)
                    val wanUp = signaling.wanRelay.connected.value
                    val bridgeMsg = JSONObject().put("type", "bt_bridge_status").put("wanOnline", wanUp)
                    for (btPeerId in peers.keys) {
                        if (wanUp) {
                            signaling.wanRelay.subscribeBridgePeer(btPeerId)
                        }
                        btEngine.sendFrameToPeer(btPeerId, bridgeMsg)
                    }
                    flushOfflineOutbox()
                    resumePendingFileTransfers()
                } else {
                    connectionManager.setBtWanBridgeActive(false)
                }
            }
        }
        hotspotApkServer?.let { srv ->
            scope.launch {
                srv.state.collect { st ->
                    val peers = btEngine.connectedPeers.value.keys
                    if (st.active && peers.isNotEmpty()) {
                        announceWebServerOverBluetooth(peers)
                    }
                }
            }
        }
        scope.launch {
            webRtcEngine.dataChannelMessages.collect { (peerId, bytes) ->
                runCatching { handleWebRtcDataChannelBytes(peerId, bytes) }
            }
        }
        scope.launch {
            signaling.connected.collect { isOnline ->
                if (isOnline) {
                    val myUsername = settingsStore.current().username.trim()
                    if (myUsername.isNotBlank()) {
                        signaling.wanRelay.subscribeCodeTopic("user_${myUsername.lowercase()}")
                    }
                    _activeSixDigitCode.value?.let { (code, exp) ->
                        if (System.currentTimeMillis() < exp) {
                            signaling.wanRelay.subscribeCodeTopic(code)
                        }
                    }
                    syncPairingsFromBackend()
                    broadcastProfileAvatarToContacts()
                    syncGroupsFromBackend()
                    syncPendingFromBackend()
                    flushOfflineOutbox()
                }
            }
        }
        // Do not post OS status bar notifications for network route transitions (UI displays active route badge/detail directly)
        scope.launch {
            connectionManager.liveNotifications.collect { _ ->
                // Suppressed: route status is shown directly in-app on contact cards and badges
            }
        }
        connectionManager.onNetworkRestoredOrChanged = {
            scope.launch {
                webRtcEngine.restartIceIfInCall()
                delay(1200)
                connectionManager.pingApprovedPeersOverWan()
                flushOfflineOutbox()
                resumePendingFileTransfers()
            }
        }
        scope.launch {
            lanEngine.discoveredPeers.collect { peers ->
                if (peers.isNotEmpty()) {
                    flushOfflineOutbox()
                    resumePendingFileTransfers()
                }
            }
        }
        resumePendingFileTransfers()
        locationManager.onLocalUpdate = { targetPeerId, msgId, active, lat, lon, acc ->
            if (!msgId.isNullOrBlank()) {
                scope.launch {
                    val existing = db.messageDao().getById(msgId)
                    if (existing != null) {
                        val nextJson = JSONObject().apply {
                            if (lat != null) put("lat", lat)
                            if (lon != null) put("lon", lon)
                            if (acc != null) put("acc", acc.toDouble())
                            put("active", active)
                            put("updatedAtMs", System.currentTimeMillis())
                        }.toString()
                        db.messageDao().upsert(existing.copy(body = nextJson))
                    }
                }
            }
        }
        locationManager.transportDispatcher = { peerId, payload ->
            relayPacketToTarget(peerId, payload)
        }
    }

    suspend fun completeIdentitySetup(username: String, displayName: String, bio: String): Result<String> {
        crypto.getOrCreateIdentity()
        settingsStore.setIdentityProfile(username.trim(), displayName.trim(), bio.trim())
        val regResult = apiClient.registerIdentity(username.trim(), displayName.trim())
        if (regResult.isSuccess) {
            signaling.start()
        }
        return regResult
    }

    suspend fun syncPairingsFromBackend() {
        val arr = apiClient.fetchPairings().getOrNull() ?: return
        for (i in 0 until arr.length()) {
            runCatching {
                val obj = arr.getJSONObject(i)
                val peerId = obj.optString("contact_peer_id").takeIf { it.isNotBlank() } ?: return@runCatching
                val existing = db.contactDao().getById(peerId)
                db.contactDao().upsert(
                    ContactEntity(
                        peerId = peerId,
                        username = obj.optString("contact_username", peerId.take(10)),
                        displayName = obj.optString("contact_display_name", "PulseShare User"),
                        ed25519PublicKey = obj.optString("contact_ed25519_public_key", ""),
                        x25519PublicKey = obj.optString("contact_x25519_public_key", ""),
                        pairingStatus = obj.optString("status", "ACCEPTED"),
                        verifiedFingerprint = obj.optString("verified_fingerprint", ""),
                        connectionType = existing?.connectionType ?: ConnectionType.OFFLINE.name,
                        activeRouteDetail = existing?.activeRouteDetail ?: "Checking route...",
                        latencyMs = existing?.latencyMs,
                        qualityScore = existing?.qualityScore ?: 0,
                        lanEndpointsJson = existing?.lanEndpointsJson ?: "[]",
                        lastSeenMs = existing?.lastSeenMs ?: System.currentTimeMillis(),
                        lastTransitionMessage = existing?.lastTransitionMessage,
                        lastTransitionAtMs = existing?.lastTransitionAtMs,
                        isPinned = existing?.isPinned ?: false,
                        isArchived = existing?.isArchived ?: false,
                        isMuted = existing?.isMuted ?: false
                    )
                )
            }
        }
    }

    fun generateSixDigitPairingCode(): Pair<String, Long> {
        val existing = _activeSixDigitCode.value
        val now = System.currentTimeMillis()
        if (existing != null && existing.second > now + 60_000L) {
            return existing
        }
        val code = (100000..999999).random().toString()
        val expiresAt = now + 15 * 60_000L
        _activeSixDigitCode.value = code to expiresAt
        lanEngine.setActivePairingCode(code, expiresAt)
        signaling.wanRelay.subscribeCodeTopic(code)
        return code to expiresAt
    }

    private suspend fun triggerAutoReconnectFriendRequest(peerId: String) {
        if (peerId.isBlank() || peerId.startsWith("web_")) return
        val existing = db.contactDao().getById(peerId)
        if (existing != null) return
        val now = System.currentTimeMillis()
        val entity = ContactEntity(
            peerId = peerId,
            username = peerId.take(10),
            displayName = "Peer ${peerId.take(6)}",
            ed25519PublicKey = "",
            x25519PublicKey = "",
            pairingStatus = PairingStatus.PENDING_INCOMING.name,
            verifiedFingerprint = "PENDING_RESYNC",
            connectionType = ConnectionType.WAN.name,
            activeRouteDetail = "Re-sync Friend Request",
            latencyMs = null,
            qualityScore = 80,
            lanEndpointsJson = "[]",
            lastSeenMs = now,
            lastTransitionMessage = "Friend returned online — Tap Accept to restore permanent link",
            lastTransitionAtMs = now,
            isPinned = false,
            isArchived = false,
            isMuted = false
        )
        db.contactDao().upsert(entity)
        _incomingPairingRequest.value = entity
        val me = crypto.getOrCreateIdentity()
        val settings = settingsStore.current()
        val reqPayload = JSONObject().apply {
            put("type", "pairing_request")
            put("peerId", me.peerId)
            put("username", settings.username.ifBlank { me.peerId.take(10) })
            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
            put("ed25519PublicKey", me.ed25519PublicKeyB64)
            put("x25519PublicKey", me.x25519PublicKeyB64)
        }
        signaling.sendSignal("pairing_request", targetPeerId = peerId, payload = reqPayload)
        lanEngine.discoveredPeers.value[peerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(lp, reqPayload)
        }
    }

    private fun webPeerIdForIp(remoteIp: String): String =
        "web_${remoteIp.trim().replace('.', '_').replace(':', '_')}"

    private suspend fun ensureWebContactApproved(remoteIp: String, browserCode: String = "WEB"): ContactEntity {
        val cleanIp = remoteIp.trim()
        val webPeerId = webPeerIdForIp(cleanIp)
        val webName = "Web PC ($cleanIp)"
        val now = System.currentTimeMillis()
        val existing = db.contactDao().getById(webPeerId)
        val preservedName = existing?.displayName?.takeIf { it.isNotBlank() && !it.startsWith("Web PC (") } ?: webName
        val entity = existing?.copy(
            displayName = preservedName,
            pairingStatus = PairingStatus.APPROVED.name,
            connectionType = ConnectionType.LAN.name,
            activeRouteDetail = "Web Portal Direct LAN",
            latencyMs = 5,
            qualityScore = 100,
            lastSeenMs = now
        ) ?: ContactEntity(
            peerId = webPeerId,
            username = "web_${browserCode.ifBlank { "pc" }}",
            displayName = webName,
            ed25519PublicKey = "WEB_ED25519_$cleanIp",
            x25519PublicKey = "WEB_X25519_$cleanIp",
            pairingStatus = PairingStatus.APPROVED.name,
            verifiedFingerprint = "WEB_FP_${browserCode.ifBlank { cleanIp }}",
            connectionType = ConnectionType.LAN.name,
            activeRouteDetail = "Web Portal Direct LAN",
            latencyMs = 5,
            qualityScore = 100,
            lanEndpointsJson = "[\"http://$cleanIp:8080\"]",
            lastSeenMs = now,
            lastTransitionMessage = "Connected via Web Portal",
            lastTransitionAtMs = now,
            isPinned = false,
            isArchived = false,
            isMuted = false
        )
        db.contactDao().upsert(entity)
        return entity
    }

    private var attachedHotspotServer: HotspotApkServer? = null

    fun attachHotspotServer(hotspotServer: HotspotApkServer) {
        attachedHotspotServer = hotspotServer
        hotspotServer.webPortalListener = object : WebPortalListener {
            override suspend fun onWebPinUnlocked(remoteIp: String) {
                ensureWebContactApproved(remoteIp)
            }
            override suspend fun onWebPairingRequest(remoteIp: String, browserCode: String, submittedCode: String): Pair<Boolean, String> {
                val cleanIp = remoteIp.trim()
                val webPeerId = webPeerIdForIp(cleanIp)
                val activeName = hotspotServer.activeWebClients.value.firstOrNull {
                    (browserCode.isNotBlank() && it.pcCode == browserCode) || it.ip == cleanIp
                }?.displayName?.takeIf { it.isNotBlank() }
                val webName = activeName ?: "Web PC ($cleanIp)"
                val existing = db.contactDao().getById(webPeerId)
                val currentPin = hotspotServer.state.value.securityPin
                val isPinMatch = (submittedCode == currentPin && currentPin.isNotBlank()) ||
                    (submittedCode == _activeSixDigitCode.value?.first)

                if (!isPinMatch) {
                    return Pair(false, "Invalid 6-digit Security PIN. Please check the PIN displayed on the phone.")
                }

                val newStatus = PairingStatus.PENDING_INCOMING.name
                val entity = existing?.copy(
                    displayName = webName,
                    pairingStatus = newStatus,
                    lastSeenMs = System.currentTimeMillis()
                ) ?: ContactEntity(
                    peerId = webPeerId,
                    username = "web_$browserCode",
                    displayName = webName,
                    ed25519PublicKey = "WEB_ED25519_$cleanIp",
                    x25519PublicKey = "WEB_X25519_$cleanIp",
                    pairingStatus = newStatus,
                    verifiedFingerprint = "WEB_FP_$browserCode",
                    connectionType = ConnectionType.LAN.name,
                    activeRouteDetail = "Web Portal Direct LAN",
                    latencyMs = 5,
                    qualityScore = 100,
                    lanEndpointsJson = "[\"http://$cleanIp:8080\"]",
                    lastSeenMs = System.currentTimeMillis(),
                    lastTransitionMessage = "Connected via Web Portal",
                    lastTransitionAtMs = System.currentTimeMillis(),
                    isPinned = false,
                    isArchived = false,
                    isMuted = false
                )
                db.contactDao().upsert(entity)

                _incomingPairingRequest.value = entity
                NotificationHelper.postAlert(
                    context,
                    NotificationHelper.CHANNEL_MESSAGES,
                    webPeerId.hashCode(),
                    "Web Connection Request",
                    "$webName submitted correct PIN and wants to connect. Tap to approve.",
                    playBell = true
                )
                return Pair(true, "PIN verified! Connection request sent to phone. Tap 'Accept' on your phone to unlock full Web Portal.")
            }

            override suspend fun checkWebPairStatus(remoteIp: String): String {
                val cleanIp = remoteIp.trim()
                val webPeerId = webPeerIdForIp(cleanIp)
                val c = db.contactDao().getById(webPeerId) ?: return "none"
                return when (c.pairingStatus) {
                    PairingStatus.APPROVED.name -> "approved"
                    PairingStatus.PENDING_INCOMING.name -> "pending"
                    else -> "none"
                }
            }

            override suspend fun onWebFileUpload(file: File, fileName: String, mimeType: String, remoteIp: String) {
                val contact = ensureWebContactApproved(remoteIp)
                val webPeerId = contact.peerId
                val senderName = contact.displayName
                val reg = receivedFileManager.registerReceivedFile(
                    file = file,
                    declaredMime = mimeType,
                    senderPeerId = webPeerId,
                    senderName = senderName
                )
                insertIncomingMediaChatMessage(
                    transferId = UUID.randomUUID().toString(),
                    peerId = webPeerId,
                    senderName = senderName,
                    file = File(reg.filePath),
                    mimeType = reg.mimeType
                )
                NotificationHelper.postAlert(
                    context,
                    NotificationHelper.CHANNEL_MESSAGES,
                    webPeerId.hashCode(),
                    "File from $senderName",
                    fileName,
                    playBell = true
                )
            }

            override suspend fun onWebChatMessage(remoteIp: String, senderName: String, text: String): Boolean {
                val cleanIp = remoteIp.trim()
                val contact = ensureWebContactApproved(cleanIp)
                val webPeerId = contact.peerId
                val convId = conversationIdForPeer(webPeerId)
                val msgId = "web_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
                db.messageDao().upsert(
                    MessageEntity(
                        messageId = msgId,
                        conversationId = convId,
                        senderPeerId = webPeerId,
                        senderName = senderName.ifBlank { "Web PC ($cleanIp)" },
                        msgType = MessageType.TEXT.name,
                        body = text,
                        mediaPath = null,
                        mediaMime = null,
                        mediaSizeBytes = 0L,
                        replyToId = null,
                        replyPreview = null,
                        reactionsJson = "{}",
                        status = MessageStatus.DELIVERED.name,
                        isIncoming = true,
                        isEdited = false,
                        isDeleted = false,
                        isPinned = false,
                        timestampMs = System.currentTimeMillis()
                    )
                )
                _incomingMessagePopup.emit(Triple(webPeerId, senderName.ifBlank { "Web PC ($cleanIp)" }, text))
                NotificationHelper.postAlert(
                    context,
                    NotificationHelper.CHANNEL_MESSAGES,
                    webPeerId.hashCode(),
                    senderName.ifBlank { "Web PC ($cleanIp)" },
                    text,
                    playBell = true
                )
                return true
            }

            override suspend fun getWebChatMessages(remoteIp: String): List<JSONObject> {
                val cleanIp = remoteIp.trim()
                val webPeerId = webPeerIdForIp(cleanIp)
                val now = System.currentTimeMillis()
                db.contactDao().getById(webPeerId)?.let { c ->
                    if (now - c.lastSeenMs > 8_000L) {
                        db.contactDao().upsert(c.copy(lastSeenMs = now))
                    }
                }
                val convId = conversationIdForPeer(webPeerId)
                val list = db.messageDao().getRecentByConversation(convId, 40).reversed()
                return list.map { msg ->
                    val hasFile = !msg.mediaPath.isNullOrBlank() || msg.msgType in setOf("FILE", "IMAGE", "VIDEO", "AUDIO", "DOCUMENT")
                    val fileName = msg.body.takeIf { it.isNotBlank() && !it.startsWith("{") }
                        ?: (msg.mediaPath?.let { File(it).name } ?: "download")
                    val sizeMb = if (msg.mediaSizeBytes > 0) "%.1f".format(msg.mediaSizeBytes / (1024.0 * 1024.0)) else ""
                    JSONObject().apply {
                        put("id", msg.messageId)
                        put("sender", msg.senderName)
                        put("isIncoming", msg.isIncoming)
                        put("text", msg.body)
                        put("type", msg.msgType)
                        put("hasFile", hasFile)
                        put("fileName", fileName)
                        put("fileSizeMb", sizeMb)
                        put("downloadUrl", if (hasFile) "/api/v1/chat_file/${msg.messageId}" else "")
                        put("mediaPath", msg.mediaPath.orEmpty())
                        put("mediaMime", msg.mediaMime.orEmpty())
                        put("timestamp", msg.timestampMs)
                    }
                }
            }

            override suspend fun getChatFile(messageId: String): Triple<File, String, String>? {
                val msg = db.messageDao().getById(messageId) ?: return null
                val path = msg.mediaPath
                if (!path.isNullOrBlank()) {
                    val directFile = File(path)
                    if (directFile.exists() && directFile.isFile && directFile.length() > 0) {
                        val name = msg.body.takeIf { it.isNotBlank() && !it.startsWith("{") } ?: directFile.name
                        return Triple(directFile, name, msg.mediaMime ?: "application/octet-stream")
                    }
                }
                val searchDirs = listOfNotNull(
                    File(context.filesDir, "sent_media"),
                    File(context.filesDir, "received"),
                    File(context.filesDir, "PulseShare"),
                    context.getExternalFilesDir(null)?.let { File(it, "PulseShare") }
                )
                val fallbackName = msg.body.takeIf { it.isNotBlank() && !it.startsWith("{") } ?: (path?.let { File(it).name } ?: "")
                if (fallbackName.isNotBlank()) {
                    for (dir in searchDirs) {
                        if (dir.exists()) {
                            val candidate = dir.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name.endsWith(fallbackName) && it.length() > 0 }
                            if (candidate != null) {
                                return Triple(candidate, candidate.name, msg.mediaMime ?: "application/octet-stream")
                            }
                        }
                    }
                }
                return null
            }
        }
    }

    suspend fun retryMediaDownload(messageId: String, peerId: String, mediaPath: String?) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val msg = db.messageDao().getById(messageId) ?: return@withContext
        val fileName = msg.body.takeIf { it.isNotBlank() } ?: File(mediaPath ?: "").name
        val searchDirs = listOfNotNull(
            File(context.filesDir, "received"),
            File(context.filesDir, "sent_media"),
            File(context.filesDir, "PulseShare"),
            context.getExternalFilesDir(null)?.let { File(it, "PulseShare") }
        )
        for (d in searchDirs) {
            if (d.exists() && d.isDirectory) {
                val found = d.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name.endsWith(fileName) && it.length() > 0 }
                if (found != null) {
                    db.messageDao().upsert(msg.copy(mediaPath = found.absolutePath, mediaSizeBytes = found.length()))
                    return@withContext
                }
            }
        }
    }

    suspend fun pairByManualCodeOrLink(input: String): Result<String> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        runCatching {
            when {
                trimmed.startsWith("{") -> {
                    val qr = JSONObject(trimmed)
                    val peerId = qr.getString("peerId")
                    val me = crypto.getOrCreateIdentity()
                    require(peerId != me.peerId) { "Cannot pair with your own device" }
                    val expiresAtMs = qr.optLong("expiresAtMs", 0L)
                    if (expiresAtMs > 0L && System.currentTimeMillis() > expiresAtMs) {
                        error("QR pairing code has expired. Generate a fresh QR on the other phone.")
                    }

                    val existing = db.contactDao().getById(peerId)
                    if (existing?.pairingStatus == PairingStatus.APPROVED.name) {
                        return@runCatching "Already friends with ${existing.displayName}."
                    }

                    val edPub = qr.getString("ed25519PublicKey")
                    val xPub = qr.getString("x25519PublicKey")
                    val username = qr.optString("username", peerId.take(10))
                    val displayName = qr.optString("displayName", username)

                    // Save friend directly as APPROVED upon QR code scan
                    saveDirectLocalPairing(peerId, username, displayName, edPub, xPub, PairingStatus.APPROVED)

                    val settings = settingsStore.current()
                    val helloPayload = JSONObject().apply {
                        put("type", "pairing_request_auto")
                        put("peerId", me.peerId)
                        put("username", settings.username.ifBlank { me.peerId.take(10) })
                        put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                        put("ed25519PublicKey", me.ed25519PublicKeyB64)
                        put("x25519PublicKey", me.x25519PublicKeyB64)
                    }

                    var sentLan = false
                    // 1. Try LAN/Hotspot endpoints directly if present in QR
                    val eps = qr.optJSONArray("lanEndpoints")
                    if (eps != null) {
                        for (i in 0 until eps.length()) {
                            val ep = eps.getString(i)
                            val host = ep.substringBefore(":")
                            val port = ep.substringAfter(":", "45889").toIntOrNull() ?: 45889
                            lanEngine.probeSingleHost(host, port)?.let { lp ->
                                lanEngine.registerDiscoveredPeer(lp)
                                if (lanEngine.sendFrameToLocalPeer(lp, helloPayload)) sentLan = true
                            }
                        }
                    }
                    if (!sentLan) {
                        lanEngine.discoveredPeers.value[peerId]?.let { lp ->
                            if (lanEngine.sendFrameToLocalPeer(lp, helloPayload)) sentLan = true
                        }
                    }

                    // 2. Also send via WAN TLS Relay (direct + retained inbox so offline/reconnecting peer never misses it)
                    val envelope = JSONObject()
                        .put("type", "pairing_request_auto")
                        .put("targetPeerId", peerId)
                        .put("timestamp", System.currentTimeMillis())
                        .put("payload", helloPayload)
                    val sentWanDirect = signaling.sendSignal("pairing_request_auto", targetPeerId = peerId, payload = helloPayload)
                    val sentWanRetained = signaling.wanRelay.publishRetainedRequest(peerId, envelope)

                    if (settings.signalingBaseUrl.isNotBlank()) {
                        apiClient.acceptPairing(
                            targetPeerId = peerId,
                            inviteToken = qr.optString("token").takeIf { it.isNotBlank() },
                            manualCode = qr.optString("code").takeIf { it.isNotBlank() }
                        )
                    }
                    connectionManager.evaluateAllRoutes()
                    val via = listOfNotNull(
                        if (sentLan) "LAN/Hotspot" else null,
                        if (sentWanDirect || sentWanRetained) "WAN" else null
                    ).joinToString(" + ").ifBlank { "offline queue" }
                    "Friend request sent to $displayName ($via)!"
                }

                trimmed.all { it.isDigit() } -> {
                    require(trimmed.length == 6) { "Pairing code must be a 6-digit number (e.g. 482915)." }
                    val me = crypto.getOrCreateIdentity()
                    val settings = settingsStore.current()

                    // 1. Try direct LAN / Mobile Hotspot discovery + code handshake
                    val localMatch = lanEngine.pairByCodeLocally(trimmed)
                    if (localMatch != null) {
                        val existing = db.contactDao().getById(localMatch.peerId)
                        if (existing?.pairingStatus == PairingStatus.APPROVED.name) {
                            return@runCatching "Already friends with ${existing.displayName}."
                        }
                        saveDirectLocalPairing(
                            peerId = localMatch.peerId,
                            username = localMatch.username,
                            displayName = localMatch.displayName,
                            edPub = localMatch.ed25519PublicKey,
                            xPub = localMatch.x25519PublicKey,
                            status = PairingStatus.PENDING_OUTBOUND
                        )
                        lanEngine.sendFrameToLocalPeer(
                            localMatch,
                            JSONObject().apply {
                                put("type", "pairing_request_auto")
                                put("peerId", me.peerId)
                                put("username", settings.username.ifBlank { me.peerId.take(10) })
                                put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                                put("x25519PublicKey", me.x25519PublicKeyB64)
                            }
                        )
                        connectionManager.evaluateAllRoutes()
                        return@runCatching "Friend request sent to ${localMatch.displayName}!"
                    }

                    // 2. Try WAN TLS Relay code topic handshake
                    if (signaling.wanRelay.connected.value) {
                        val deferred = kotlinx.coroutines.CompletableDeferred<Result<String>>()
                        pendingCodePairingDeferred = deferred
                        val reqPayload = JSONObject().apply {
                            put("type", "pair_by_code_request")
                            put("code", trimmed)
                            put("peerId", me.peerId)
                            put("username", settings.username.ifBlank { me.peerId.take(10) })
                            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                            put("ed25519PublicKey", me.ed25519PublicKeyB64)
                            put("x25519PublicKey", me.x25519PublicKeyB64)
                        }
                        signaling.wanRelay.publishToCode(trimmed, reqPayload)
                        val wanResult = kotlinx.coroutines.withTimeoutOrNull(6000L) { deferred.await() }
                        pendingCodePairingDeferred = null
                        if (wanResult != null) {
                            return@runCatching wanResult.getOrThrow()
                        }
                    }

                    // 3. Try Bluetooth RFCOMM direct & BT-to-WAN/LAN relay handshake (when offline / no internet)
                    if (btEngine.connectedPeers.value.isNotEmpty()) {
                        val deferred = kotlinx.coroutines.CompletableDeferred<Result<String>>()
                        pendingCodePairingDeferred = deferred
                        val btReq = JSONObject().apply {
                            put("type", "pair_by_code_request")
                            put("code", trimmed)
                            put("originPeerId", me.peerId)
                            put("relayHops", 0)
                            put("peerId", me.peerId)
                            put("username", settings.username.ifBlank { me.peerId.take(10) })
                            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                            put("ed25519PublicKey", me.ed25519PublicKeyB64)
                            put("x25519PublicKey", me.x25519PublicKeyB64)
                            buildAvatarThumbnailB64()?.let { put("avatarB64", it) }
                        }
                        btEngine.connectedPeers.value.keys.forEach { btPeerId ->
                            btEngine.sendFrameToPeer(btPeerId, btReq)
                        }
                        val btResult = kotlinx.coroutines.withTimeoutOrNull(6500L) { deferred.await() }
                        pendingCodePairingDeferred = null
                        if (btResult != null) {
                            return@runCatching btResult.getOrThrow()
                        }
                    }

                    error("Invalid or expired 6-digit code, or the other phone is unreachable on LAN/Hotspot/WAN/Bluetooth.")
                }

                trimmed.startsWith("pulseshare://pair") -> {
                    val uri = Uri.parse(trimmed)
                    val peerId = uri.getQueryParameter("peerId")
                    val token = uri.getQueryParameter("token")
                    val code = uri.getQueryParameter("code")
                    apiClient.acceptPairing(peerId, token, code).getOrThrow()
                    syncPairingsFromBackend()
                    broadcastProfileAvatarToContacts()
                    "Pairing invitation accepted!"
                }

                else -> {
                    val uname = trimmed.removePrefix("@").trim()
                    if (uname.length !in 3..32) {
                        error("Enter a valid 6-digit code, @username, or scan a PulseShare QR code.")
                    }
                    val me = crypto.getOrCreateIdentity()
                    val settings = settingsStore.current()
                    val avatarB64 = buildAvatarThumbnailB64()

                    // 1. Check nearby LAN peers by username/displayName
                    val localMatch = lanEngine.discoveredPeers.value.values.firstOrNull {
                        it.username.equals(uname, ignoreCase = true) ||
                            it.displayName.equals(uname, ignoreCase = true)
                    }
                    if (localMatch != null) {
                        saveDirectLocalPairing(
                            peerId = localMatch.peerId,
                            username = localMatch.username,
                            displayName = localMatch.displayName,
                            edPub = localMatch.ed25519PublicKey,
                            xPub = localMatch.x25519PublicKey,
                            status = PairingStatus.PENDING_OUTBOUND
                        )
                        lanEngine.sendFrameToLocalPeer(
                            localMatch,
                            JSONObject().apply {
                                put("type", "pairing_request_auto")
                                put("peerId", me.peerId)
                                put("username", settings.username.ifBlank { me.peerId.take(10) })
                                put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                                put("x25519PublicKey", me.x25519PublicKeyB64)
                                if (!avatarB64.isNullOrBlank()) put("avatarB64", avatarB64)
                            }
                        )
                        connectionManager.evaluateAllRoutes()
                        return@runCatching "Friend request sent to ${localMatch.displayName}!"
                    }

                    // 2. WAN TLS Relay username topic handshake
                    if (!signaling.wanRelay.connected.value) {
                        signaling.wanRelay.start()
                        kotlinx.coroutines.delay(1200)
                    }
                    if (signaling.wanRelay.connected.value) {
                        val deferred = kotlinx.coroutines.CompletableDeferred<Result<String>>()
                        pendingCodePairingDeferred = deferred
                        val topicCode = "user_${uname.lowercase()}"
                        val reqPayload = JSONObject().apply {
                            put("type", "pair_by_code_request")
                            put("code", topicCode)
                            put("peerId", me.peerId)
                            put("username", settings.username.ifBlank { me.peerId.take(10) })
                            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                            put("ed25519PublicKey", me.ed25519PublicKeyB64)
                            put("x25519PublicKey", me.x25519PublicKeyB64)
                            if (!avatarB64.isNullOrBlank()) put("avatarB64", avatarB64)
                        }
                        signaling.wanRelay.publishToCode(topicCode, reqPayload)
                        val wanResult = kotlinx.coroutines.withTimeoutOrNull(6500L) { deferred.await() }
                        pendingCodePairingDeferred = null
                        if (wanResult != null) {
                            return@runCatching wanResult.getOrThrow()
                        }
                    }
                    error("User @$uname is currently offline or unreachable.")
                }
            }
        }
    }

    suspend fun pairWithNearbyLocalPeer(peer: DiscoveredLocalPeer): Result<String> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        runCatching {
            val me = crypto.getOrCreateIdentity()
            val settings = settingsStore.current()
            saveDirectLocalPairing(
                peerId = peer.peerId,
                username = peer.username,
                displayName = peer.displayName,
                edPub = peer.ed25519PublicKey,
                xPub = peer.x25519PublicKey,
                status = PairingStatus.PENDING_OUTBOUND
            )
            lanEngine.sendFrameToLocalPeer(
                peer,
                JSONObject().apply {
                    put("type", "pairing_request_auto")
                    put("peerId", me.peerId)
                    put("username", settings.username.ifBlank { me.peerId.take(10) })
                    put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                    put("ed25519PublicKey", me.ed25519PublicKeyB64)
                    put("x25519PublicKey", me.x25519PublicKeyB64)
                }
            )
            connectionManager.evaluateAllRoutes()
            "Friend request sent to ${peer.displayName}"
        }
    }

    private suspend fun saveDirectLocalPairing(
        peerId: String,
        username: String,
        displayName: String,
        edPub: String,
        xPub: String,
        status: PairingStatus
    ) {
        val me = crypto.getOrCreateIdentity()
        val fp = CryptoManager.computePairFingerprint(me.peerId, me.ed25519PublicKeyB64, peerId, edPub)
        val allContacts = db.contactDao().getAllOnce()
        val existingSameUser = allContacts.firstOrNull {
            it.username.equals(username, ignoreCase = true) && it.pairingStatus == PairingStatus.APPROVED.name
        }
        val effectiveStatus = if (existingSameUser != null) PairingStatus.APPROVED else status

        db.contactDao().upsert(
            ContactEntity(
                peerId = peerId,
                username = username,
                displayName = displayName,
                ed25519PublicKey = edPub,
                x25519PublicKey = xPub,
                pairingStatus = effectiveStatus.name,
                verifiedFingerprint = fp,
                connectionType = ConnectionType.LAN.name,
                activeRouteDetail = "Local peer verified",
                latencyMs = null,
                qualityScore = 95,
                lanEndpointsJson = "[]",
                lastSeenMs = System.currentTimeMillis(),
                lastTransitionMessage = null,
                lastTransitionAtMs = null,
                isPinned = false,
                isArchived = false,
                isMuted = false
            )
        )
        if (effectiveStatus == PairingStatus.APPROVED) {
            receivedFileManager.getFriendStorageDir(displayName)
        }
    }

    suspend fun approvePeer(peerId: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val settings = settingsStore.current()
        if (settings.signalingBaseUrl.isNotBlank()) {
            apiClient.approvePairing(peerId)
        }
        signaling.wanRelay.clearRetainedRequestFrom(peerId)
        db.contactDao().getById(peerId)?.let {
            db.contactDao().upsert(it.copy(pairingStatus = PairingStatus.APPROVED.name))
        }
        val me = crypto.getOrCreateIdentity()
        val approvePayload = JSONObject().apply {
            put("type", "pairing_approved_auto")
            put("peerId", me.peerId)
            put("username", settings.username.ifBlank { me.peerId.take(10) })
            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
            put("ed25519PublicKey", me.ed25519PublicKeyB64)
            put("x25519PublicKey", me.x25519PublicKeyB64)
        }
        lanEngine.discoveredPeers.value[peerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(lp, approvePayload)
        }
        signaling.sendSignal("pairing_approved_auto", targetPeerId = peerId, payload = approvePayload)
        signaling.wanRelay.publishRetainedRequest(
            peerId,
            JSONObject()
                .put("type", "pairing_approved_auto")
                .put("targetPeerId", peerId)
                .put("timestamp", System.currentTimeMillis())
                .put("payload", approvePayload)
        )
        connectionManager.evaluateAllRoutes()
    }

    suspend fun rejectPeer(peerId: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        signaling.wanRelay.clearRetainedRequestFrom(peerId)
        db.contactDao().deleteById(peerId)
        lanEngine.discoveredPeers.value[peerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(lp, JSONObject().put("type", "pairing_rejected"))
        }
        signaling.sendSignal("pairing_rejected", targetPeerId = peerId)
    }

    suspend fun revokePeer(peerId: String) {
        apiClient.revokePairing(peerId)
        db.contactDao().getById(peerId)?.let {
            db.contactDao().upsert(it.copy(pairingStatus = PairingStatus.REVOKED.name, connectionType = ConnectionType.OFFLINE.name))
        }
        val me = crypto.getOrCreateIdentity()
        val payload = JSONObject().put("type", "pairing_revoked_direct").put("peerId", me.peerId)
        lanEngine.discoveredPeers.value[peerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(lp, payload)
        }
        signaling.sendSignal("pairing_revoked_direct", targetPeerId = peerId, payload = payload)
        signaling.wanRelay.publishRetainedRequest(
            peerId,
            JSONObject().put("type", "pairing_revoked_direct").put("targetPeerId", peerId)
                .put("timestamp", System.currentTimeMillis()).put("payload", payload)
        )
    }

    suspend fun sendFriendRequestToNearbyPeer(peerId: String, displayName: String, username: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val existing = db.contactDao().getById(peerId)
        if (existing?.pairingStatus == PairingStatus.APPROVED.name) return@withContext
        val lp = lanEngine.discoveredPeers.value[peerId]
        val epJson = if (lp != null) "[\"${lp.host}:${lp.tcpPort}\"]" else (existing?.lanEndpointsJson ?: "[]")
        val now = System.currentTimeMillis()
        val entity = existing?.copy(
            displayName = displayName.ifBlank { existing.displayName },
            username = username.ifBlank { existing.username },
            pairingStatus = PairingStatus.PENDING_OUTBOUND.name,
            lanEndpointsJson = epJson,
            lastSeenMs = now
        ) ?: ContactEntity(
            peerId = peerId,
            username = username.ifBlank { peerId.take(10) },
            displayName = displayName.ifBlank { peerId.take(10) },
            ed25519PublicKey = "",
            x25519PublicKey = "",
            pairingStatus = PairingStatus.PENDING_OUTBOUND.name,
            verifiedFingerprint = "PENDING",
            connectionType = if (lp != null) (if (lp.isHotspotSubnet) ConnectionType.HOTSPOT.name else ConnectionType.LAN.name) else ConnectionType.WAN.name,
            activeRouteDetail = if (lp != null) "Local (${lp.host})" else "Friend Request Sent",
            latencyMs = lp?.rttMs,
            qualityScore = 90,
            lanEndpointsJson = epJson,
            lastSeenMs = now,
            lastTransitionMessage = "Friend Request Sent",
            lastTransitionAtMs = now,
            isPinned = false,
            isArchived = false,
            isMuted = false
        )
        db.contactDao().upsert(entity)
        val me = crypto.getOrCreateIdentity()
        val settings = settingsStore.current()
        val reqPayload = JSONObject().apply {
            put("type", "pairing_request_auto")
            put("peerId", me.peerId)
            put("username", settings.username.ifBlank { me.peerId.take(10) })
            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
            put("ed25519PublicKey", me.ed25519PublicKeyB64)
            put("x25519PublicKey", me.x25519PublicKeyB64)
        }
        lp?.let { lanEngine.sendFrameToLocalPeer(it, reqPayload) }
        if (btEngine.connectedPeers.value.containsKey(peerId)) {
            btEngine.sendFrameToPeer(peerId, reqPayload)
        }
        if (peerId.startsWith("web_")) {
            val hs = attachedHotspotServer
            val wc = hs?.activeWebClients?.value?.firstOrNull {
                webPeerIdForIp(it.ip) == peerId || it.clientId == peerId
            }
            if (wc != null) {
                hs.queuePhoneFriendRequest(wc.ip, settings.displayName.ifBlank { "PulseShare Phone" })
            }
        }
        signaling.sendSignal("pairing_request_auto", targetPeerId = peerId, payload = reqPayload)
        signaling.wanRelay.publishRetainedRequest(
            peerId,
            JSONObject().put("type", "pairing_request_auto").put("targetPeerId", peerId)
                .put("timestamp", now).put("payload", reqPayload)
        )
    }

    suspend fun blockPeer(peerId: String) {
        apiClient.blockPairing(peerId)
        db.contactDao().getById(peerId)?.let {
            db.contactDao().upsert(it.copy(pairingStatus = PairingStatus.BLOCKED.name, connectionType = ConnectionType.OFFLINE.name))
        }
    }

    suspend fun toggleContactPin(peerId: String) {
        db.contactDao().getById(peerId)?.let { db.contactDao().upsert(it.copy(isPinned = !it.isPinned)) }
    }

    suspend fun toggleContactMute(peerId: String) {
        db.contactDao().getById(peerId)?.let { db.contactDao().upsert(it.copy(isMuted = !it.isMuted)) }
    }

    suspend fun toggleContactArchive(peerId: String) {
        db.contactDao().getById(peerId)?.let { db.contactDao().upsert(it.copy(isArchived = !it.isArchived)) }
    }

    fun buildLocalQrPairingPayload(): String {
        val id = crypto.getOrCreateIdentity()
        val (code, expiresAt) = generateSixDigitPairingCode()
        val eps = JSONArray(lanEngine.getLocalEndpoints())
        return JSONObject().apply {
            put("v", 2)
            put("peerId", id.peerId)
            put("ed25519PublicKey", id.ed25519PublicKeyB64)
            put("x25519PublicKey", id.x25519PublicKeyB64)
            put("code", code)
            put("lanEndpoints", eps)
            put("expiresAtMs", expiresAt)
            put("createdAtMs", System.currentTimeMillis())
        }.toString()
    }

    fun conversationIdForPeer(peerId: String): String {
        val me = crypto.getOrCreateIdentity().peerId
        return if (me < peerId) "dm:$me:$peerId" else "dm:$peerId:$me"
    }

    suspend fun markConversationAsRead(targetId: String, isGroup: Boolean) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val convId = if (isGroup) targetId else conversationIdForPeer(targetId)
        val unreadIds = db.messageDao().getUnreadIncomingIds(convId)
        if (unreadIds.isEmpty()) return@withContext
        db.messageDao().markIncomingAsRead(convId)

        if (!isGroup) {
            val jsonIds = org.json.JSONArray(unreadIds)
            for (msgId in unreadIds) {
                val receiptPayload = JSONObject().apply {
                    put("type", "receipt")
                    put("messageId", msgId)
                    put("messageIds", jsonIds)
                    put("status", "READ")
                    put("conversationId", convId)
                }
                webRtcEngine.sendDataChannelBytes(receiptPayload.toString().toByteArray(Charsets.UTF_8))
                lanEngine.discoveredPeers.value[targetId]?.let { lp ->
                    lanEngine.sendFrameToLocalPeer(lp, receiptPayload)
                }
                if (btEngine.connectedPeers.value.containsKey(targetId)) {
                    btEngine.sendFrameToPeer(targetId, receiptPayload)
                }
                signaling.sendSignal("receipt", targetPeerId = targetId, payload = receiptPayload)
            }
            if (settingsStore.current().signalingBaseUrl.isNotBlank()) {
                apiClient.ackMessages(unreadIds, "READ")
            }
        }
    }

    suspend fun sendDirectMessage(
        peerId: String,
        body: String,
        msgType: MessageType = MessageType.TEXT,
        replyToId: String? = null,
        replyPreview: String? = null
    ) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val contact = db.contactDao().getById(peerId) ?: return@withContext
        if (contact.pairingStatus != PairingStatus.APPROVED.name) return@withContext
        val me = crypto.getOrCreateIdentity()
        val convId = conversationIdForPeer(peerId)
        val messageId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        db.messageDao().upsert(
            MessageEntity(
                messageId = messageId,
                conversationId = convId,
                senderPeerId = me.peerId,
                senderName = "You",
                msgType = msgType.name,
                body = body,
                mediaPath = null,
                mediaMime = null,
                mediaSizeBytes = 0,
                replyToId = replyToId,
                replyPreview = replyPreview,
                reactionsJson = "{}",
                status = if (peerId.startsWith("web_")) MessageStatus.DELIVERED.name else MessageStatus.SENDING.name,
                isIncoming = false,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = now
            )
        )

        if (peerId.startsWith("web_")) {
            attachedHotspotServer?.pushSseEvent("chat", """{"peerId":"$peerId","messageId":"$messageId"}""")
            return@withContext
        }

        val sent = attemptDeliverDirectMessage(contact, messageId, convId, msgType, body, replyToId)
        if (!sent) {
            db.messageDao().updateStatus(messageId, MessageStatus.QUEUED.name)
            db.offlineOutboxDao().enqueue(
                OfflineOutboxEntity(
                    messageId = messageId,
                    conversationId = convId,
                    recipientPeerId = peerId,
                    groupId = null,
                    msgType = msgType.name,
                    plaintextBody = body,
                    replyToId = replyToId,
                    retryCount = 0,
                    createdAtMs = now
                )
            )
        } else {
            // Marks SENT (pushed to transport); becomes DELIVERED only when receiver sends ACK receipt!
            db.messageDao().updateStatus(messageId, MessageStatus.SENT.name)
        }
    }

    private suspend fun attemptDeliverDirectMessage(
        contact: ContactEntity,
        messageId: String,
        convId: String,
        msgType: MessageType,
        plaintext: String,
        replyToId: String?
    ): Boolean {
        if (contact.peerId.startsWith("web_")) {
            db.messageDao().updateStatus(messageId, MessageStatus.DELIVERED.name)
            return true
        }
        val settings = settingsStore.current()
        val mode = settings.selectedNetworkMode
        val enc = crypto.encryptForPeer(plaintext, contact.x25519PublicKey)
        val envelope = JSONObject().apply {
            put("type", "chat_envelope")
            put("messageId", messageId)
            put("conversationId", convId)
            put("targetPeerId", contact.peerId)
            put("msgType", msgType.name)
            put("ciphertextB64", enc.ciphertextB64)
            put("nonceB64", enc.nonceB64)
            replyToId?.let { put("replyToId", it) }
        }

        // 1. Direct known LAN / Hotspot TCP (instant 0ms lookup)
        if (mode != NetworkMode.WAN && mode != NetworkMode.BLUETOOTH) {
            val knownLocal = lanEngine.discoveredPeers.value[contact.peerId]
            if (knownLocal != null) {
                val allowLocal = when (mode) {
                    NetworkMode.LAN -> !knownLocal.isHotspotSubnet
                    NetworkMode.HOTSPOT -> knownLocal.isHotspotSubnet || lanEngine.isHotspotInterfaceActive()
                    NetworkMode.AUTO -> true
                    else -> false
                }
                if (allowLocal && lanEngine.sendFrameToLocalPeer(knownLocal, envelope)) {
                    return true
                }
            }
            if (mode == NetworkMode.LAN || mode == NetworkMode.HOTSPOT) {
                val probed = findOrProbeLocalPeer(contact.peerId)
                if (probed != null && lanEngine.sendFrameToLocalPeer(probed, envelope)) return true
                val eps = connectionManager.getPeerEndpoints(contact.peerId)
                for (ep in eps) {
                    val host = ep.substringBefore(":")
                    val port = ep.substringAfter(":", "${com.sharyar.pulseshare.network.LanTransportEngine.DEFAULT_TCP_PORT}")
                        .toIntOrNull() ?: com.sharyar.pulseshare.network.LanTransportEngine.DEFAULT_TCP_PORT
                    if (lanEngine.sendFrameToHost(host, port, envelope)) return true
                }
                return false
            }
        }

        if (mode == NetworkMode.BLUETOOTH) {
            if (btEngine.sendFrameToPeer(contact.peerId, envelope)) return true
            return false
        }

        // 2. WebRTC DataChannel (instant if open)
        if (webRtcEngine.sendDataChannelBytesTo(contact.peerId, envelope.toString().toByteArray(Charsets.UTF_8))) {
            return true
        }

        // 3. AUTO mode: Race LAN endpoint probe vs WAN signaling in parallel; return as soon as either succeeds
        if (mode == NetworkMode.AUTO) {
            val raceDelivered = coroutineScope {
                val winner = kotlinx.coroutines.CompletableDeferred<Boolean>()
                val lanDeferred = async {
                    val ok = runCatching {
                        val probed = findOrProbeLocalPeer(contact.peerId)
                        if (probed != null && lanEngine.sendFrameToLocalPeer(probed, envelope)) return@runCatching true
                        val eps = connectionManager.getPeerEndpoints(contact.peerId)
                        for (ep in eps) {
                            val host = ep.substringBefore(":")
                            val port = ep.substringAfter(":", "${com.sharyar.pulseshare.network.LanTransportEngine.DEFAULT_TCP_PORT}")
                                .toIntOrNull() ?: com.sharyar.pulseshare.network.LanTransportEngine.DEFAULT_TCP_PORT
                            if (lanEngine.sendFrameToHost(host, port, envelope)) return@runCatching true
                        }
                        false
                    }.getOrDefault(false)
                    if (ok) winner.complete(true)
                    ok
                }
                val wanDeferred = async {
                    val ok = runCatching {
                        if (settings.signalingBaseUrl.isNotBlank()) {
                            val res = apiClient.sendMessageEnvelope(
                                messageId = messageId,
                                conversationId = convId,
                                recipientPeerId = contact.peerId,
                                groupId = null,
                                msgType = msgType.name,
                                ciphertextB64 = enc.ciphertextB64,
                                nonceB64 = enc.nonceB64,
                                replyToId = replyToId
                            )
                            if (res.isSuccess) return@runCatching true
                        }
                        signaling.sendSignal(
                            type = "chat_envelope",
                            targetPeerId = contact.peerId,
                            payload = envelope
                        )
                    }.getOrDefault(false)
                    if (ok) winner.complete(true)
                    ok
                }
                launch {
                    val w = wanDeferred.await()
                    val l = lanDeferred.await()
                    winner.complete(w || l)
                }
                winner.await()
            }
            if (raceDelivered) return true
        } else {
            // WAN-only mode
            if (settings.signalingBaseUrl.isNotBlank()) {
                val res = apiClient.sendMessageEnvelope(
                    messageId = messageId,
                    conversationId = convId,
                    recipientPeerId = contact.peerId,
                    groupId = null,
                    msgType = msgType.name,
                    ciphertextB64 = enc.ciphertextB64,
                    nonceB64 = enc.nonceB64,
                    replyToId = replyToId
                )
                if (res.isSuccess) return true
            }
            val wanOk = signaling.sendSignal(
                type = "chat_envelope",
                targetPeerId = contact.peerId,
                payload = envelope
            )
            if (wanOk) return true
        }

        // 5. Bluetooth RFCOMM fallback when offline / no WAN / no LAN
        if (btEngine.connectedPeers.value.containsKey(contact.peerId) &&
            btEngine.sendFrameToPeer(contact.peerId, envelope)
        ) {
            return true
        }
        if (btEngine.sendFrameToPeer(contact.peerId, envelope)) return true

        // 6. Mesh Relay: If destination peer is unreachable directly, relay through any active LAN or Bluetooth neighbor
        val hopPayload = JSONObject(envelope.toString()).apply {
            put("targetPeerId", contact.peerId)
            put("isRelayedHop", true)
            put("relayHops", 1)
        }
        val lanNeighbor = lanEngine.discoveredPeers.value.values.firstOrNull { it.peerId != contact.peerId }
        if (lanNeighbor != null && lanEngine.sendFrameToLocalPeer(lanNeighbor, hopPayload)) {
            return true
        }
        val btNeighbor = btEngine.connectedPeers.value.keys.firstOrNull { it != contact.peerId }
        if (btNeighbor != null && btEngine.sendFrameToPeer(btNeighbor, hopPayload)) {
            return true
        }
        return false
    }

    private suspend fun sendGroupPayloadToMember(memberId: String, type: String, payload: JSONObject) {
        val localPeer = lanEngine.discoveredPeers.value[memberId]
        if (localPeer != null) {
            runCatching { lanEngine.sendFrameToLocalPeer(localPeer, payload) }
        } else {
            val eps = connectionManager.getPeerEndpoints(memberId)
            for (ep in eps) {
                val host = ep.substringBefore(":")
                val port = ep.substringAfter(":", "${LanTransportEngine.DEFAULT_TCP_PORT}").toIntOrNull()
                    ?: LanTransportEngine.DEFAULT_TCP_PORT
                if (runCatching { lanEngine.sendFrameToHost(host, port, payload) }.getOrDefault(false)) break
            }
        }
        if (btEngine.connectedPeers.value.containsKey(memberId)) {
            runCatching { btEngine.sendFrameToPeer(memberId, payload) }
        }
        runCatching { signaling.sendSignal(type, targetPeerId = memberId, payload = payload) }
        runCatching {
            signaling.wanRelay.publishRetainedRequest(
                memberId,
                JSONObject().put("type", type).put("targetPeerId", memberId)
                    .put("timestamp", System.currentTimeMillis()).put("payload", payload)
            )
        }
    }

    suspend fun createGroup(name: String, description: String, memberIds: List<String>): Result<String> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val res = apiClient.createGroup(name, description, memberIds).getOrNull()
                val groupId = res?.optString("groupId") ?: "GRP-${UUID.randomUUID().toString().take(8).uppercase()}"
                val me = crypto.getOrCreateIdentity().peerId
                val allMembers = (listOf(me) + memberIds).distinct()
                db.groupDao().upsert(
                    GroupEntity(
                        groupId = groupId,
                        name = name,
                        description = description,
                        creatorPeerId = me,
                        myRole = "OWNER",
                        memberPeerIdsJson = JSONArray(allMembers).toString(),
                        isMuted = false,
                        isPinned = false,
                        isArchived = false,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                val syncPayload = JSONObject().apply {
                    put("type", "group_sync")
                    put("groupId", groupId)
                    put("name", name)
                    put("description", description)
                    put("creatorPeerId", me)
                    put("members", JSONArray(allMembers))
                    put("timestampMs", System.currentTimeMillis())
                }
                for (memberId in allMembers) {
                    if (memberId == me) continue
                    sendGroupPayloadToMember(memberId, "group_sync", syncPayload)
                }
                groupId
            }
        }

    private suspend fun ingestGroupSync(p: JSONObject) {
        val groupId = p.optString("groupId").takeIf { it.isNotBlank() } ?: return
        val me = crypto.getOrCreateIdentity().peerId
        val creator = p.optString("creatorPeerId")
        val name = p.optString("name", "Group")
        val desc = p.optString("description", "")
        val membersArr = p.optJSONArray("members") ?: JSONArray()
        val existing = db.groupDao().getById(groupId)
        db.groupDao().upsert(
            GroupEntity(
                groupId = groupId,
                name = name,
                description = desc,
                creatorPeerId = creator,
                myRole = if (creator == me) "OWNER" else (existing?.myRole ?: "MEMBER"),
                memberPeerIdsJson = membersArr.toString(),
                isMuted = existing?.isMuted ?: false,
                isPinned = existing?.isPinned ?: false,
                isArchived = existing?.isArchived ?: false,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        if (existing == null) {
            NotificationHelper.postAlert(
                context,
                NotificationHelper.CHANNEL_MESSAGES,
                groupId.hashCode(),
                "New Group: $name",
                "You were added to group \"$name\".",
                playBell = true
            )
        }
    }

    private suspend fun ingestGroupMessage(fromPeerId: String, p: JSONObject) {
        val groupId = p.optString("groupId").takeIf { it.isNotBlank() } ?: return
        val messageId = p.optString("messageId").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val me = crypto.getOrCreateIdentity().peerId
        val senderPeerId = p.optString("senderPeerId", fromPeerId)
        if (senderPeerId == me) return
        if (db.groupDao().getById(groupId) == null) {
            ingestGroupSync(
                JSONObject().apply {
                    put("groupId", groupId)
                    put("name", p.optString("groupName", "Group"))
                    put("description", p.optString("groupDescription", ""))
                    put("creatorPeerId", p.optString("creatorPeerId", senderPeerId))
                    put("members", p.optJSONArray("members") ?: JSONArray(listOf(me, senderPeerId)))
                }
            )
        }
        val senderContact = db.contactDao().getById(senderPeerId)
        val senderName = senderContact?.displayName?.takeIf { it.isNotBlank() }
            ?: p.optString("senderName").takeIf { it.isNotBlank() && it != "You" }
            ?: senderPeerId.take(8)
        val senderKey = senderContact?.x25519PublicKey?.takeIf { it.length > 20 }
            ?: p.optString("senderX25519PublicKey")
        val body = if (p.optBoolean("e2ee", false)) {
            val wrapped = p.optJSONObject("wrappedKeys")?.optJSONObject(me)
            val cipherB64 = p.optString("ciphertextB64")
            val nonceB64 = p.optString("nonceB64")
            if (wrapped != null && senderKey.length > 20 && cipherB64.isNotBlank() && nonceB64.isNotBlank()) {
                runCatching {
                    val keyB64 = crypto.decryptFromPeer(
                        wrapped.getString("ciphertextB64"),
                        wrapped.getString("nonceB64"),
                        senderKey
                    )
                    val msgKey = Base64.decode(keyB64, Base64.NO_WRAP)
                    String(crypto.decryptBytesAesGcm(cipherB64, nonceB64, msgKey), Charsets.UTF_8)
                }.getOrElse { p.optString("body", "[Encrypted group message]") }
            } else {
                p.optString("body")
            }
        } else {
            p.optString("body")
        }
        val msgType = p.optString("msgType", MessageType.TEXT.name)
        val ts = p.optLong("timestampMs", System.currentTimeMillis())
        db.messageDao().upsert(
            MessageEntity(
                messageId = messageId,
                conversationId = groupId,
                senderPeerId = senderPeerId,
                senderName = senderName,
                msgType = msgType,
                body = body,
                mediaPath = null,
                mediaMime = null,
                mediaSizeBytes = 0L,
                replyToId = null,
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.DELIVERED.name,
                isIncoming = true,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = ts
            )
        )
        val grpName = p.optString("groupName", "Group")
        _incomingMessagePopup.emit(Triple(groupId, "$senderName ($grpName)", body))
        NotificationHelper.postAlert(
            context,
            NotificationHelper.CHANNEL_MESSAGES,
            groupId.hashCode(),
            "$senderName in $grpName",
            body,
            playBell = true
        )
    }

    suspend fun syncGroupsFromBackend() {
        val arr = apiClient.fetchGroups().getOrNull() ?: return
        for (i in 0 until arr.length()) {
            runCatching {
                val g = arr.getJSONObject(i)
                val groupId = g.optString("group_id").takeIf { it.isNotBlank() } ?: return@runCatching
                val membersArr = g.optJSONArray("members") ?: JSONArray()
                val memberIds = (0 until membersArr.length()).mapNotNull {
                    membersArr.optJSONObject(it)?.optString("peer_id")?.takeIf { id -> id.isNotBlank() }
                }
                db.groupDao().upsert(
                    GroupEntity(
                        groupId = groupId,
                        name = g.optString("name", "Group"),
                        description = g.optString("description", ""),
                        creatorPeerId = g.optString("creator_peer_id", ""),
                        myRole = g.optString("role", "MEMBER"),
                        memberPeerIdsJson = JSONArray(memberIds).toString(),
                        isMuted = g.optBoolean("muted", false),
                        isPinned = false,
                        isArchived = false,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    suspend fun sendGroupMessage(groupId: String, body: String, msgType: MessageType = MessageType.TEXT) =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val grp = db.groupDao().getById(groupId) ?: return@withContext
        val me = crypto.getOrCreateIdentity().peerId
        val messageId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        db.messageDao().upsert(
            MessageEntity(
                messageId = messageId,
                conversationId = groupId,
                senderPeerId = me,
                senderName = "You",
                msgType = msgType.name,
                body = body,
                mediaPath = null,
                mediaMime = null,
                mediaSizeBytes = 0,
                replyToId = null,
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.SENT.name,
                isIncoming = false,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = now
            )
        )

        // Encode group envelope per member or signed payload for group routing
        val b64Body = Base64.encodeToString(body.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        apiClient.sendMessageEnvelope(
            messageId = messageId,
            conversationId = groupId,
            recipientPeerId = null,
            groupId = grp.groupId,
            msgType = msgType.name,
            ciphertextB64 = b64Body,
            nonceB64 = "GROUP_V1"
        )

        val settings = settingsStore.current()
        val myDisplayName = settings.displayName.ifBlank { settings.username.ifBlank { me.take(8) } }
        val members = runCatching {
            val arr = JSONArray(grp.memberPeerIdsJson)
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())

        // Per-member Group E2EE: random 32-byte symmetric key per message, wrapped via X25519 for each member
        val msgKey = ByteArray(32).apply { java.security.SecureRandom().nextBytes(this) }
        val msgKeyB64 = Base64.encodeToString(msgKey, Base64.NO_WRAP)
        val encBody = crypto.encryptBytesAesGcm(body.toByteArray(Charsets.UTF_8), msgKey)
        val wrappedKeys = JSONObject()
        for (memberId in members) {
            if (memberId == me) continue
            val mc = db.contactDao().getById(memberId)
            if (mc != null && mc.x25519PublicKey.length > 20) {
                runCatching {
                    val wrapped = crypto.encryptForPeer(msgKeyB64, mc.x25519PublicKey)
                    wrappedKeys.put(
                        memberId,
                        JSONObject().put("ciphertextB64", wrapped.ciphertextB64).put("nonceB64", wrapped.nonceB64)
                    )
                }
            }
        }

        val grpMsgPayload = JSONObject().apply {
            put("type", "group_message")
            put("groupId", grp.groupId)
            put("groupName", grp.name)
            put("groupDescription", grp.description)
            put("creatorPeerId", grp.creatorPeerId)
            put("members", JSONArray(members))
            put("messageId", messageId)
            put("senderPeerId", me)
            put("senderName", myDisplayName)
            put("senderX25519PublicKey", crypto.getOrCreateIdentity().x25519PublicKeyB64)
            put("msgType", msgType.name)
            if (wrappedKeys.length() > 0) {
                put("e2ee", true)
                put("ciphertextB64", encBody.ciphertextB64)
                put("nonceB64", encBody.nonceB64)
                put("wrappedKeys", wrappedKeys)
            } else {
                put("body", body)
            }
            put("timestampMs", now)
        }
        for (memberId in members) {
            if (memberId == me) continue
            sendGroupPayloadToMember(memberId, "group_message", grpMsgPayload)
        }
        Unit
    }

    suspend fun updateGroupSettings(
        groupId: String,
        newName: String,
        newDescription: String,
        memberPeerIds: List<String>
    ) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val grp = db.groupDao().getById(groupId) ?: return@withContext
        val me = crypto.getOrCreateIdentity().peerId
        val finalMembers = (memberPeerIds + me).distinct()
        val updated = grp.copy(
            name = newName.trim().ifBlank { grp.name },
            description = newDescription.trim(),
            memberPeerIdsJson = JSONArray(finalMembers).toString(),
            updatedAtMs = System.currentTimeMillis()
        )
        db.groupDao().upsert(updated)
        val syncPayload = JSONObject().apply {
            put("type", "group_sync")
            put("groupId", updated.groupId)
            put("name", updated.name)
            put("description", updated.description)
            put("creatorPeerId", updated.creatorPeerId)
            put("members", JSONArray(finalMembers))
        }
        for (memberId in finalMembers) {
            if (memberId != me) sendGroupPayloadToMember(memberId, "group_sync", syncPayload)
        }
    }

    suspend fun toggleGroupPin(groupId: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        db.groupDao().getById(groupId)?.let { db.groupDao().upsert(it.copy(isPinned = !it.isPinned)) }
    }

    suspend fun toggleGroupMute(groupId: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        db.groupDao().getById(groupId)?.let { db.groupDao().upsert(it.copy(isMuted = !it.isMuted)) }
    }

    suspend fun leaveGroup(groupId: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val grp = db.groupDao().getById(groupId) ?: return@withContext
        val me = crypto.getOrCreateIdentity().peerId
        val remaining = runCatching {
            val arr = JSONArray(grp.memberPeerIdsJson)
            (0 until arr.length()).map { arr.getString(it) }.filter { it != me }
        }.getOrDefault(emptyList())
        val syncPayload = JSONObject().apply {
            put("type", "group_sync")
            put("groupId", grp.groupId)
            put("name", grp.name)
            put("description", grp.description)
            put("creatorPeerId", grp.creatorPeerId)
            put("members", JSONArray(remaining))
        }
        for (memberId in remaining) {
            sendGroupPayloadToMember(memberId, "group_sync", syncPayload)
        }
        db.groupDao().deleteById(groupId)
    }

    suspend fun sendGroupFile(groupId: String, fileUri: Uri) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val (fileName, mimeType) = resolveFileNameAndMime(fileUri)
        val stagedFile = File(sentMediaDir(), "${System.currentTimeMillis()}_$fileName")
        val copied = runCatching {
            context.contentResolver.openInputStream(fileUri)?.use { inp ->
                FileOutputStream(stagedFile).use { out -> inp.copyTo(out) }
                true
            } ?: false
        }.getOrDefault(false)
        if (!copied) return@withContext
        sendGroupFile(groupId, stagedFile, mimeType)
    }

    suspend fun sendGroupFile(groupId: String, file: File, mime: String = "application/octet-stream") {
        val grp = db.groupDao().getById(groupId) ?: return
        val me = crypto.getOrCreateIdentity().peerId
        val messageId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val mType = when {
            mime.startsWith("image/") -> MessageType.IMAGE
            mime.startsWith("video/") -> MessageType.VIDEO
            mime.startsWith("audio/") -> MessageType.VOICE
            else -> MessageType.DOCUMENT
        }

        db.messageDao().upsert(
            MessageEntity(
                messageId = messageId,
                conversationId = groupId,
                senderPeerId = me,
                senderName = "You",
                msgType = mType.name,
                body = file.name,
                mediaPath = file.absolutePath,
                mediaMime = mime,
                mediaSizeBytes = file.length(),
                replyToId = null,
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.SENT.name,
                isIncoming = false,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = now
            )
        )

        val members = runCatching {
            val arr = JSONArray(grp.memberPeerIdsJson)
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())

        val myDisplayName = settingsStore.current().displayName.ifBlank { "PulseShare User" }
        val fileUri = Uri.fromFile(file)
        for (m in members) {
            if (m != me) {
                runCatching {
                    val notice = JSONObject().apply {
                        put("type", "group_file_notice")
                        put("groupId", grp.groupId)
                        put("groupName", grp.name)
                        put("senderPeerId", me)
                        put("senderName", myDisplayName)
                        put("fileName", file.name)
                        put("mimeType", mime)
                    }
                    sendGroupPayloadToMember(m, "group_file_notice", notice)
                    sendMultipleFilesToPeer(m, listOf(fileUri), groupId = grp.groupId)
                }
            }
        }
    }

    suspend fun deleteConversation(targetId: String, isGroup: Boolean = false) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val convId = if (isGroup) targetId else conversationIdForPeer(targetId)
        val msgs = db.messageDao().getAllForConversationOnce(convId)
        for (m in msgs) {
            m.mediaPath?.let { p -> runCatching { java.io.File(p).delete() } }
            runCatching { db.offlineOutboxDao().remove(m.messageId) }
        }
        db.messageDao().deleteConversation(convId)
    }

    suspend fun editMessage(messageId: String, peerId: String?, newBody: String) {
        db.messageDao().editMessage(messageId, newBody)
        if (peerId != null) {
            signaling.sendSignal(
                "message_edit",
                targetPeerId = peerId,
                payload = JSONObject().put("messageId", messageId).put("newBody", newBody)
            )
        }
    }

    suspend fun deleteMessageForMe(messageId: String) {
        val msg = db.messageDao().getById(messageId)
        msg?.mediaPath?.let { p -> runCatching { java.io.File(p).delete() } }
        db.messageDao().deleteById(messageId)
    }

    suspend fun deleteMessageForEveryone(messageId: String, peerId: String?) {
        val msg = db.messageDao().getById(messageId)
        msg?.mediaPath?.let { p -> runCatching { java.io.File(p).delete() } }
        db.messageDao().softDelete(messageId)
        val deletePayload = JSONObject().apply {
            put("type", "message_delete")
            put("messageId", messageId)
            put("timestamp", System.currentTimeMillis())
        }
        val targets = if (peerId != null) {
            listOf(peerId)
        } else if (msg != null) {
            val gId = msg.conversationId.removePrefix("group:")
            val grp = db.groupDao().getById(gId) ?: db.groupDao().getById(msg.conversationId)
            val me = crypto.getOrCreateIdentity().peerId
            val arr = runCatching { org.json.JSONArray(grp?.memberPeerIdsJson ?: "[]") }.getOrNull()
            if (arr != null) {
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { id -> id.isNotBlank() && id != me } }
            } else emptyList()
        } else {
            emptyList()
        }
        for (target in targets) {
            webRtcEngine.sendDataChannelBytes(deletePayload.toString().toByteArray(Charsets.UTF_8))
            lanEngine.discoveredPeers.value[target]?.let { lp ->
                lanEngine.sendFrameToLocalPeer(lp, deletePayload)
            }
            if (btEngine.connectedPeers.value.containsKey(target)) {
                btEngine.sendFrameToPeer(target, deletePayload)
            }
            signaling.sendSignal("message_delete", targetPeerId = target, payload = deletePayload)
            signaling.wanRelay.publishRetainedRequest(
                target,
                JSONObject().put("type", "message_delete")
                    .put("targetPeerId", target)
                    .put("timestamp", System.currentTimeMillis())
                    .put("payload", deletePayload)
            )
        }
    }

    suspend fun deleteMessage(messageId: String, peerId: String?) {
        deleteMessageForEveryone(messageId, peerId)
    }

    suspend fun togglePinMessage(messageId: String) {
        val msg = db.messageDao().getById(messageId) ?: return
        db.messageDao().setPinned(messageId, !msg.isPinned)
    }

    suspend fun reactToMessage(messageId: String, peerId: String?, emoji: String) {
        val msg = db.messageDao().getById(messageId) ?: return
        val me = crypto.getOrCreateIdentity().peerId
        val json = runCatching { JSONObject(msg.reactionsJson) }.getOrElse { JSONObject() }
        json.put(me, emoji)
        db.messageDao().updateReactions(messageId, json.toString())
        if (peerId != null) {
            signaling.sendSignal(
                "reaction",
                targetPeerId = peerId,
                payload = JSONObject().put("messageId", messageId).put("emoji", emoji)
            )
        }
    }

    suspend fun sendTypingIndicator(peerId: String, typing: Boolean) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (!settingsStore.current().typingIndicatorsEnabled) return@withContext
        signaling.sendSignal("typing", targetPeerId = peerId, payload = JSONObject().put("typing", typing))
        lanEngine.discoveredPeers.value[peerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(
                lp,
                JSONObject().put("type", "typing").put("typing", typing)
            )
        }
    }

    private fun sentMediaDir(): File = File(context.filesDir, "sent_media").apply { mkdirs() }

    private fun messageTypeForMedia(fileName: String, mimeType: String): MessageType {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val m = mimeType.lowercase()
        return when {
            fileName.startsWith("voice_", ignoreCase = true) -> MessageType.VOICE
            m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> MessageType.IMAGE
            m.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "3gp") -> MessageType.VIDEO
            m.startsWith("audio/") || ext in setOf("m4a", "mp3", "wav", "ogg", "aac", "opus") -> MessageType.AUDIO
            else -> MessageType.DOCUMENT
        }
    }

    suspend fun startLiveLocationInChat(peerId: String, durationMinutes: Int = 0) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val contact = db.contactDao().getById(peerId) ?: return@withContext
        val convId = conversationIdForPeer(peerId)
        val me = crypto.getOrCreateIdentity().peerId
        val msgId = "loc_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val initJson = JSONObject()
            .put("active", true)
            .put("updatedAtMs", now)
            .put("messageId", msgId)
            .toString()

        db.messageDao().upsert(
            MessageEntity(
                messageId = msgId,
                conversationId = convId,
                senderPeerId = me,
                senderName = "You",
                msgType = MessageType.LOCATION.name,
                body = initJson,
                mediaPath = null,
                mediaMime = null,
                mediaSizeBytes = 0L,
                replyToId = null,
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.SENT.name,
                isIncoming = false,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = now
            )
        )
        if (!contact.peerId.startsWith("web_")) {
            attemptDeliverDirectMessage(contact, msgId, convId, MessageType.LOCATION, initJson, null)
            locationManager.startSharing(peerId, durationMinutes, msgId)
        }
    }

    suspend fun sendStaticLocationToPeer(peerId: String, lat: Double, lon: Double, acc: Float) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val convId = conversationIdForPeer(peerId)
        val me = crypto.getOrCreateIdentity().peerId
        val msgId = "loc_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val locJson = JSONObject().apply {
            put("lat", lat)
            put("lon", lon)
            put("acc", acc.toDouble())
            put("active", false)
            put("static", true)
            put("updatedAtMs", now)
        }.toString()

        val msg = MessageEntity(
            messageId = msgId,
            conversationId = convId,
            senderPeerId = me,
            senderName = "You",
            msgType = MessageType.LOCATION.name,
            body = locJson,
            mediaPath = null,
            mediaMime = null,
            mediaSizeBytes = 0L,
            replyToId = null,
            replyPreview = null,
            reactionsJson = "{}",
            status = MessageStatus.SENT.name,
            isIncoming = false,
            isEdited = false,
            isDeleted = false,
            isPinned = false,
            timestampMs = now
        )
        db.messageDao().upsert(msg)

        val payload = JSONObject().apply {
            put("messageId", msgId)
            put("latitude", lat)
            put("longitude", lon)
            put("accuracyMeters", acc.toDouble())
            put("static", true)
            put("active", false)
            put("expiresAtMs", 0L)
        }
        if (!peerId.startsWith("web_")) {
            signaling.sendSignal("location_update", targetPeerId = peerId, payload = payload)
            btEngine.sendFrameToPeer(peerId, JSONObject().put("type", "location_update").put("payload", payload))
            lanEngine.discoveredPeers.value[peerId]?.let { lp ->
                lanEngine.sendFrameToLocalPeer(lp, JSONObject().put("type", "location_update").put("payload", payload))
            }
        }
    }

    suspend fun sendVoiceNoteToPeer(peerId: String, audioFile: File, durationSec: Int) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val contact = db.contactDao().getById(peerId) ?: return@withContext
        if (!audioFile.exists() || audioFile.length() == 0L) return@withContext

        val safeName = "voice_${System.currentTimeMillis()}.m4a"
        val destFile = File(sentMediaDir(), safeName)
        val copied = runCatching { audioFile.copyTo(destFile, overwrite = true); true }.getOrDefault(false)
        if (!copied) return@withContext
        if (audioFile.parentFile == context.cacheDir) {
            runCatching { audioFile.delete() }
        }

        val sha256 = CryptoManager.sha256Hex(destFile)
        val transferId = UUID.randomUUID().toString()
        val messageId = "file_$transferId"
        val convId = conversationIdForPeer(peerId)
        val me = crypto.getOrCreateIdentity().peerId
        val label = "Voice Note (${durationSec.coerceAtLeast(1)}s)"

        db.messageDao().upsert(
            MessageEntity(
                messageId = messageId,
                conversationId = convId,
                senderPeerId = me,
                senderName = "You",
                msgType = MessageType.VOICE.name,
                body = label,
                mediaPath = destFile.absolutePath,
                mediaMime = "audio/mp4",
                mediaSizeBytes = destFile.length(),
                replyToId = null,
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.SENDING.name,
                isIncoming = false,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = System.currentTimeMillis()
            )
        )

        val mode = settingsStore.current().selectedNetworkMode
        val localPeer = lanEngine.discoveredPeers.value[peerId]
        if (localPeer != null && mode != NetworkMode.WAN) {
            val res = lanEngine.sendFileOverLocalTcp(
                peer = localPeer,
                transferId = transferId,
                file = destFile,
                mimeType = "audio/mp4",
                sha256 = sha256
            ) { _, _, _ -> }
            db.messageDao().updateStatus(
                messageId,
                if (res.isSuccess) MessageStatus.SENT.name else MessageStatus.FAILED.name
            )
            return@withContext
        }

        // WAN: if short enough (<= 512 KB), embed encrypted inline audio in chat_envelope so it arrives reliably even when closed/idle
        if (destFile.length() <= 512 * 1024) {
            val audioB64 = Base64.encodeToString(destFile.readBytes(), Base64.NO_WRAP)
            val packedJson = JSONObject().apply {
                put("voiceNote", true)
                put("fileName", safeName)
                put("durationSec", durationSec.coerceAtLeast(1))
                put("mimeType", "audio/mp4")
                put("audioB64", audioB64)
            }.toString()
            val ok = attemptDeliverDirectMessage(contact, messageId, convId, MessageType.VOICE, packedJson, null)
            db.messageDao().updateStatus(
                messageId,
                if (ok) MessageStatus.SENT.name else MessageStatus.QUEUED.name
            )
            return@withContext
        }

        // Larger voice notes: stream via WebRTC DataChannel
        val dcReady = webRtcEngine.ensureDataChannelOpen(peerId)
        if (dcReady) {
            val res = webRtcEngine.streamFileOverDataChannel(
                transferId = transferId,
                file = destFile,
                mimeType = "audio/mp4",
                sha256 = sha256,
                isPaused = { false },
                isCancelled = { false }
            ) { _, _, _ -> }
            db.messageDao().updateStatus(
                messageId,
                if (res.isSuccess) MessageStatus.SENT.name else MessageStatus.FAILED.name
            )
        } else {
            db.messageDao().updateStatus(messageId, MessageStatus.FAILED.name)
        }
    }

    suspend fun findOrProbeLocalPeer(peerId: String): DiscoveredLocalPeer? {
        val existing = lanEngine.discoveredPeers.value[peerId]
        if (existing != null) return existing

        val endpoints = connectionManager.getPeerEndpoints(peerId)
        for (ep in endpoints) {
            val host = if (ep.contains(":")) ep.substringBefore(":") else ep
            val port = if (ep.contains(":")) ep.substringAfter(":").toIntOrNull() ?: LanTransportEngine.DEFAULT_TCP_PORT else LanTransportEngine.DEFAULT_TCP_PORT
            val probe = lanEngine.probeSingleHost(host, port)
            if (probe != null && probe.peerId == peerId) {
                lanEngine.registerDiscoveredPeer(probe)
                return probe
            }
        }

        val gw = lanEngine.getActiveGatewayIp()
        if (!gw.isNullOrBlank()) {
            val probeGw = lanEngine.probeSingleHost(gw, LanTransportEngine.DEFAULT_TCP_PORT)
            if (probeGw != null && probeGw.peerId == peerId) {
                lanEngine.registerDiscoveredPeer(probeGw)
                return probeGw
            }
        }

        val swept = lanEngine.probeSubnetForPeers()
        val found = swept.firstOrNull { it.peerId == peerId }
        if (found != null) {
            lanEngine.registerDiscoveredPeer(found)
            return found
        }
        return null
    }

    suspend fun sendFileToPeer(peerId: String, fileUri: Uri) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        sendMultipleFilesToPeer(peerId, listOf(fileUri))
    }

    suspend fun sendMultipleFilesToPeer(
        peerId: String,
        uris: List<Uri>,
        groupId: String? = null
    ) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val contact = db.contactDao().getById(peerId) ?: return@withContext
        if (contact.pairingStatus != PairingStatus.APPROVED.name) return@withContext
        val convId = conversationIdForPeer(peerId)
        val me = crypto.getOrCreateIdentity().peerId
        val isWeb = peerId.startsWith("web_")
        val localPeer = lanEngine.discoveredPeers.value[peerId]
        val route = when {
            localPeer != null && localPeer.isHotspotSubnet -> ConnectionType.HOTSPOT
            localPeer != null -> ConnectionType.LAN
            else -> ConnectionType.DIRECT_P2P
        }

        for (fileUri in uris) {
            runCatching {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        fileUri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val (fileName, mimeType) = resolveFileNameAndMime(fileUri)
                val stagedFile = File(sentMediaDir(), "${System.currentTimeMillis()}_$fileName")
                context.contentResolver.openInputStream(fileUri)?.use { inp ->
                    FileOutputStream(stagedFile).use { out -> inp.copyTo(out, 65536) }
                } ?: return@runCatching

                val sha256 = if (isWeb) "" else CryptoManager.sha256Hex(stagedFile)
                val transferId = UUID.randomUUID().toString()
                val chatMessageId = "file_$transferId"
                val chatType = messageTypeForMedia(fileName, mimeType)
                val isVisual = chatType == MessageType.IMAGE || chatType == MessageType.VIDEO
                val displayBody = if (isVisual) "" else fileName

                if (groupId == null) {
                    db.messageDao().upsert(
                        MessageEntity(
                            messageId = chatMessageId,
                            conversationId = convId,
                            senderPeerId = me,
                            senderName = "You",
                            msgType = chatType.name,
                            body = displayBody,
                            mediaPath = stagedFile.absolutePath,
                            mediaMime = mimeType,
                            mediaSizeBytes = stagedFile.length(),
                            replyToId = null,
                            replyPreview = null,
                            reactionsJson = "{}",
                            status = if (isWeb) MessageStatus.DELIVERED.name else MessageStatus.SENDING.name,
                            isIncoming = false,
                            isEdited = false,
                            isDeleted = false,
                            isPinned = false,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }

                db.fileTransferDao().upsert(
                    FileTransferEntity(
                        transferId = transferId,
                        peerId = peerId,
                        peerName = contact.displayName,
                        fileName = fileName,
                        filePath = stagedFile.absolutePath,
                        mimeType = mimeType,
                        totalBytes = stagedFile.length(),
                        transferredBytes = if (isWeb) stagedFile.length() else 0L,
                        sha256 = sha256,
                        direction = TransferDirection.OUTGOING.name,
                        status = if (isWeb) TransferStatus.COMPLETED.name else TransferStatus.PENDING.name,
                        transportRoute = route.name,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }

        if (!isWeb) {
            processPendingTransfersForPeer(peerId)
        } else {
            attachedHotspotServer?.pushSseEvent("chat", """{"peerId":"$peerId"}""")
        }
    }

    fun processPendingTransfersForPeer(peerId: String) {
        val peerLock = peerSendLocks.computeIfAbsent(peerId) { Mutex() }
        scope.launch(Dispatchers.IO) {
            val contact = db.contactDao().getById(peerId) ?: return@launch
            if (!peerLock.tryLock()) return@launch // Already processing sequentially for this peer
            try {
                val pending = db.fileTransferDao().getPendingForPeer(peerId)
                for (t in pending) {
                    executeSingleFileTransfer(t, contact)
                }
            } finally {
                peerLock.unlock()
            }
        }
    }

    fun resumePendingFileTransfers() {
        scope.launch(Dispatchers.IO) {
            val pendingPeers = db.fileTransferDao().getPendingPeerIds()
            for (p in pendingPeers) {
                processPendingTransfersForPeer(p)
            }
        }
    }

    private suspend fun executeSingleFileTransfer(
        transfer: FileTransferEntity,
        contact: ContactEntity
    ) {
        val transferId = transfer.transferId
        val peerId = transfer.peerId
        val stagedFile = File(transfer.filePath)
        if (!stagedFile.exists() || stagedFile.length() == 0L) {
            db.fileTransferDao().upsert(transfer.copy(status = TransferStatus.FAILED.name))
            return
        }
        val fileName = transfer.fileName
        val mimeType = transfer.mimeType
        val sha256 = transfer.sha256
        val chatMessageId = "file_$transferId"
        val convId = conversationIdForPeer(peerId)
        val chatType = messageTypeForMedia(fileName, mimeType)
        val localPeer = lanEngine.discoveredPeers.value[peerId]

        db.fileTransferDao().getById(transferId)?.let { cur ->
            db.fileTransferDao().upsert(cur.copy(status = TransferStatus.TRANSFERRING.name))
        }
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, com.sharyar.pulseshare.service.TransferForegroundService::class.java)
                    .putExtra("title", "Sending $fileName")
                    .putExtra("body", "Direct P2P transfer to ${contact.displayName}")
            )
        }
        try {
            val mode = settingsStore.current().selectedNetworkMode
            var deliveredOverLan = false
            var targetLanPeer = localPeer
            if (targetLanPeer == null && mode != NetworkMode.WAN && mode != NetworkMode.BLUETOOTH) {
                targetLanPeer = findOrProbeLocalPeer(peerId)
            }
            if (targetLanPeer != null && mode != NetworkMode.WAN && mode != NetworkMode.BLUETOOTH) {
                var lastDbUpdate = 0L
                val res = lanEngine.sendFileOverLocalTcp(
                    peer = targetLanPeer,
                    transferId = transferId,
                    file = stagedFile,
                    mimeType = mimeType,
                    sha256 = sha256
                ) { sent, total, bps ->
                    val now = System.currentTimeMillis()
                    if (now - lastDbUpdate > 1200 || sent == total) {
                        lastDbUpdate = now
                        db.fileTransferDao().updateProgress(transferId, sent, bps, now)
                    }
                }
                if (res.isSuccess) {
                    deliveredOverLan = true
                    db.messageDao().updateStatus(chatMessageId, MessageStatus.SENT.name)
                    db.fileTransferDao().getById(transferId)?.let { cur ->
                        db.fileTransferDao().upsert(
                            cur.copy(
                                status = TransferStatus.COMPLETED.name,
                                transferredBytes = cur.totalBytes,
                                speedBytesPerSec = 0L,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                } else if (mode == NetworkMode.LAN || mode == NetworkMode.HOTSPOT) {
                    db.messageDao().updateStatus(chatMessageId, MessageStatus.FAILED.name)
                    db.fileTransferDao().getById(transferId)?.let { cur ->
                        db.fileTransferDao().upsert(cur.copy(status = TransferStatus.FAILED.name))
                    }
                    return
                }
            }

            if (!deliveredOverLan && mode != NetworkMode.LAN && mode != NetworkMode.HOTSPOT && mode != NetworkMode.BLUETOOTH) {
                val dcReady = webRtcEngine.ensureDataChannelOpen(peerId)
                if (dcReady) {
                    var lastDbUpdate = 0L
                    val res = webRtcEngine.streamFileOverDataChannel(
                        transferId = transferId,
                        file = stagedFile,
                        mimeType = mimeType,
                        sha256 = sha256,
                        isPaused = { pausedTransferIds.contains(transferId) },
                        isCancelled = { cancelledTransferIds.contains(transferId) },
                        targetPeerId = contact.peerId
                    ) { sent, total, bps ->
                        val now = System.currentTimeMillis()
                        if (now - lastDbUpdate > 400 || sent == total) {
                            lastDbUpdate = now
                            db.fileTransferDao().getById(transferId)?.let { cur ->
                                db.fileTransferDao().upsert(
                                    cur.copy(
                                        transferredBytes = sent,
                                        totalBytes = total,
                                        speedBytesPerSec = bps,
                                        status = TransferStatus.TRANSFERRING.name,
                                        updatedAtMs = now
                                    )
                                )
                            }
                        }
                    }
                    if (res.isSuccess) {
                        deliveredOverLan = true
                        val routeLabel = res.getOrNull()
                        val nextRoute = if (routeLabel?.contains("TURN", true) == true) ConnectionType.RELAY.name else ConnectionType.DIRECT_P2P.name
                        db.messageDao().updateStatus(chatMessageId, MessageStatus.SENT.name)
                        db.fileTransferDao().getById(transferId)?.let { cur ->
                            db.fileTransferDao().upsert(
                                cur.copy(
                                    status = TransferStatus.COMPLETED.name,
                                    transportRoute = nextRoute,
                                    transferredBytes = cur.totalBytes,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            }

            if (!deliveredOverLan && (mode == NetworkMode.BLUETOOTH || (mode == NetworkMode.AUTO && btEngine.connectedPeers.value.containsKey(peerId)))) {
                var lastDbUpdate = 0L
                val res = btEngine.sendFileOverBluetooth(
                    peerId = peerId,
                    transferId = transferId,
                    file = stagedFile,
                    mimeType = mimeType,
                    sha256 = sha256,
                    isCancelled = { cancelledTransferIds.contains(transferId) }
                ) { sent, total, bps ->
                    val now = System.currentTimeMillis()
                    if (now - lastDbUpdate > 1200 || sent == total) {
                        lastDbUpdate = now
                        scope.launch {
                            db.fileTransferDao().updateProgress(transferId, sent, bps, now)
                        }
                    }
                }
                if (res.isSuccess) {
                    deliveredOverLan = true
                    db.messageDao().updateStatus(chatMessageId, MessageStatus.SENT.name)
                    db.fileTransferDao().getById(transferId)?.let { cur ->
                        db.fileTransferDao().upsert(
                            cur.copy(
                                status = TransferStatus.COMPLETED.name,
                                transportRoute = ConnectionType.BLUETOOTH.name,
                                transferredBytes = cur.totalBytes,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                } else if (mode == NetworkMode.BLUETOOTH) {
                    db.messageDao().updateStatus(chatMessageId, MessageStatus.FAILED.name)
                    db.fileTransferDao().getById(transferId)?.let { cur ->
                        db.fileTransferDao().upsert(cur.copy(status = TransferStatus.FAILED.name, transportRoute = ConnectionType.BLUETOOTH.name))
                    }
                    return
                }
            }

            if (!deliveredOverLan && mode != NetworkMode.LAN && mode != NetworkMode.HOTSPOT && mode != NetworkMode.BLUETOOTH) {
                var wanSuccess = false
                var nextRoute = ConnectionType.WAN.name

                if (!wanSuccess) {
                    if (stagedFile.length() <= 512 * 1024) {
                        val b64 = Base64.encodeToString(stagedFile.readBytes(), Base64.NO_WRAP)
                        val packed = JSONObject().apply {
                            put("inlineMedia", true)
                            put("fileName", fileName)
                            put("mimeType", mimeType)
                            put("sha256", sha256)
                            put("dataB64", b64)
                        }.toString()
                        wanSuccess = attemptDeliverDirectMessage(contact, chatMessageId, convId, chatType, packed, null)
                        nextRoute = ConnectionType.WAN.name
                    } else {
                        wanSuccess = sendEncryptedBlobViaRelay(contact, transferId, chatMessageId, stagedFile, fileName, mimeType, sha256)
                        nextRoute = ConnectionType.RELAY.name
                    }
                }

                db.messageDao().updateStatus(
                    chatMessageId,
                    if (wanSuccess) MessageStatus.SENT.name else MessageStatus.FAILED.name
                )
                db.fileTransferDao().getById(transferId)?.let { cur ->
                    db.fileTransferDao().upsert(
                        cur.copy(
                            status = if (wanSuccess) TransferStatus.COMPLETED.name else TransferStatus.FAILED.name,
                            transportRoute = nextRoute,
                            transferredBytes = if (wanSuccess) cur.totalBytes else cur.transferredBytes,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                }
            }
        } finally {
            runCatching {
                context.stopService(
                    android.content.Intent(context, com.sharyar.pulseshare.service.TransferForegroundService::class.java)
                )
            }
        }
    }

    fun pauseTransfer(transferId: String) {
        pausedTransferIds.add(transferId)
        lanEngine.setTransferPaused(transferId, true)
        scope.launch {
            db.fileTransferDao().getById(transferId)?.let {
                db.fileTransferDao().upsert(it.copy(status = TransferStatus.PAUSED.name))
            }
        }
    }

    fun cancelTransfer(transferId: String) {
        cancelledTransferIds.add(transferId)
        pausedTransferIds.remove(transferId)
        lanEngine.cancelTransfer(transferId)
        scope.launch {
            db.fileTransferDao().getById(transferId)?.let {
                db.fileTransferDao().upsert(it.copy(status = TransferStatus.CANCELLED.name))
            }
        }
    }

    suspend fun resumeTransfer(transferId: String) {
        val cur = db.fileTransferDao().getById(transferId) ?: return
        pausedTransferIds.remove(transferId)
        cancelledTransferIds.remove(transferId)
        lanEngine.setTransferPaused(transferId, false)
        val file = File(cur.filePath)
        val localPeer = lanEngine.discoveredPeers.value[cur.peerId]
        if (localPeer == null) {
            if (file.exists()) {
                val contact = db.contactDao().getById(cur.peerId) ?: return
                db.fileTransferDao().upsert(cur.copy(status = TransferStatus.TRANSFERRING.name))
                scope.launch {
                    val b64 = if (file.length() <= 512 * 1024) {
                        runCatching { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }.getOrNull()
                    } else null
                    val ok = if (b64 != null) {
                        val packed = JSONObject().apply {
                            put("inlineMedia", true)
                            put("fileName", cur.fileName)
                            put("mimeType", cur.mimeType)
                            put("sha256", cur.sha256)
                            put("dataB64", b64)
                        }.toString()
                        attemptDeliverDirectMessage(contact, UUID.randomUUID().toString(), cur.peerId, MessageType.DOCUMENT, packed, null)
                    } else {
                        sendEncryptedBlobViaRelay(contact, transferId, UUID.randomUUID().toString(), file, cur.fileName, cur.mimeType, cur.sha256)
                    }
                    db.fileTransferDao().getById(transferId)?.let { latest ->
                        db.fileTransferDao().upsert(latest.copy(status = if (ok) TransferStatus.COMPLETED.name else TransferStatus.FAILED.name))
                    }
                }
            }
            return
        }
        if (!file.exists()) return
        db.fileTransferDao().upsert(cur.copy(status = TransferStatus.TRANSFERRING.name))
        scope.launch {
            val res = lanEngine.sendFileOverLocalTcp(
                peer = localPeer,
                transferId = transferId,
                file = file,
                mimeType = cur.mimeType,
                sha256 = cur.sha256
            ) { sent, total, bps ->
                db.fileTransferDao().getById(transferId)?.let { item ->
                    db.fileTransferDao().upsert(
                        item.copy(transferredBytes = sent, totalBytes = total, speedBytesPerSec = bps)
                    )
                }
            }
            db.fileTransferDao().getById(transferId)?.let { item ->
                db.fileTransferDao().upsert(
                    item.copy(status = if (res.isSuccess) TransferStatus.COMPLETED.name else TransferStatus.FAILED.name)
                )
            }
        }
    }

    suspend fun flushOfflineOutbox() {
        val pending = db.offlineOutboxDao().getAllPending()
        for (item in pending) {
            val peerId = item.recipientPeerId ?: continue
            val contact = db.contactDao().getById(peerId) ?: continue
            val ok = attemptDeliverDirectMessage(
                contact = contact,
                messageId = item.messageId,
                convId = item.conversationId,
                msgType = runCatching { MessageType.valueOf(item.msgType) }.getOrElse { MessageType.TEXT },
                plaintext = item.plaintextBody,
                replyToId = item.replyToId
            )
            if (ok) {
                db.offlineOutboxDao().remove(item.messageId)
                db.messageDao().updateStatus(item.messageId, MessageStatus.SENT.name)
            }
        }
    }

    suspend fun syncPendingFromBackend() {
        val arr = apiClient.fetchPendingMessages().getOrNull() ?: return
        val ackIds = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val msgId = m.optString("message_id").takeIf { it.isNotBlank() } ?: continue
            val senderId = m.optString("sender_peer_id").takeIf { it.isNotBlank() } ?: continue
            val groupId = m.optString("group_id").takeIf { it.isNotBlank() && it != "null" }
            val convId = groupId ?: conversationIdForPeer(senderId)
            val cipher = m.optString("ciphertext_b64")
            val nonce = m.optString("nonce_b64")
            val msgType = m.optString("msg_type", "TEXT")
            val senderContact = db.contactDao().getById(senderId)

            val plainBody = if (nonce == "GROUP_V1") {
                runCatching { String(Base64.decode(cipher, Base64.NO_WRAP), Charsets.UTF_8) }
                    .getOrElse { "[Encrypted group message]" }
            } else if (senderContact != null) {
                runCatching { crypto.decryptFromPeer(cipher, nonce, senderContact.x25519PublicKey) }
                    .getOrElse { "[Encrypted message]" }
            } else {
                triggerAutoReconnectFriendRequest(senderId)
                "🔒 Friend request received — accept to sync & decrypt"
            }

            val senderName = senderContact?.displayName ?: senderId.take(10)
            var resolvedBody = plainBody
            var resolvedMediaPath: String? = null
            var resolvedMediaMime: String? = null
            var resolvedMediaSize = 0L
            var resolvedMsgType = msgType

            if (plainBody.trimStart().startsWith("{")) {
                runCatching {
                    val obj = JSONObject(plainBody)
                    if (obj.optBoolean("voiceNote")) {
                        val fName = receivedFileManager.sanitizeFileName(obj.optString("fileName", "voice_${System.currentTimeMillis()}.m4a"))
                        val audioBytes = Base64.decode(obj.getString("audioB64"), Base64.NO_WRAP)
                        val dest = File(receivedFileManager.receivedDir(), fName)
                        dest.writeBytes(audioBytes)
                        val dur = obj.optInt("durationSec", 1)
                        val reg = receivedFileManager.registerReceivedFile(
                            file = dest,
                            declaredMime = obj.optString("mimeType", "audio/mp4"),
                            senderPeerId = senderId,
                            senderName = senderName
                        )
                        resolvedBody = "Voice Note (${dur}s)"
                        resolvedMediaPath = reg.filePath
                        resolvedMediaMime = reg.mimeType
                        resolvedMediaSize = reg.sizeBytes
                        resolvedMsgType = MessageType.VOICE.name
                    } else if (obj.optBoolean("inlineMedia")) {
                        val fName = receivedFileManager.sanitizeFileName(obj.optString("fileName", "file_${System.currentTimeMillis()}"))
                        val fileBytes = Base64.decode(obj.getString("dataB64"), Base64.NO_WRAP)
                        val dest = File(receivedFileManager.receivedDir(), fName)
                        dest.writeBytes(fileBytes)
                        val reg = receivedFileManager.registerReceivedFile(
                            file = dest,
                            declaredMime = obj.optString("mimeType", "application/octet-stream"),
                            senderPeerId = senderId,
                            senderName = senderName,
                            sha256 = obj.optString("sha256").takeIf { it.isNotBlank() }
                        )
                        val mType = messageTypeForMedia(fName, reg.mimeType)
                        resolvedBody = if (mType == MessageType.IMAGE || mType == MessageType.VIDEO) "" else fName
                        resolvedMediaPath = reg.filePath
                        resolvedMediaMime = reg.mimeType
                        resolvedMediaSize = reg.sizeBytes
                        resolvedMsgType = mType.name
                    }
                }
            }

            db.messageDao().upsert(
                MessageEntity(
                    messageId = msgId,
                    conversationId = convId,
                    senderPeerId = senderId,
                    senderName = senderName,
                    msgType = resolvedMsgType,
                    body = resolvedBody,
                    mediaPath = resolvedMediaPath,
                    mediaMime = resolvedMediaMime,
                    mediaSizeBytes = resolvedMediaSize,
                    replyToId = m.optString("reply_to_id").takeIf { it.isNotBlank() && it != "null" },
                    replyPreview = null,
                    reactionsJson = "{}",
                    status = MessageStatus.DELIVERED.name,
                    isIncoming = true,
                    isEdited = false,
                    isDeleted = false,
                    isPinned = false,
                    timestampMs = System.currentTimeMillis()
                )
            )
            ackIds.add(msgId)
        }
        if (ackIds.isNotEmpty()) {
            apiClient.ackMessages(ackIds, "DELIVERED")
        }
    }

    private suspend fun handleSignalPacket(pkt: SignalPacket) {
        val from = pkt.fromPeerId ?: return
        val myId = crypto.getOrCreateIdentity().peerId
        if (from == myId) return
        val routedTarget = pkt.targetPeerId ?: pkt.payload.optString("targetPeerId").takeIf { it.isNotBlank() }
        if (routedTarget != null && routedTarget != myId) {
            if (btEngine.connectedPeers.value.containsKey(routedTarget)) {
                val bridged = JSONObject(pkt.payload.toString()).apply {
                    put("type", pkt.type)
                    put("fromPeerId", from)
                    put("targetPeerId", routedTarget)
                }
                btEngine.sendFrameToPeer(routedTarget, bridged)
                return
            }
        }
        val contact = db.contactDao().getById(from)
        val senderName = contact?.displayName ?: from.take(10)
        if (contact?.pairingStatus == PairingStatus.APPROVED.name &&
            pkt.type !in setOf("presence_update", "presence_ping", "presence_pong", "network_route_update")
        ) {
            connectionManager.updateRemotePeerPresence(from, true, ConnectionType.WAN)
        }
        when (pkt.type) {
            "presence_update" -> {
                val online = pkt.payload.optBoolean("online", false)
                val net = runCatching {
                    ConnectionType.valueOf(pkt.payload.optString("networkType", "WAN"))
                }.getOrDefault(if (online) ConnectionType.WAN else ConnectionType.OFFLINE)
                connectionManager.updateRemotePeerPresence(from, online, net)
            }

            "presence_ping", "tunnel_ping" -> {
                connectionManager.updateRemotePeerPresence(from, true, ConnectionType.WAN)
                // Cross-subnet LAN discovery: probe peer's announced local IP endpoints directly!
                val eps = pkt.payload.optJSONArray("endpoints")
                if (eps != null) {
                    scope.launch(Dispatchers.IO) {
                        for (i in 0 until eps.length()) {
                            val ep = eps.optString(i)
                            val parts = ep.split(":")
                            if (parts.size == 2) {
                                val host = parts[0]
                                val port = parts[1].toIntOrNull() ?: com.sharyar.pulseshare.network.LanTransportEngine.DEFAULT_TCP_PORT
                                lanEngine.probeSingleHost(host, port)?.let { lp ->
                                    lanEngine.registerDiscoveredPeer(lp)
                                }
                            }
                        }
                    }
                }
                val replyType = if (pkt.type == "tunnel_ping") "tunnel_pong" else "presence_pong"
                val myIps = lanEngine.getLocalEndpoints()
                signaling.sendSignal(
                    replyType,
                    targetPeerId = from,
                    payload = JSONObject()
                        .put("sentAtMs", pkt.payload.optLong("sentAtMs", System.currentTimeMillis()))
                        .put("endpoints", org.json.JSONArray(myIps))
                )
                scope.launch { flushOfflineOutbox() }
            }

            "presence_pong", "tunnel_pong" -> {
                val sentAt = pkt.payload.optLong("sentAtMs", 0L)
                val rtt = if (sentAt > 0L) (System.currentTimeMillis() - sentAt).toInt().coerceIn(1, 9999) else null
                connectionManager.updateRemotePeerPresence(from, true, ConnectionType.WAN, rtt)
                // Also probe announced LAN endpoints from presence_pong
                val eps = pkt.payload.optJSONArray("endpoints")
                if (eps != null) {
                    scope.launch(Dispatchers.IO) {
                        for (i in 0 until eps.length()) {
                            val ep = eps.optString(i)
                            val parts = ep.split(":")
                            if (parts.size == 2) {
                                val host = parts[0]
                                val port = parts[1].toIntOrNull() ?: com.sharyar.pulseshare.network.LanTransportEngine.DEFAULT_TCP_PORT
                                lanEngine.probeSingleHost(host, port)?.let { lp ->
                                    lanEngine.registerDiscoveredPeer(lp)
                                }
                            }
                        }
                    }
                }
                scope.launch { flushOfflineOutbox() }
            }

            "network_route_update" -> {
                val toRoute = runCatching {
                    ConnectionType.valueOf(pkt.payload.optString("toRoute", "WAN"))
                }.getOrDefault(ConnectionType.WAN)
                connectionManager.updateRemotePeerPresence(from, toRoute != ConnectionType.OFFLINE, toRoute)
            }

            "pairing_request", "pairing_approved", "pairing_revoked" -> {
                syncPairingsFromBackend()
            }

            "pairing_revoked_direct" -> {
                val peerId = pkt.payload.optString("peerId", from)
                db.contactDao().getById(peerId)?.let { c ->
                    db.contactDao().upsert(c.copy(pairingStatus = PairingStatus.REVOKED.name, connectionType = ConnectionType.OFFLINE.name))
                }
            }

            "group_sync" -> {
                ingestGroupSync(pkt.payload)
            }

            "group_message" -> {
                ingestGroupMessage(from, pkt.payload)
            }

            "group_file_notice" -> {
                handleGroupFileNotice(from, pkt.payload)
            }

            "pairing_request_auto" -> {
                val p = pkt.payload
                val peerId = p.optString("peerId", from)
                savePeerAvatarFromB64(peerId, p.optString("avatarB64"))
                val existing = db.contactDao().getById(peerId)
                val displayName = p.optString("displayName", peerId.take(10))
                if (existing?.pairingStatus == PairingStatus.APPROVED.name) {
                    // Already friends — just confirm approval back without duplicate request
                    val me = crypto.getOrCreateIdentity()
                    val settings = settingsStore.current()
                    signaling.sendSignal(
                        "pairing_approved_auto",
                        targetPeerId = peerId,
                        payload = JSONObject().apply {
                            put("peerId", me.peerId)
                            put("username", settings.username.ifBlank { me.peerId.take(10) })
                            put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                            put("ed25519PublicKey", me.ed25519PublicKeyB64)
                            put("x25519PublicKey", me.x25519PublicKeyB64)
                        }
                    )
                    return
                }
                // Save incoming connection request and surface dialog + notification to receiver
                val isMutualOutbound = existing?.pairingStatus == PairingStatus.PENDING_OUTBOUND.name
                val targetStatus = if (isMutualOutbound) PairingStatus.APPROVED else PairingStatus.PENDING_INCOMING
                saveDirectLocalPairing(
                    peerId = peerId,
                    username = p.optString("username", peerId.take(10)),
                    displayName = displayName,
                    edPub = p.getString("ed25519PublicKey"),
                    xPub = p.getString("x25519PublicKey"),
                    status = targetStatus
                )
                if (isMutualOutbound) {
                    val me = crypto.getOrCreateIdentity()
                    val settings = settingsStore.current()
                    val approvePayload = JSONObject().apply {
                        put("type", "pairing_approved_auto")
                        put("peerId", me.peerId)
                        put("username", settings.username.ifBlank { me.peerId.take(10) })
                        put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                        put("ed25519PublicKey", me.ed25519PublicKeyB64)
                        put("x25519PublicKey", me.x25519PublicKeyB64)
                    }
                    signaling.sendSignal("pairing_approved_auto", targetPeerId = peerId, payload = approvePayload)
                    signaling.wanRelay.publishRetainedRequest(
                        peerId,
                        JSONObject().put("type", "pairing_approved_auto")
                            .put("targetPeerId", peerId)
                            .put("timestamp", System.currentTimeMillis())
                            .put("payload", approvePayload)
                    )
                } else {
                    db.contactDao().getById(peerId)?.let { c ->
                        _incomingPairingRequest.value = c
                    }
                    NotificationHelper.postAlert(
                        context,
                        NotificationHelper.CHANNEL_MESSAGES,
                        peerId.hashCode(),
                        "New Friend Request",
                        "$displayName wants to connect with your phone.",
                        playBell = true
                    )
                    pushNotification("pairing", "New Friend Request", "$displayName wants to connect with you.", peerId)
                }
                connectionManager.evaluateAllRoutes()
            }

            "pairing_approved_auto" -> {
                val p = pkt.payload
                val peerId = p.optString("peerId", from)
                signaling.wanRelay.clearRetainedRequestFrom(peerId)
                val displayName = p.optString("displayName", peerId.take(10))
                saveDirectLocalPairing(
                    peerId = peerId,
                    username = p.optString("username", peerId.take(10)),
                    displayName = displayName,
                    edPub = p.getString("ed25519PublicKey"),
                    xPub = p.getString("x25519PublicKey"),
                    status = PairingStatus.APPROVED
                )
                NotificationHelper.postAlert(
                    context,
                    NotificationHelper.CHANNEL_MESSAGES,
                    peerId.hashCode(),
                    "Friend Request Accepted",
                    "$displayName accepted your request. You are now connected!",
                    playBell = true
                )
                connectionManager.evaluateAllRoutes()
            }

            "pairing_rejected" -> {
                db.contactDao().deleteById(from)
            }

            "pair_by_code_request" -> {
                val submitted = pkt.payload.optString("code")
                val active = _activeSixDigitCode.value
                val myUsername = settingsStore.current().username.trim()
                val isUsernameMatch = myUsername.isNotBlank() && submitted.equals("user_${myUsername.lowercase()}", ignoreCase = true)
                val isWebPinMatch = hotspotApkServer?.state?.value?.let { it.active && it.securityPin == submitted } == true
                if ((active != null && active.first == submitted && System.currentTimeMillis() <= active.second) || isUsernameMatch || isWebPinMatch) {
                    val peerId = pkt.payload.getString("peerId")
                    savePeerAvatarFromB64(peerId, pkt.payload.optString("avatarB64"))
                    val reqName = pkt.payload.optString("displayName", peerId.take(10))
                    val existing = db.contactDao().getById(peerId)
                    val nextStatus = if (existing?.pairingStatus == PairingStatus.APPROVED.name) {
                        PairingStatus.APPROVED
                    } else {
                        PairingStatus.PENDING_INCOMING
                    }
                    saveDirectLocalPairing(
                        peerId = peerId,
                        username = pkt.payload.optString("username", peerId.take(10)),
                        displayName = reqName,
                        edPub = pkt.payload.getString("ed25519PublicKey"),
                        xPub = pkt.payload.getString("x25519PublicKey"),
                        status = nextStatus
                    )
                    val me = crypto.getOrCreateIdentity()
                    val settings = settingsStore.current()
                    val acceptPayload = JSONObject().apply {
                        put("peerId", me.peerId)
                        put("targetPeerId", peerId)
                        put("username", settings.username.ifBlank { me.peerId.take(10) })
                        put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                        put("ed25519PublicKey", me.ed25519PublicKeyB64)
                        put("x25519PublicKey", me.x25519PublicKeyB64)
                    }
                    signaling.sendSignal(
                        "pair_by_code_accept",
                        targetPeerId = peerId,
                        payload = acceptPayload
                    )
                    val relayVia = pkt.payload.optString("relayViaPeerId")
                    if (relayVia.isNotBlank() && relayVia != peerId && relayVia != me.peerId) {
                        signaling.sendSignal(
                            "pair_by_code_accept",
                            targetPeerId = relayVia,
                            payload = acceptPayload
                        )
                    }
                    if (nextStatus == PairingStatus.PENDING_INCOMING) {
                        db.contactDao().getById(peerId)?.let { c ->
                            _incomingPairingRequest.value = c
                        }
                        NotificationHelper.postAlert(
                            context,
                            NotificationHelper.CHANNEL_MESSAGES,
                            peerId.hashCode(),
                            "New Friend Request",
                            "$reqName entered your 6-digit code. Tap Accept to connect."
                        )
                        pushNotification("pairing", "Friend Request", "$reqName wants to connect with you.", peerId)
                    }
                    connectionManager.evaluateAllRoutes()
                }
            }

            "pair_by_code_accept" -> {
                val p = pkt.payload
                val targetId = p.optString("targetPeerId")
                val myId = crypto.getOrCreateIdentity().peerId
                if (targetId.isNotBlank() && targetId != myId) {
                    relayPacketToTarget(
                        targetId,
                        JSONObject(p.toString()).apply { put("type", "pair_by_code_accept") }
                    )
                } else {
                    val peerId = p.getString("peerId")
                    val name = p.optString("displayName", peerId.take(10))
                    val existing = db.contactDao().getById(peerId)
                    val status = if (existing?.pairingStatus == PairingStatus.APPROVED.name) {
                        PairingStatus.APPROVED
                    } else {
                        PairingStatus.PENDING_OUTBOUND
                    }
                    saveDirectLocalPairing(
                        peerId = peerId,
                        username = p.optString("username", peerId.take(10)),
                        displayName = name,
                        edPub = p.getString("ed25519PublicKey"),
                        xPub = p.getString("x25519PublicKey"),
                        status = status
                    )
                    connectionManager.evaluateAllRoutes()
                    pendingCodePairingDeferred?.complete(Result.success("Friend request sent to $name! Waiting for approval."))
                }
            }

            "chat_envelope" -> {
                ingestIncomingEnvelope(from, pkt.groupId, pkt.payload)
            }

            "receipt" -> {
                val msgId = pkt.payload.optString("messageId")
                val status = pkt.payload.optString("status", "DELIVERED")
                val idsArray = pkt.payload.optJSONArray("messageIds")
                if (idsArray != null) {
                    for (i in 0 until idsArray.length()) {
                        val id = idsArray.optString(i)
                        if (id.isNotBlank()) db.messageDao().updateStatus(id, status)
                    }
                }
                if (msgId.isNotBlank()) db.messageDao().updateStatus(msgId, status)
            }

            "typing" -> {
                val isTyping = pkt.payload.optBoolean("typing", false)
                if (isTyping) {
                    _typingPeers.value = _typingPeers.value + (from to System.currentTimeMillis())
                } else {
                    _typingPeers.value = _typingPeers.value - from
                }
            }

            "reaction" -> {
                val msgId = pkt.payload.optString("messageId")
                val emoji = pkt.payload.optString("emoji")
                db.messageDao().getById(msgId)?.let { msg ->
                    val json = runCatching { JSONObject(msg.reactionsJson) }.getOrElse { JSONObject() }
                    json.put(from, emoji)
                    db.messageDao().updateReactions(msgId, json.toString())
                }
            }

            "message_edit" -> {
                db.messageDao().editMessage(
                    pkt.payload.getString("messageId"),
                    pkt.payload.getString("newBody")
                )
            }

            "message_delete" -> {
                val delId = pkt.payload.optString("messageId")
                if (delId.isNotBlank()) {
                    val msg = db.messageDao().getById(delId)
                    msg?.mediaPath?.let { p -> runCatching { java.io.File(p).delete() } }
                    db.messageDao().softDelete(delId)
                }
            }

            "call_invite" -> {
                val callId = pkt.payload.optString("callId", UUID.randomUUID().toString())
                val typeStr = pkt.payload.optString("callType", CallType.AUDIO.name)
                val ct = runCatching { CallType.valueOf(typeStr) }.getOrDefault(CallType.AUDIO)
                val acceptedNew = webRtcEngine.onIncomingCallInvite(from, senderName, callId, ct)
                if (acceptedNew) {
                    pushNotification("call", "Incoming ${ct.name.lowercase()} call", "From $senderName", from)
                    NotificationHelper.startCallRingtone(context)
                    if (!connectionManager.isAppInForeground) {
                        NotificationHelper.postIncomingCallNotification(
                            context,
                            callId.hashCode(),
                            "Incoming ${ct.name.lowercase()} call",
                            "From $senderName"
                        )
                    }
                }
            }

            "screen_share_invite" -> {
                val callId = pkt.payload.optString("callId", UUID.randomUUID().toString())
                val isNew = webRtcEngine.onIncomingScreenShareInvite(from, senderName, callId)
                if (isNew) {
                    pushNotification("screen", "Screen Share Request", "$senderName wants to share their screen.", from)
                    NotificationHelper.postAlert(
                        context,
                        NotificationHelper.CHANNEL_MESSAGES,
                        callId.hashCode(),
                        "Screen Share Request",
                        "$senderName wants to share their screen. Tap to Approve or Decline.",
                        playBell = true
                    )
                }
            }

            "profile_sync" -> {
                val p = pkt.payload
                val peerId = p.optString("peerId", from)
                savePeerAvatarFromB64(peerId, p.optString("avatarB64"))
                val newName = p.optString("displayName")
                if (newName.isNotBlank()) {
                    db.contactDao().getById(peerId)?.let { c ->
                        db.contactDao().upsert(c.copy(displayName = newName))
                    }
                }
            }

            "call_ringing" -> {
                webRtcEngine.onRemoteRinging(pkt.payload.optString("callId"))
            }

            "call_accept", "screen_share_accept" -> {
                webRtcEngine.onRemoteCallAccepted(pkt.payload.optString("callId"))
            }

            "call_reject" -> {
                val reason = pkt.payload.optString("reason", "REJECTED")
                NotificationHelper.stopCallRingtone(context)
                if (reason == "GLARE_YIELD") {
                    // Handled automatically by tie-break logic
                    return
                }
                if (reason == "BUSY") {
                    NotificationHelper.playBusyTone(context)
                    webRtcEngine.markCallBusy("$senderName is Busy")
                } else {
                    webRtcEngine.cleanupCall()
                }
            }

            "call_hangup", "screen_share_revoke" -> {
                NotificationHelper.stopCallRingtone(context)
                webRtcEngine.cleanupCall()
            }

            "rtc_offer" -> {
                val sdp = pkt.payload.optString("sdp")
                if (sdp.isNotBlank()) {
                    runCatching {
                        webRtcEngine.handleRemoteOffer(
                            from,
                            sdp,
                            pkt.payload.optBoolean("dataOnly", false)
                        )
                    }
                }
            }

            "rtc_answer" -> {
                val sdp = pkt.payload.optString("sdp")
                if (sdp.isNotBlank()) {
                    runCatching {
                        webRtcEngine.handleRemoteAnswer(
                            sdp,
                            from,
                            pkt.payload.optBoolean("dataOnly", false),
                            pkt.payload.optString("callId", "")
                        )
                    }
                }
            }

            "rtc_ice_candidate" -> {
                val candidate = pkt.payload.optString("candidate")
                if (candidate.isNotBlank()) {
                    runCatching {
                        webRtcEngine.handleRemoteIceCandidate(
                            pkt.payload.optString("sdpMid", ""),
                            pkt.payload.optInt("sdpMLineIndex", 0),
                            candidate,
                            from,
                            pkt.payload.optBoolean("dataOnly", false),
                            pkt.payload.optString("callId", "")
                        )
                    }
                }
            }

            "location_update" -> {
                locationManager.onRemoteLocationUpdate(from, senderName, pkt.payload)
                upsertIncomingLocationMessage(from, senderName, pkt.payload, active = true)
            }

            "location_stop" -> {
                locationManager.onRemoteLocationStopped(from)
                upsertIncomingLocationMessage(from, senderName, pkt.payload, active = false)
            }

            "temp_video_invite" -> {
                val me = crypto.getOrCreateIdentity().peerId
                tempVideoManager.onIncomingTempVideoInvite(from, me, pkt.payload)
                val sessId = pkt.payload.optString("sessionId")
                val vTitle = pkt.payload.optString("title", "Video Stream")
                val convId = conversationIdForPeer(from)
                db.messageDao().upsert(
                    MessageEntity(
                        messageId = "vstream_$sessId",
                        conversationId = convId,
                        senderPeerId = from,
                        senderName = senderName,
                        msgType = MessageType.TEXT.name,
                        body = "[VIDEO_STREAM:$sessId] $vTitle",
                        mediaPath = null,
                        mediaMime = null,
                        mediaSizeBytes = 0,
                        replyToId = null,
                        replyPreview = null,
                        reactionsJson = "{}",
                        status = MessageStatus.DELIVERED.name,
                        isIncoming = true,
                        isEdited = false,
                        isDeleted = false,
                        isPinned = false,
                        timestampMs = System.currentTimeMillis()
                    )
                )
                _incomingMessagePopup.tryEmit(Triple(from, senderName, "Video Stream: $vTitle"))
                pushNotification("video", "Video Stream from $senderName", vTitle, from)
                NotificationHelper.postAlert(
                    context,
                    NotificationHelper.CHANNEL_MESSAGES,
                    sessId.hashCode(),
                    "Video Stream from $senderName",
                    "$vTitle — Tap to Watch",
                    playBell = true,
                    navigateTo = "temp_video"
                )
            }

            "temp_video_revoke" -> {
                tempVideoManager.onRemoteRevoked(pkt.payload.getString("sessionId"))
            }

            "encrypted_file_offer" -> {
                scope.launch {
                    handleIncomingEncryptedFileOffer(from, senderName, pkt.payload)
                }
            }
        }
    }

    private suspend fun handleLocalTransportEvent(ev: LocalTransportEvent) {
        when (ev) {
            is LocalTransportEvent.FrameReceived -> {
                val j = ev.json
                when (j.optString("type")) {
                    "local_pairing_hello", "pairing_request_auto" -> {
                        savePeerAvatarFromB64(ev.fromPeerId, j.optString("avatarB64"))
                        val existing = db.contactDao().getById(ev.fromPeerId)
                        val name = j.optString("displayName", "Local Peer")
                        val isAlreadyApproved = existing?.pairingStatus == PairingStatus.APPROVED.name
                        val isMutualOutbound = existing?.pairingStatus == PairingStatus.PENDING_OUTBOUND.name
                        val nextStatus = when {
                            isAlreadyApproved || isMutualOutbound -> PairingStatus.APPROVED
                            else -> PairingStatus.PENDING_INCOMING
                        }
                        saveDirectLocalPairing(
                            peerId = ev.fromPeerId,
                            username = j.optString("username", ev.fromPeerId),
                            displayName = name,
                            edPub = j.getString("ed25519PublicKey"),
                            xPub = j.getString("x25519PublicKey"),
                            status = nextStatus
                        )
                        if (isAlreadyApproved || isMutualOutbound) {
                            val me = crypto.getOrCreateIdentity()
                            val settings = settingsStore.current()
                            val approvePayload = JSONObject().apply {
                                put("type", "pairing_approved_auto")
                                put("peerId", me.peerId)
                                put("username", settings.username.ifBlank { me.peerId.take(10) })
                                put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                                put("x25519PublicKey", me.x25519PublicKeyB64)
                            }
                            lanEngine.discoveredPeers.value[ev.fromPeerId]?.let { lp ->
                                lanEngine.sendFrameToLocalPeer(lp, approvePayload)
                            }
                            if (btEngine.connectedPeers.value.containsKey(ev.fromPeerId)) {
                                btEngine.sendFrameToPeer(ev.fromPeerId, approvePayload)
                            }
                        } else if (nextStatus == PairingStatus.PENDING_INCOMING) {
                            db.contactDao().getById(ev.fromPeerId)?.let { c ->
                                _incomingPairingRequest.value = c
                            }
                            NotificationHelper.postAlert(
                                context,
                                NotificationHelper.CHANNEL_MESSAGES,
                                ev.fromPeerId.hashCode(),
                                "New Friend Request",
                                "$name wants to connect and share files with you.",
                                playBell = true
                            )
                        }
                        connectionManager.evaluateAllRoutes()
                    }

                    "profile_sync" -> {
                        savePeerAvatarFromB64(ev.fromPeerId, j.optString("avatarB64"))
                    }
                    "web_server_announce" -> {
                        val hostPeerId = j.optString("hostPeerId", ev.fromPeerId)
                        val info = RelayedWebServerInfo(
                            hostPeerId = hostPeerId,
                            hostName = j.optString("hostName", "PC Web Server"),
                            securityPin = j.optString("securityPin"),
                            serverUrl = j.optString("serverUrl"),
                            publicCommUrl = j.optString("publicCommUrl")
                        )
                        _relayedWebServers.value = (_relayedWebServers.value.filterNot { it.hostPeerId == hostPeerId } + info)
                    }
                    "pair_by_code_request" -> {
                        val submitted = j.optString("code")
                        val active = _activeSixDigitCode.value
                        val originId = j.optString("originPeerId", ev.fromPeerId)
                        val hops = j.optInt("relayHops", 0)
                        val myUsername = settingsStore.current().username.trim()
                        val isUsernameMatch = myUsername.isNotBlank() && submitted.equals("user_${myUsername.lowercase()}", ignoreCase = true)
                        val isWebPinMatch = hotspotApkServer?.state?.value?.let { it.active && it.securityPin == submitted } == true
                        if ((active != null && active.first == submitted && System.currentTimeMillis() <= active.second) || isUsernameMatch || isWebPinMatch) {
                            val reqPeerId = j.optString("peerId", originId)
                            savePeerAvatarFromB64(reqPeerId, j.optString("avatarB64"))
                            val reqName = j.optString("displayName", reqPeerId.take(10))
                            val existing = db.contactDao().getById(reqPeerId)
                            val nextStatus = if (existing?.pairingStatus == PairingStatus.APPROVED.name) PairingStatus.APPROVED else PairingStatus.PENDING_INCOMING
                            saveDirectLocalPairing(
                                peerId = reqPeerId,
                                username = j.optString("username", reqPeerId.take(10)),
                                displayName = reqName,
                                edPub = j.optString("ed25519PublicKey"),
                                xPub = j.optString("x25519PublicKey"),
                                status = nextStatus
                            )
                            val me = crypto.getOrCreateIdentity()
                            val settings = settingsStore.current()
                            val acceptFrame = JSONObject().apply {
                                put("type", "pair_by_code_accept")
                                put("targetPeerId", reqPeerId)
                                put("peerId", me.peerId)
                                put("username", settings.username.ifBlank { me.peerId.take(10) })
                                put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                                put("x25519PublicKey", me.x25519PublicKeyB64)
                                buildAvatarThumbnailB64()?.let { put("avatarB64", it) }
                            }
                            btEngine.sendFrameToPeer(ev.fromPeerId, acceptFrame)
                            if (nextStatus == PairingStatus.PENDING_INCOMING) {
                                db.contactDao().getById(reqPeerId)?.let { c -> _incomingPairingRequest.value = c }
                                pushNotification("pairing", "Friend Request", "$reqName wants to connect with you.", reqPeerId)
                            }
                            connectionManager.evaluateAllRoutes()
                        } else if (hops < 2) {
                            // Relay BT pairing request to LAN/WAN peers!
                            val meId = crypto.getOrCreateIdentity().peerId
                            val relayed = JSONObject(j.toString()).apply {
                                put("relayHops", hops + 1)
                                if (optString("relayViaPeerId").isBlank()) {
                                    put("relayViaPeerId", meId)
                                }
                            }
                            lanEngine.pairByCodeLocally(submitted)?.let { lp ->
                                lanEngine.sendFrameToLocalPeer(lp, relayed)
                            }
                            if (signaling.wanRelay.connected.value) {
                                signaling.wanRelay.publishToCode(submitted, relayed)
                            }
                        }
                    }
                    "pair_by_code_accept" -> {
                        val targetId = j.optString("targetPeerId")
                        val me = crypto.getOrCreateIdentity().peerId
                        if (targetId.isNotBlank() && targetId != me && btEngine.connectedPeers.value.containsKey(targetId)) {
                            btEngine.sendFrameToPeer(targetId, j)
                        } else {
                            val peerId = j.optString("peerId", ev.fromPeerId)
                            savePeerAvatarFromB64(peerId, j.optString("avatarB64"))
                            val name = j.optString("displayName", peerId.take(10))
                            val existing = db.contactDao().getById(peerId)
                            val status = if (existing?.pairingStatus == PairingStatus.APPROVED.name) PairingStatus.APPROVED else PairingStatus.PENDING_OUTBOUND
                            saveDirectLocalPairing(
                                peerId = peerId,
                                username = j.optString("username", peerId.take(10)),
                                displayName = name,
                                edPub = j.optString("ed25519PublicKey"),
                                xPub = j.optString("x25519PublicKey"),
                                status = status
                            )
                            connectionManager.evaluateAllRoutes()
                            pendingCodePairingDeferred?.complete(Result.success("Friend request sent to $name via Bluetooth Relay!"))
                        }
                    }

                    "pairing_approved_auto" -> {
                        saveDirectLocalPairing(
                            peerId = ev.fromPeerId,
                            username = j.optString("username", ev.fromPeerId),
                            displayName = j.optString("displayName", "Local Peer"),
                            edPub = j.getString("ed25519PublicKey"),
                            xPub = j.getString("x25519PublicKey"),
                            status = PairingStatus.APPROVED
                        )
                        connectionManager.evaluateAllRoutes()
                    }

                    "pairing_rejected" -> {
                        db.contactDao().deleteById(ev.fromPeerId)
                    }

                    "pairing_revoked_direct" -> {
                        db.contactDao().getById(ev.fromPeerId)?.let { c ->
                            db.contactDao().upsert(c.copy(pairingStatus = PairingStatus.REVOKED.name, connectionType = ConnectionType.OFFLINE.name))
                        }
                    }

                    "group_sync" -> {
                        ingestGroupSync(j)
                    }

                    "group_message" -> {
                        ingestGroupMessage(ev.fromPeerId, j)
                    }

                    "group_file_notice" -> {
                        handleGroupFileNotice(ev.fromPeerId, j)
                    }

                    "chat_envelope" -> {
                        ingestIncomingEnvelope(ev.fromPeerId, null, j)
                    }

                    "receipt" -> {
                        val msgId = j.optString("messageId")
                        val status = j.optString("status", "DELIVERED")
                        val idsArray = j.optJSONArray("messageIds")
                        if (idsArray != null) {
                            for (i in 0 until idsArray.length()) {
                                val id = idsArray.optString(i)
                                if (id.isNotBlank()) db.messageDao().updateStatus(id, status)
                            }
                        }
                        if (msgId.isNotBlank()) db.messageDao().updateStatus(msgId, status)
                    }

                    "hs_media_ready", "hs_audio", "hs_video" -> {
                        webRtcEngine.onHotspotMediaFrame(ev.fromPeerId, j)
                    }

                    "call_invite", "screen_share_invite", "call_accept", "screen_share_accept", "call_ringing",
                    "call_reject", "call_hangup", "screen_share_revoke",
                    "temp_video_invite", "temp_video_revoke", "message_delete",
                    "rtc_offer", "rtc_answer", "rtc_ice_candidate" -> {
                        val innerPayload = j.optJSONObject("payload") ?: j
                        handleSignalPacket(
                            SignalPacket(
                                type = j.getString("type"),
                                id = null,
                                fromPeerId = ev.fromPeerId,
                                targetPeerId = null,
                                groupId = null,
                                timestamp = System.currentTimeMillis(),
                                payload = innerPayload
                            )
                        )
                    }

                    "typing" -> {
                        if (j.optBoolean("typing")) {
                            _typingPeers.value = _typingPeers.value + (ev.fromPeerId to System.currentTimeMillis())
                        } else {
                            _typingPeers.value = _typingPeers.value - ev.fromPeerId
                        }
                    }

                    "location_update" -> {
                        val name = db.contactDao().getById(ev.fromPeerId)?.displayName ?: ev.fromPeerId
                        val payload = j.optJSONObject("payload") ?: j
                        locationManager.onRemoteLocationUpdate(ev.fromPeerId, name, payload)
                        upsertIncomingLocationMessage(ev.fromPeerId, name, payload, active = true)
                    }

                    "location_stop" -> {
                        val name = db.contactDao().getById(ev.fromPeerId)?.displayName ?: ev.fromPeerId
                        val payload = j.optJSONObject("payload") ?: j
                        locationManager.onRemoteLocationStopped(ev.fromPeerId)
                        upsertIncomingLocationMessage(ev.fromPeerId, name, payload, active = false)
                    }
                }
            }

            is LocalTransportEvent.FileChunkProgress -> {
                val senderName = db.contactDao().getById(ev.peerId)?.displayName ?: ev.peerId.take(10)
                val completed = ev.completedFile
                db.fileTransferDao().upsert(
                    FileTransferEntity(
                        transferId = ev.transferId,
                        peerId = ev.peerId,
                        peerName = senderName,
                        fileName = ev.fileName,
                        filePath = completed?.absolutePath ?: "",
                        mimeType = ev.mimeType,
                        totalBytes = ev.totalBytes,
                        transferredBytes = ev.transferredBytes,
                        sha256 = ev.sha256,
                        direction = TransferDirection.INCOMING.name,
                        status = if (completed != null) TransferStatus.COMPLETED.name else TransferStatus.TRANSFERRING.name,
                        transportRoute = if (lanEngine.isHotspotInterfaceActive()) ConnectionType.HOTSPOT.name else ConnectionType.LAN.name,
                        speedBytesPerSec = ev.speedBytesPerSec,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )

                val msgId = "file_${ev.transferId}"
                val convId = conversationIdForPeer(ev.peerId)
                val chatType = messageTypeForMedia(ev.fileName, ev.mimeType)
                val isVisual = chatType == MessageType.IMAGE || chatType == MessageType.VIDEO
                val displayBody = if (chatType == MessageType.VOICE) "Voice Note" else if (isVisual) "" else ev.fileName
                val existingMsg = db.messageDao().getById(msgId)
                if (existingMsg == null && completed == null) {
                    db.messageDao().upsert(
                        MessageEntity(
                            messageId = msgId,
                            conversationId = convId,
                            senderPeerId = ev.peerId,
                            senderName = senderName,
                            msgType = chatType.name,
                            body = displayBody,
                            mediaPath = null,
                            mediaMime = ev.mimeType,
                            mediaSizeBytes = ev.totalBytes,
                            replyToId = null,
                            replyPreview = null,
                            reactionsJson = "{}",
                            status = "RECEIVING",
                            isIncoming = true,
                            isEdited = false,
                            isDeleted = false,
                            isPinned = false,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }

                if (completed != null) {
                    val reg = receivedFileManager.registerReceivedFile(
                        file = completed,
                        declaredMime = ev.mimeType,
                        senderPeerId = ev.peerId,
                        senderName = senderName,
                        sha256 = ev.sha256
                    )
                    insertIncomingMediaChatMessage(
                        transferId = ev.transferId,
                        peerId = ev.peerId,
                        senderName = senderName,
                        file = File(reg.filePath),
                        mimeType = reg.mimeType
                    )
                    NotificationHelper.postAlert(
                        context,
                        NotificationHelper.CHANNEL_MESSAGES,
                        ev.transferId.hashCode(),
                        "File received from $senderName",
                        ev.fileName,
                        playBell = true
                    )
                }
            }
        }
    }

    private data class IncomingBinaryFileState(
        val meta: JSONObject,
        val partFile: File,
        val fos: java.io.BufferedOutputStream,
        val digest: java.security.MessageDigest,
        val startedAtMs: Long,
        var receivedBytes: Long = 0L,
        var lastUiUpdateMs: Long = 0L
    )

    private val dcBinaryFiles = mutableMapOf<String, IncomingBinaryFileState>()

    private suspend fun handleWebRtcDataChannelBytes(peerId: String, bytes: ByteArray) {
        if (bytes.size >= 4) {
            val bb = java.nio.ByteBuffer.wrap(bytes)
            val headerLen = bb.getInt()
            if (headerLen in 10..(bytes.size - 4) && bytes[4] == '{'.code.toByte()) {
                val headerStr = String(bytes, 4, headerLen, Charsets.UTF_8)
                val header = runCatching { JSONObject(headerStr) }.getOrNull()
                if (header != null && header.optString("type").startsWith("dc_bin_")) {
                    val payloadOffset = 4 + headerLen
                    val payloadLen = bytes.size - payloadOffset
                    handleBinaryDcFrame(peerId, header, bytes, payloadOffset, payloadLen)
                    return
                }
            }
        }
        val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (json.optString("type")) {
            "chat_envelope" -> ingestIncomingEnvelope(peerId, null, json)
            "message_delete" -> {
                val delId = json.optString("messageId")
                if (delId.isNotBlank()) {
                    val msg = db.messageDao().getById(delId)
                    msg?.mediaPath?.let { p -> runCatching { java.io.File(p).delete() } }
                    db.messageDao().softDelete(delId)
                }
            }
            "receipt" -> {
                val rMsgId = json.optString("messageId")
                val rStatus = json.optString("status", "DELIVERED")
                val idsArray = json.optJSONArray("messageIds")
                if (idsArray != null) {
                    for (i in 0 until idsArray.length()) {
                        val id = idsArray.optString(i)
                        if (id.isNotBlank()) db.messageDao().updateStatus(id, rStatus)
                    }
                }
                if (rMsgId.isNotBlank()) db.messageDao().updateStatus(rMsgId, rStatus)
            }
            "dc_ping" -> {
                val pong = JSONObject()
                    .put("type", "dc_pong")
                    .put("sentAtMs", json.optLong("sentAtMs", System.currentTimeMillis()))
                webRtcEngine.sendDataChannelBytes(pong.toString().toByteArray(Charsets.UTF_8))
                connectionManager.updateWebRtcRoute(peerId, ConnectionType.DIRECT_P2P, null)
            }
            "dc_pong" -> {
                val sentAt = json.optLong("sentAtMs", 0L)
                val rtt = if (sentAt > 0L) (System.currentTimeMillis() - sentAt).toInt().coerceIn(1, 5000) else 30
                connectionManager.updateWebRtcRoute(peerId, ConnectionType.DIRECT_P2P, rtt)
            }
        }
    }

    private suspend fun handleBluetoothEvent(ev: com.sharyar.pulseshare.network.BtTransportEvent) {
        when (ev) {
            is com.sharyar.pulseshare.network.BtTransportEvent.WifiHandshakeReceived -> {
                scope.launch {
                    for (ep in ev.endpoints) {
                        val parts = ep.split(":")
                        if (parts.size == 2) {
                            val host = parts[0]
                            val port = parts[1].toIntOrNull() ?: continue
                            lanEngine.probeSingleHost(host, port)?.let { discovered ->
                                lanEngine.registerDiscoveredPeer(discovered)
                                connectionManager.evaluateAllRoutes()
                            }
                        }
                    }
                }
            }
            is com.sharyar.pulseshare.network.BtTransportEvent.FileChunkProgress -> {
                val senderName = db.contactDao().getById(ev.peerId)?.displayName ?: ev.peerId.take(10)
                val completed = ev.completedFile
                db.fileTransferDao().upsert(
                    FileTransferEntity(
                        transferId = ev.transferId,
                        peerId = ev.peerId,
                        peerName = senderName,
                        fileName = ev.fileName,
                        filePath = completed?.absolutePath ?: "",
                        mimeType = ev.mimeType,
                        totalBytes = ev.totalBytes,
                        transferredBytes = ev.transferredBytes,
                        sha256 = ev.sha256,
                        direction = TransferDirection.INCOMING.name,
                        status = if (completed != null) TransferStatus.COMPLETED.name else TransferStatus.TRANSFERRING.name,
                        transportRoute = ConnectionType.BLUETOOTH.name,
                        speedBytesPerSec = ev.speedBytesPerSec,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )

                val msgId = "file_${ev.transferId}"
                val convId = conversationIdForPeer(ev.peerId)
                val chatType = messageTypeForMedia(ev.fileName, ev.mimeType)
                val isVisual = chatType == MessageType.IMAGE || chatType == MessageType.VIDEO
                val displayBody = if (chatType == MessageType.VOICE) "Voice Note" else if (isVisual) "" else ev.fileName
                val existingMsg = db.messageDao().getById(msgId)
                if (existingMsg == null && completed == null) {
                    db.messageDao().upsert(
                        MessageEntity(
                            messageId = msgId,
                            conversationId = convId,
                            senderPeerId = ev.peerId,
                            senderName = senderName,
                            msgType = chatType.name,
                            body = displayBody,
                            mediaPath = null,
                            mediaMime = ev.mimeType,
                            mediaSizeBytes = ev.totalBytes,
                            replyToId = null,
                            replyPreview = null,
                            reactionsJson = "{}",
                            status = "RECEIVING",
                            isIncoming = true,
                            isEdited = false,
                            isDeleted = false,
                            isPinned = false,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }

                if (completed != null) {
                    val reg = receivedFileManager.registerReceivedFile(
                        file = completed,
                        declaredMime = ev.mimeType,
                        senderPeerId = ev.peerId,
                        senderName = senderName,
                        sha256 = ev.sha256
                    )
                    insertIncomingMediaChatMessage(
                        transferId = ev.transferId,
                        peerId = ev.peerId,
                        senderName = senderName,
                        file = File(reg.filePath),
                        mimeType = reg.mimeType
                    )
                    NotificationHelper.postAlert(
                        context,
                        NotificationHelper.CHANNEL_MESSAGES,
                        ev.transferId.hashCode(),
                        "Bluetooth file received from $senderName",
                        ev.fileName,
                        playBell = true
                    )
                }
            }
            is com.sharyar.pulseshare.network.BtTransportEvent.FrameReceived -> {
                val j = ev.json
                when (j.optString("type")) {
                    "bt_hello" -> {
                        savePeerAvatarFromB64(ev.fromPeerId, j.optString("avatarB64"))
                        val existing = db.contactDao().getById(ev.fromPeerId)
                        val name = j.optString("displayName", "Bluetooth Peer")
                        val status = if (existing?.pairingStatus == PairingStatus.APPROVED.name) {
                            PairingStatus.APPROVED
                        } else {
                            PairingStatus.APPROVED // Bluetooth-paired devices are physically paired at OS level
                        }
                        saveDirectLocalPairing(
                            peerId = ev.fromPeerId,
                            username = j.optString("username", ev.fromPeerId.take(10)),
                            displayName = name,
                            edPub = j.optString("ed25519PublicKey"),
                            xPub = j.optString("x25519PublicKey"),
                            status = status
                        )
                        connectionManager.evaluateAllRoutes()
                    }
                    "profile_sync" -> {
                        savePeerAvatarFromB64(ev.fromPeerId, j.optString("avatarB64"))
                    }
                    "web_server_announce" -> {
                        val hostPeerId = j.optString("hostPeerId", ev.fromPeerId)
                        val info = RelayedWebServerInfo(
                            hostPeerId = hostPeerId,
                            hostName = j.optString("hostName", "PC Web Server"),
                            securityPin = j.optString("securityPin"),
                            serverUrl = j.optString("serverUrl"),
                            publicCommUrl = j.optString("publicCommUrl")
                        )
                        _relayedWebServers.value = (_relayedWebServers.value.filterNot { it.hostPeerId == hostPeerId } + info)
                    }
                    "pair_by_code_request" -> {
                        val submitted = j.optString("code")
                        val active = _activeSixDigitCode.value
                        val originId = j.optString("originPeerId", ev.fromPeerId)
                        val hops = j.optInt("relayHops", 0)
                        val myUsername = settingsStore.current().username.trim()
                        val isUsernameMatch = myUsername.isNotBlank() && submitted.equals("user_${myUsername.lowercase()}", ignoreCase = true)
                        val isWebPinMatch = hotspotApkServer?.state?.value?.let { it.active && it.securityPin == submitted } == true
                        if ((active != null && active.first == submitted && System.currentTimeMillis() <= active.second) || isUsernameMatch || isWebPinMatch) {
                            val reqPeerId = j.optString("peerId", originId)
                            savePeerAvatarFromB64(reqPeerId, j.optString("avatarB64"))
                            val reqName = j.optString("displayName", reqPeerId.take(10))
                            val existing = db.contactDao().getById(reqPeerId)
                            val nextStatus = if (existing?.pairingStatus == PairingStatus.APPROVED.name) PairingStatus.APPROVED else PairingStatus.PENDING_INCOMING
                            saveDirectLocalPairing(
                                peerId = reqPeerId,
                                username = j.optString("username", reqPeerId.take(10)),
                                displayName = reqName,
                                edPub = j.optString("ed25519PublicKey"),
                                xPub = j.optString("x25519PublicKey"),
                                status = nextStatus
                            )
                            val me = crypto.getOrCreateIdentity()
                            val settings = settingsStore.current()
                            val acceptFrame = JSONObject().apply {
                                put("type", "pair_by_code_accept")
                                put("targetPeerId", reqPeerId)
                                put("peerId", me.peerId)
                                put("username", settings.username.ifBlank { me.peerId.take(10) })
                                put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                                put("x25519PublicKey", me.x25519PublicKeyB64)
                                buildAvatarThumbnailB64()?.let { put("avatarB64", it) }
                            }
                            btEngine.sendFrameToPeer(ev.fromPeerId, acceptFrame)
                            if (nextStatus == PairingStatus.PENDING_INCOMING) {
                                db.contactDao().getById(reqPeerId)?.let { c -> _incomingPairingRequest.value = c }
                                pushNotification("pairing", "Friend Request", "$reqName wants to connect with you.", reqPeerId)
                            }
                            connectionManager.evaluateAllRoutes()
                        } else if (hops < 2) {
                            // Relay BT pairing request to LAN/WAN peers!
                            val meId = crypto.getOrCreateIdentity().peerId
                            val relayed = JSONObject(j.toString()).apply {
                                put("relayHops", hops + 1)
                                if (optString("relayViaPeerId").isBlank()) {
                                    put("relayViaPeerId", meId)
                                }
                            }
                            lanEngine.pairByCodeLocally(submitted)?.let { lp ->
                                lanEngine.sendFrameToLocalPeer(lp, relayed)
                            }
                            if (signaling.wanRelay.connected.value) {
                                signaling.wanRelay.publishToCode(submitted, relayed)
                            }
                        }
                    }
                    "pair_by_code_accept" -> {
                        val targetId = j.optString("targetPeerId")
                        val me = crypto.getOrCreateIdentity().peerId
                        if (targetId.isNotBlank() && targetId != me && btEngine.connectedPeers.value.containsKey(targetId)) {
                            btEngine.sendFrameToPeer(targetId, j)
                        } else {
                            val peerId = j.optString("peerId", ev.fromPeerId)
                            savePeerAvatarFromB64(peerId, j.optString("avatarB64"))
                            val name = j.optString("displayName", peerId.take(10))
                            val existing = db.contactDao().getById(peerId)
                            val status = if (existing?.pairingStatus == PairingStatus.APPROVED.name) PairingStatus.APPROVED else PairingStatus.PENDING_OUTBOUND
                            saveDirectLocalPairing(
                                peerId = peerId,
                                username = j.optString("username", peerId.take(10)),
                                displayName = name,
                                edPub = j.optString("ed25519PublicKey"),
                                xPub = j.optString("x25519PublicKey"),
                                status = status
                            )
                            connectionManager.evaluateAllRoutes()
                            pendingCodePairingDeferred?.complete(Result.success("Friend request sent to $name via Bluetooth Relay!"))
                        }
                    }
                    "temp_video_invite" -> {
                        val inner = j.optJSONObject("payload") ?: j
                        handleSignalPacket(
                            SignalPacket(
                                type = "temp_video_invite",
                                id = null,
                                fromPeerId = ev.fromPeerId,
                                targetPeerId = null,
                                groupId = null,
                                timestamp = System.currentTimeMillis(),
                                payload = inner
                            )
                        )
                    }
                    "bt_bridge_status" -> {
                        connectionManager.setBtWanBridgeActive(j.optBoolean("wanOnline", false))
                        connectionManager.evaluateAllRoutes()
                    }
                    "group_sync" -> ingestGroupSync(j)
                    "group_message" -> ingestGroupMessage(ev.fromPeerId, j)
                    "group_file_notice" -> handleGroupFileNotice(ev.fromPeerId, j)
                    "chat_envelope" -> {
                        val targetPeer = j.optString("targetPeerId")
                        val myId = crypto.getOrCreateIdentity().peerId
                        if (targetPeer.isNotBlank() && targetPeer != myId) {
                            relayPacketToTarget(targetPeer, j)
                        } else {
                            ingestIncomingEnvelope(ev.fromPeerId, null, j)
                        }
                    }
                    "message_delete" -> {
                        val delId = j.optString("messageId")
                        if (delId.isNotBlank()) {
                            val msg = db.messageDao().getById(delId)
                            msg?.mediaPath?.let { p -> runCatching { java.io.File(p).delete() } }
                            db.messageDao().softDelete(delId)
                        }
                    }
                    "receipt" -> {
                        val msgId = j.optString("messageId")
                        val status = j.optString("status", "DELIVERED")
                        val idsArray = j.optJSONArray("messageIds")
                        if (idsArray != null) {
                            for (i in 0 until idsArray.length()) {
                                val id = idsArray.optString(i)
                                if (id.isNotBlank()) db.messageDao().updateStatus(id, status)
                            }
                        }
                        if (msgId.isNotBlank()) db.messageDao().updateStatus(msgId, status)
                    }
                    "typing" -> {
                        if (j.optBoolean("typing")) {
                            _typingPeers.value = _typingPeers.value + (ev.fromPeerId to System.currentTimeMillis())
                        } else {
                            _typingPeers.value = _typingPeers.value - ev.fromPeerId
                        }
                    }
                    "location_update" -> {
                        val name = db.contactDao().getById(ev.fromPeerId)?.displayName ?: ev.fromPeerId
                        val payload = j.optJSONObject("payload") ?: j
                        locationManager.onRemoteLocationUpdate(ev.fromPeerId, name, payload)
                        upsertIncomingLocationMessage(ev.fromPeerId, name, payload, active = true)
                    }
                    "location_stop" -> {
                        val name = db.contactDao().getById(ev.fromPeerId)?.displayName ?: ev.fromPeerId
                        val payload = j.optJSONObject("payload") ?: j
                        locationManager.onRemoteLocationStopped(ev.fromPeerId)
                        upsertIncomingLocationMessage(ev.fromPeerId, name, payload, active = false)
                    }
                }
            }
        }
    }

    private suspend fun handleBinaryDcFrame(
        peerId: String,
        header: JSONObject,
        bytes: ByteArray,
        offset: Int,
        len: Int
    ) {
        val tid = header.getString("transferId")
        val senderName = db.contactDao().getById(peerId)?.displayName ?: peerId.take(10)
        when (header.getString("type")) {
            "dc_bin_start" -> {
                dcBinaryFiles.remove(tid)?.let { prev -> runCatching { prev.fos.close() } }
                val fileName = receivedFileManager.sanitizeFileName(header.optString("fileName", "file_$tid"))
                val partFile = File(receivedFileManager.receivedDir(), "$tid.part")
                val state = IncomingBinaryFileState(
                    meta = header,
                    partFile = partFile,
                    fos = java.io.BufferedOutputStream(FileOutputStream(partFile), 256 * 1024),
                    digest = java.security.MessageDigest.getInstance("SHA-256"),
                    startedAtMs = System.currentTimeMillis()
                )
                dcBinaryFiles[tid] = state
                db.fileTransferDao().upsert(
                    FileTransferEntity(
                        transferId = tid,
                        peerId = peerId,
                        peerName = senderName,
                        fileName = fileName,
                        filePath = partFile.absolutePath,
                        mimeType = header.optString("mimeType", "application/octet-stream"),
                        totalBytes = header.optLong("totalBytes"),
                        transferredBytes = 0L,
                        sha256 = header.getString("sha256"),
                        direction = TransferDirection.INCOMING.name,
                        status = TransferStatus.TRANSFERRING.name,
                        transportRoute = ConnectionType.DIRECT_P2P.name,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }

            "dc_bin_chunk" -> {
                val st = dcBinaryFiles[tid] ?: return
                if (len > 0) {
                    st.fos.write(bytes, offset, len)
                    st.digest.update(bytes, offset, len)
                    st.receivedBytes += len
                }
                val now = System.currentTimeMillis()
                if (now - st.lastUiUpdateMs > 400) {
                    st.lastUiUpdateMs = now
                    val sec = ((now - st.startedAtMs).coerceAtLeast(1L)) / 1000.0
                    val bps = (st.receivedBytes / sec).toLong()
                    db.fileTransferDao().getById(tid)?.let { cur ->
                        db.fileTransferDao().upsert(
                            cur.copy(transferredBytes = st.receivedBytes, speedBytesPerSec = bps, updatedAtMs = now)
                        )
                    }
                }
            }

            "dc_bin_end" -> {
                val st = dcBinaryFiles.remove(tid) ?: return
                st.fos.flush()
                st.fos.close()
                val actualSha = st.digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha = st.meta.getString("sha256")
                val fileName = receivedFileManager.sanitizeFileName(st.meta.getString("fileName"))
                if (actualSha.equals(expectedSha, ignoreCase = true)) {
                    val dest = File(receivedFileManager.receivedDir(), fileName)
                    st.partFile.renameTo(dest)
                    val sec = ((System.currentTimeMillis() - st.startedAtMs).coerceAtLeast(1L)) / 1000.0
                    val bps = (st.receivedBytes / sec).toLong()
                    db.fileTransferDao().getById(tid)?.let { cur ->
                        db.fileTransferDao().upsert(
                            cur.copy(
                                filePath = dest.absolutePath,
                                transferredBytes = st.receivedBytes,
                                speedBytesPerSec = bps,
                                status = TransferStatus.COMPLETED.name,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                    val reg = receivedFileManager.registerReceivedFile(
                        file = dest,
                        declaredMime = st.meta.optString("mimeType"),
                        senderPeerId = peerId,
                        senderName = senderName,
                        sha256 = actualSha
                    )
                    insertIncomingMediaChatMessage(
                        transferId = tid,
                        peerId = peerId,
                        senderName = senderName,
                        file = File(reg.filePath),
                        mimeType = reg.mimeType
                    )
                    NotificationHelper.postAlert(
                        context,
                        NotificationHelper.CHANNEL_MESSAGES,
                        tid.hashCode(),
                        "File received from $senderName",
                        dest.name,
                        playBell = true
                    )
                } else {
                    st.partFile.delete()
                    db.fileTransferDao().getById(tid)?.let { cur ->
                        db.fileTransferDao().upsert(cur.copy(status = TransferStatus.FAILED.name))
                    }
                }
            }
        }
    }

    private suspend fun ingestIncomingEnvelope(
        fromPeerId: String,
        groupId: String?,
        payload: JSONObject
    ) {
        val msgId = payload.getString("messageId")
        val firstSeen = synchronized(seenEnvelopeIds) {
            val added = seenEnvelopeIds.add(msgId)
            if (seenEnvelopeIds.size > 512) {
                seenEnvelopeIds.iterator().let { it.next(); it.remove() }
            }
            added
        }
        if (!firstSeen || db.messageDao().getById(msgId) != null) {
            // Already processed (e.g. duplicate delivery over LAN + multi-broker WAN)
            return
        }

        val myId = crypto.getOrCreateIdentity().peerId
        val targetPeer = payload.optString("targetPeerId").takeIf { it.isNotBlank() }
        if (targetPeer != null && targetPeer != myId) {
            // Hop-by-hop mesh forwarding: intermediate node relays packet to destination node
            android.util.Log.d("PulseRepository", "P2P Mesh Hop: Relaying packet $msgId to destination $targetPeer")
            scope.launch {
                relayPacketToTarget(targetPeer, payload)
            }
            return
        }
        val convId = groupId ?: conversationIdForPeer(fromPeerId)
        val msgType = payload.optString("msgType", "TEXT")
        val cipher = payload.getString("ciphertextB64")
        val nonce = payload.getString("nonceB64")
        val contact = db.contactDao().getById(fromPeerId)

        val plain = if (nonce == "GROUP_V1") {
            String(Base64.decode(cipher, Base64.NO_WRAP), Charsets.UTF_8)
        } else if (contact != null) {
            runCatching { crypto.decryptFromPeer(cipher, nonce, contact.x25519PublicKey) }
                .getOrElse { "[Decryption error]" }
        } else {
            triggerAutoReconnectFriendRequest(fromPeerId)
            "🔒 Friend request received — accept to sync & decrypt"
        }

        val senderName = contact?.displayName ?: fromPeerId.take(10)
        var resolvedBody = plain
        var resolvedMediaPath: String? = null
        var resolvedMediaMime: String? = null
        var resolvedMediaSize = 0L
        var resolvedMsgType = msgType

        if (plain.trimStart().startsWith("{")) {
            runCatching {
                val obj = JSONObject(plain)
                if (obj.optBoolean("voiceNote")) {
                    val fName = receivedFileManager.sanitizeFileName(obj.optString("fileName", "voice_${System.currentTimeMillis()}.m4a"))
                    val audioBytes = Base64.decode(obj.getString("audioB64"), Base64.NO_WRAP)
                    val dest = File(receivedFileManager.receivedDir(), fName)
                    dest.writeBytes(audioBytes)
                    val dur = obj.optInt("durationSec", 1)
                    val reg = receivedFileManager.registerReceivedFile(
                        file = dest,
                        declaredMime = obj.optString("mimeType", "audio/mp4"),
                        senderPeerId = fromPeerId,
                        senderName = senderName
                    )
                    resolvedBody = "Voice Note (${dur}s)"
                    resolvedMediaPath = reg.filePath
                    resolvedMediaMime = reg.mimeType
                    resolvedMediaSize = reg.sizeBytes
                    resolvedMsgType = MessageType.VOICE.name
                } else if (obj.optBoolean("inlineMedia")) {
                    val fName = receivedFileManager.sanitizeFileName(obj.optString("fileName", "file_${System.currentTimeMillis()}"))
                    val fileBytes = Base64.decode(obj.getString("dataB64"), Base64.NO_WRAP)
                    val dest = File(receivedFileManager.receivedDir(), fName)
                    dest.writeBytes(fileBytes)
                    val reg = receivedFileManager.registerReceivedFile(
                        file = dest,
                        declaredMime = obj.optString("mimeType", "application/octet-stream"),
                        senderPeerId = fromPeerId,
                        senderName = senderName,
                        sha256 = obj.optString("sha256").takeIf { it.isNotBlank() }
                    )
                    resolvedBody = fName
                    resolvedMediaPath = reg.filePath
                    resolvedMediaMime = reg.mimeType
                    resolvedMediaSize = reg.sizeBytes
                    resolvedMsgType = messageTypeForMedia(fName, reg.mimeType).name
                }
            }
        }

        db.messageDao().upsert(
            MessageEntity(
                messageId = msgId,
                conversationId = convId,
                senderPeerId = fromPeerId,
                senderName = senderName,
                msgType = resolvedMsgType,
                body = resolvedBody,
                mediaPath = resolvedMediaPath,
                mediaMime = resolvedMediaMime,
                mediaSizeBytes = resolvedMediaSize,
                replyToId = payload.optString("replyToId").takeIf { it.isNotBlank() && it != "null" },
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.DELIVERED.name,
                isIncoming = true,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = System.currentTimeMillis()
            )
        )

        if (contact?.isMuted != true) {
            if (groupId == null) {
                _incomingMessagePopup.tryEmit(Triple(fromPeerId, senderName, resolvedBody.take(120)))
                if (!connectionManager.isAppInForeground) {
                    com.sharyar.pulseshare.service.ChatHeadOverlayService.show(
                        context = context,
                        peerId = fromPeerId,
                        senderName = senderName,
                        preview = resolvedBody.take(100)
                    )
                }
            }
            if (!connectionManager.isAppInForeground) {
                NotificationHelper.postAlert(
                    context,
                    NotificationHelper.CHANNEL_MESSAGES,
                    msgId.hashCode(),
                    senderName,
                    resolvedBody.take(120),
                    playBell = true,
                    replyPeerId = if (groupId == null) fromPeerId else null,
                    navigateTo = if (groupId == null) "chat/$fromPeerId" else "group_chat/$groupId"
                )
            }
            val notifType = when {
                resolvedBody.contains("[VIDEO", ignoreCase = true) || resolvedBody.endsWith(".mp4", ignoreCase = true) -> "video"
                resolvedBody.startsWith("[FILE", ignoreCase = true) -> "file"
                else -> "message"
            }
            pushNotification(notifType, senderName, resolvedBody.take(100), fromPeerId)
        }

        // Always send protocol delivery ACK (double tick) over all active channels
        val receiptPayload = JSONObject().put("type", "receipt").put("messageId", msgId).put("status", "DELIVERED")
        webRtcEngine.sendDataChannelBytes(receiptPayload.toString().toByteArray(Charsets.UTF_8))
        lanEngine.discoveredPeers.value[fromPeerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(lp, receiptPayload)
        }
        if (btEngine.connectedPeers.value.containsKey(fromPeerId)) {
            btEngine.sendFrameToPeer(fromPeerId, receiptPayload)
        }
        signaling.sendSignal("receipt", targetPeerId = fromPeerId, payload = receiptPayload)
        if (settingsStore.current().signalingBaseUrl.isNotBlank()) {
            apiClient.ackMessages(listOf(msgId), "DELIVERED")
        }
    }

    private fun resolveFileNameAndMime(uri: Uri): Pair<String, String> {
        var name = "attachment_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) {
                name = c.getString(idx) ?: name
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return receivedFileManager.sanitizeFileName(name) to mime
    }

    private suspend fun relayPacketToTarget(targetPeerId: String, payload: JSONObject) {
        val hops = payload.optInt("relayHops", 0)
        if (hops >= 3) return
        // 0. Local Web Portal target bridged via this device (e.g. Bluetooth peer -> Web user)
        if (targetPeerId.startsWith("web_") && attachedHotspotServer != null) {
            val webContact = db.contactDao().getById(targetPeerId)
            if (webContact != null) {
                val senderPeerId = payload.optString("senderPeerId").ifBlank { targetPeerId }
                val senderContact = db.contactDao().getById(senderPeerId)
                val senderName = senderContact?.displayName ?: payload.optString("senderName", "Peer")
                val cipher = payload.optString("ciphertextB64")
                val nonce = payload.optString("nonceB64")
                val plain = if (cipher.isNotBlank() && nonce.isNotBlank() && senderContact != null) {
                    runCatching { crypto.decryptFromPeer(cipher, nonce, senderContact.x25519PublicKey) }
                        .getOrElse { payload.optString("body", "[Encrypted relayed message]") }
                } else {
                    payload.optString("body", "")
                }
                if (plain.isNotBlank()) {
                    val convId = conversationIdForPeer(targetPeerId)
                    val msgId = payload.optString("messageId").ifBlank { "relay_${System.currentTimeMillis()}" }
                    db.messageDao().upsert(
                        MessageEntity(
                            messageId = msgId,
                            conversationId = convId,
                            senderPeerId = senderPeerId,
                            senderName = senderName,
                            msgType = payload.optString("msgType", MessageType.TEXT.name),
                            body = plain,
                            mediaPath = null,
                            mediaMime = null,
                            mediaSizeBytes = 0L,
                            replyToId = null,
                            replyPreview = null,
                            reactionsJson = "{}",
                            status = MessageStatus.DELIVERED.name,
                            isIncoming = false,
                            isEdited = false,
                            isDeleted = false,
                            isPinned = false,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                    attachedHotspotServer?.pushSseEvent("chat", """{"peerId":"$targetPeerId","messageId":"$msgId"}""")
                    return
                }
            }
        }
        // 1. Direct WebRTC DataChannel if open for this target peer
        if (webRtcEngine.sendDataChannelBytesTo(targetPeerId, payload.toString().toByteArray(Charsets.UTF_8))) {
            return
        }
        // 2. Direct LAN peer (sweep subnet if needed)
        val local = findOrProbeLocalPeer(targetPeerId)
        if (local != null) {
            if (lanEngine.sendFrameToLocalPeer(local, payload)) return
        }
        // 3. Bluetooth RFCOMM
        if (btEngine.connectedPeers.value.containsKey(targetPeerId)) {
            if (btEngine.sendFrameToPeer(targetPeerId, payload)) return
        }
        // 4. Forward via another LAN or Bluetooth bridge neighbor if not yet reached
        val nextHopPayload = JSONObject(payload.toString()).apply {
            put("isRelayedHop", true)
            put("relayHops", hops + 1)
        }
        val senderId = payload.optString("senderPeerId")
        lanEngine.discoveredPeers.value.values.firstOrNull { it.peerId != targetPeerId && it.peerId != senderId }?.let { lp ->
            if (lanEngine.sendFrameToLocalPeer(lp, nextHopPayload)) return
        }
        btEngine.connectedPeers.value.keys.firstOrNull { it != targetPeerId && it != senderId }?.let { btId ->
            if (btEngine.sendFrameToPeer(btId, nextHopPayload)) return
        }
        // 5. WAN TLS Relay (retained store-and-forward)
        if (signaling.wanRelay.connected.value) {
            signaling.wanRelay.publishRetainedRequest(targetPeerId, payload)
        }
        // 6. Fallback WebSocket signaling
        val msgType = payload.optString("type", "chat_envelope")
        signaling.sendSignal(type = msgType, targetPeerId = targetPeerId, payload = payload)
    }

    private suspend fun handleGroupFileNotice(fromPeerId: String, p: JSONObject) {
        val groupId = p.optString("groupId")
        val fileName = p.optString("fileName")
        val senderPeerId = p.optString("senderPeerId").ifBlank { fromPeerId }
        if (groupId.isBlank() || fileName.isBlank()) return
        val senderContact = db.contactDao().getById(senderPeerId)
        val senderName = senderContact?.displayName?.takeIf { it.isNotBlank() }
            ?: p.optString("senderName").takeIf { it.isNotBlank() && it != "You" }
            ?: senderPeerId.take(8)
        pendingGroupFileHints["$senderPeerId|$fileName"] = groupId to senderName
        val cleanName = fileName.substringAfter("_", fileName)
        pendingGroupFileHints["$senderPeerId|$cleanName"] = groupId to senderName

        // If the file arrived slightly before this notice, move that recent DM bubble into the group chat
        val cutoff = System.currentTimeMillis() - 20_000L
        val dmConvId = conversationIdForPeer(senderPeerId)
        val recentDm = db.messageDao().observeAll().first().firstOrNull { m ->
            m.conversationId == dmConvId &&
                m.isIncoming &&
                m.timestampMs >= cutoff &&
                (m.body == fileName || m.body == cleanName || m.mediaPath?.endsWith(cleanName) == true)
        }
        if (recentDm != null) {
            db.messageDao().upsert(
                recentDm.copy(
                    conversationId = groupId,
                    senderName = senderName
                )
            )
            pendingGroupFileHints.remove("$senderPeerId|$fileName")
            pendingGroupFileHints.remove("$senderPeerId|$cleanName")
        }
    }

    private suspend fun insertIncomingMediaChatMessage(
        transferId: String,
        peerId: String,
        senderName: String,
        file: File,
        mimeType: String
    ) {
        val hint = pendingGroupFileHints.remove("$peerId|${file.name}")
            ?: pendingGroupFileHints.remove("$peerId|${file.name.substringAfter("_", file.name)}")
        val convId = hint?.first ?: conversationIdForPeer(peerId)
        val resolvedSenderName = hint?.second ?: senderName
        val chatType = messageTypeForMedia(file.name, mimeType)
        val isVisual = chatType == MessageType.IMAGE || chatType == MessageType.VIDEO
        val displayBody = if (chatType == MessageType.VOICE) {
            "Voice Note"
        } else if (isVisual) {
            ""
        } else {
            file.name
        }
        db.messageDao().upsert(
            MessageEntity(
                messageId = "file_$transferId",
                conversationId = convId,
                senderPeerId = peerId,
                senderName = resolvedSenderName,
                msgType = chatType.name,
                body = displayBody,
                mediaPath = file.absolutePath,
                mediaMime = mimeType,
                mediaSizeBytes = file.length(),
                replyToId = null,
                replyPreview = null,
                reactionsJson = "{}",
                status = MessageStatus.DELIVERED.name,
                isIncoming = true,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    private suspend fun upsertIncomingLocationMessage(
        fromPeerId: String,
        senderName: String,
        payload: JSONObject,
        active: Boolean
    ) {
        val convId = conversationIdForPeer(fromPeerId)
        val rawId = payload.optString("messageId").takeIf { it.isNotBlank() }
        val msgId = if (rawId != null) "in_$rawId" else "loc_peer_$fromPeerId"
        val existing = db.messageDao().getById(msgId)
        val existingJson = existing?.let { runCatching { JSONObject(it.body) }.getOrNull() }

        val isStatic = payload.optBoolean("static", false)
        val nextJson = JSONObject().apply {
            val lat = if (payload.has("latitude")) payload.optDouble("latitude") else existingJson?.optDouble("lat")
            val lon = if (payload.has("longitude")) payload.optDouble("longitude") else existingJson?.optDouble("lon")
            val acc = if (payload.has("accuracyMeters")) payload.optDouble("accuracyMeters") else existingJson?.optDouble("acc")
            if (lat != null && !lat.isNaN()) put("lat", lat)
            if (lon != null && !lon.isNaN()) put("lon", lon)
            if (acc != null && !acc.isNaN()) put("acc", acc)
            put("active", if (isStatic) false else active)
            if (isStatic) put("static", true)
            put("updatedAtMs", System.currentTimeMillis())
        }.toString()

        db.messageDao().upsert(
            MessageEntity(
                messageId = msgId,
                conversationId = convId,
                senderPeerId = fromPeerId,
                senderName = senderName,
                msgType = MessageType.LOCATION.name,
                body = nextJson,
                mediaPath = null,
                mediaMime = null,
                mediaSizeBytes = 0L,
                replyToId = null,
                replyPreview = null,
                reactionsJson = existing?.reactionsJson ?: "{}",
                status = MessageStatus.DELIVERED.name,
                isIncoming = true,
                isEdited = false,
                isDeleted = false,
                isPinned = false,
                timestampMs = existing?.timestampMs ?: System.currentTimeMillis()
            )
        )
        if (existing == null && active) {
            NotificationHelper.postAlert(
                context,
                NotificationHelper.CHANNEL_MESSAGES,
                msgId.hashCode(),
                senderName,
                "Shared live location with you",
                playBell = true
            )
        }
    }

    private fun sendEncryptedBlobViaRelay(
        contact: ContactEntity,
        transferId: String,
        chatMessageId: String,
        file: File,
        fileName: String,
        mimeType: String,
        sha256: String
    ): Boolean {
        return runCatching {
            val rawKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(128, iv))

            val encFile = File(context.cacheDir, "$transferId.enc")
            file.inputStream().use { inp ->
                FileOutputStream(encFile).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        cipher.update(buf, 0, n)?.let { fos.write(it) }
                    }
                    fos.write(cipher.doFinal())
                }
            }

            val http = OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                .build()

            var directUrl: String? = null
            // Primary WAN encrypted relay: tmpfiles.org
            runCatching {
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", "$transferId.bin", encFile.asRequestBody("application/octet-stream".toMediaType()))
                    .build()
                val pageUrl = http.newCall(Request.Builder().url("https://tmpfiles.org/api/v1/upload").post(body).build()).execute().use { r ->
                    val obj = JSONObject(r.body?.string().orEmpty())
                    obj.getJSONObject("data").getString("url")
                }
                directUrl = http.newCall(Request.Builder().url(pageUrl).get().build()).execute().use { r ->
                    val html = r.body?.string().orEmpty()
                    Regex("https://tmpfiles\\.org/dl/[^\"']+").find(html)?.value
                        ?: pageUrl.replace("https://tmpfiles.org/", "https://tmpfiles.org/dl/")
                }
            }

            // Secondary fallback relay: litterbox.catbox.moe (24h temporary direct hosting up to 1GB)
            if (directUrl.isNullOrBlank()) {
                runCatching {
                    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("reqtype", "fileupload")
                        .addFormDataPart("time", "24h")
                        .addFormDataPart("fileToUpload", "$transferId.bin", encFile.asRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    http.newCall(Request.Builder().url("https://litterbox.catbox.moe/resources/internals/api.php").post(body).build()).execute().use { r ->
                        val respText = r.body?.string().orEmpty().trim()
                        if (respText.startsWith("http")) directUrl = respText
                    }
                }
            }

            // Tertiary fallback relay: catbox.moe
            if (directUrl.isNullOrBlank()) {
                runCatching {
                    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("reqtype", "fileupload")
                        .addFormDataPart("fileToUpload", "$transferId.bin", encFile.asRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    http.newCall(Request.Builder().url("https://catbox.moe/user/api.php").post(body).build()).execute().use { r ->
                        val respText = r.body?.string().orEmpty().trim()
                        if (respText.startsWith("http")) directUrl = respText
                    }
                }
            }

            // Quaternary fallback relay: file.io
            if (directUrl.isNullOrBlank()) {
                runCatching {
                    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("file", "$transferId.bin", encFile.asRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    http.newCall(Request.Builder().url("https://file.io").post(body).build()).execute().use { r ->
                        val obj = JSONObject(r.body?.string().orEmpty())
                        if (obj.optBoolean("success", false)) {
                            directUrl = obj.optString("link")
                        }
                    }
                }
            }

            encFile.delete()
            if (directUrl.isNullOrBlank()) return false

            val secretJson = JSONObject()
                .put("k", Base64.encodeToString(rawKey, Base64.NO_WRAP))
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .toString()
            val encKey = crypto.encryptForPeer(secretJson, contact.x25519PublicKey)

            val offer = JSONObject().apply {
                put("transferId", transferId)
                put("chatMessageId", chatMessageId)
                put("fileName", fileName)
                put("mimeType", mimeType)
                put("sha256", sha256)
                put("totalBytes", file.length())
                put("downloadUrl", directUrl)
                put("keyCipherB64", encKey.ciphertextB64)
                put("keyNonceB64", encKey.nonceB64)
            }
            signaling.sendSignal("encrypted_file_offer", targetPeerId = contact.peerId, payload = offer)
        }.getOrDefault(false)
    }

    private suspend fun handleIncomingEncryptedFileOffer(
        fromPeerId: String,
        senderName: String,
        payload: JSONObject
    ) {
        val transferId = payload.optString("transferId", UUID.randomUUID().toString())
        val firstSeen = synchronized(seenEnvelopeIds) { seenEnvelopeIds.add("encfile_$transferId") }
        if (!firstSeen) return
        val contact = db.contactDao().getById(fromPeerId) ?: return

        runCatching {
            val fileName = receivedFileManager.sanitizeFileName(payload.getString("fileName"))
            val mimeType = payload.optString("mimeType", "application/octet-stream")
            val expectedSha = payload.getString("sha256")
            val downloadUrl = payload.getString("downloadUrl")
            val secretJson = JSONObject(
                crypto.decryptFromPeer(
                    payload.getString("keyCipherB64"),
                    payload.getString("keyNonceB64"),
                    contact.x25519PublicKey
                )
            )
            val rawKey = Base64.decode(secretJson.getString("k"), Base64.NO_WRAP)
            val iv = Base64.decode(secretJson.getString("iv"), Base64.NO_WRAP)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(128, iv))

            val http = OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val dest = File(receivedFileManager.receivedDir(), fileName)
            http.newCall(Request.Builder().url(downloadUrl).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
                resp.body?.byteStream()?.use { inp ->
                    FileOutputStream(dest).use { fos ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            cipher.update(buf, 0, n)?.let { fos.write(it) }
                        }
                        fos.write(cipher.doFinal())
                    }
                } ?: error("Empty download body")
            }

            val actualSha = CryptoManager.sha256Hex(dest)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                dest.delete()
                error("Checksum mismatch")
            }

            val reg = receivedFileManager.registerReceivedFile(
                file = dest,
                declaredMime = mimeType,
                senderPeerId = fromPeerId,
                senderName = senderName,
                sha256 = actualSha
            )
            insertIncomingMediaChatMessage(
                transferId = transferId,
                peerId = fromPeerId,
                senderName = senderName,
                file = File(reg.filePath),
                mimeType = reg.mimeType
            )
            NotificationHelper.postAlert(
                context,
                NotificationHelper.CHANNEL_MESSAGES,
                transferId.hashCode(),
                "File received from $senderName",
                fileName,
                playBell = true
            )
        }
    }
}
