package com.sharyar.pulseshare.ui

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sharyar.pulseshare.AppContainer
import com.sharyar.pulseshare.data.local.*
import com.sharyar.pulseshare.data.remote.InviteCreationResult
import com.sharyar.pulseshare.domain.model.CallType
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.MessageType
import com.sharyar.pulseshare.domain.model.NetworkMode
import com.sharyar.pulseshare.network.DiscoveredLocalPeer
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class PulseViewModel(val container: AppContainer) : ViewModel() {

    val identity = container.crypto.getOrCreateIdentity()
    val settings: StateFlow<AppSettings> = container.settingsStore.settingsFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val contacts = container.repository.contactsFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val groups = container.repository.groupsFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val allMessages = container.repository.allMessagesFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val unreadIncomingCount = container.repository.unreadIncomingCountFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val notificationFeed = container.repository.notificationFeed
    val relayedWebServers = container.repository.relayedWebServers
    fun clearNotificationFeed() = container.repository.clearNotificationFeed()
    val transfers = container.repository.transfersFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val receivedFiles = container.repository.receivedFilesFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val transitions = container.repository.transitionsFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val callLogs = container.repository.callLogsFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val backupHistory = container.repository.backupHistoryFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pendingOutboxCount = container.repository.pendingOutboxCountFlow
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val selfNetwork = container.connectionManager.selfNetwork
    val nearbyLocalPeers = container.lanEngine.discoveredPeers
    val hotspotState = container.hotspotApkServer.state
    val callSession = container.webRtcEngine.callSession
    val incomingScreenShare = container.webRtcEngine.incomingScreenShare
    val incomingPairingRequest = container.repository.incomingPairingRequest
    val incomingMessagePopup = container.repository.incomingMessagePopup
    val typingPeers = container.repository.typingPeers
    val liveLocations = container.locationManager.peerLocations
    val sharingLocationWith = container.locationManager.sharingWithPeerId
    val tempVideoSessions = container.tempVideoManager.sessions
    val backupProgress = container.backupManager.progress
    val signalingConnected = container.signaling.connected
    val activeSixDigitCode = container.repository.activeSixDigitCode
    val hardwareDeviceId: String get() = container.crypto.getHardwareDeviceId()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner

    private val _appLockBypassForSession = MutableStateFlow(false)
    val appLockBypassForSession: StateFlow<Boolean> = _appLockBypassForSession

    private val _generatedInvite = MutableStateFlow<InviteCreationResult?>(null)
    val generatedInvite: StateFlow<InviteCreationResult?> = _generatedInvite

    private val _pendingMediaProjectionIntent = MutableStateFlow<Pair<String, String>?>(null)
    val pendingScreenSharePeer: StateFlow<Pair<String, String>?> = _pendingMediaProjectionIntent

    init {
        viewModelScope.launch {
            container.connectionManager.liveNotifications.collect { notif ->
                _statusBanner.value = "${notif.title}: ${notif.message}"
            }
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun postBanner(msg: String) {
        _statusBanner.value = msg
    }

    fun observeConversation(conversationId: String): Flow<List<MessageEntity>> =
        container.repository.observeConversation(conversationId)

    fun completeOnboarding() {
        viewModelScope.launch {
            container.settingsStore.setOnboardingCompleted(true)
        }
    }

    fun registerIdentity(username: String, displayName: String, bio: String, onDone: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val res = container.repository.completeIdentitySetup(username, displayName, bio)
            onDone(res)
        }
    }

    fun createBackendInvite() {
        viewModelScope.launch {
            container.repository.generateSixDigitPairingCode()
            val hasBackend = container.settingsStore.current().signalingBaseUrl.isNotBlank()
            if (hasBackend) {
                container.apiClient.createPairingInvite()
                    .onSuccess { _generatedInvite.value = it }
            }
        }
    }

    fun generateFreshSixDigitCode() {
        container.repository.generateSixDigitPairingCode()
    }

    fun pairWithInput(input: String, onDone: ((Result<String>) -> Unit)? = null) {
        viewModelScope.launch {
            val res = container.repository.pairByManualCodeOrLink(input)
            res.onSuccess {
                _statusBanner.value = it
                onDone?.invoke(Result.success(it))
            }.onFailure {
                _statusBanner.value = "Pairing error: ${it.message}"
                onDone?.invoke(Result.failure(it))
            }
        }
    }

    fun pairNearby(peer: DiscoveredLocalPeer) {
        viewModelScope.launch {
            container.repository.pairWithNearbyLocalPeer(peer)
                .onSuccess { _statusBanner.value = it }
                .onFailure { _statusBanner.value = "Nearby pairing failed: ${it.message}" }
        }
    }

    fun approvePeer(peerId: String) = viewModelScope.launch { container.repository.approvePeer(peerId) }
    fun rejectPeer(peerId: String) = viewModelScope.launch { container.repository.rejectPeer(peerId) }
    fun sendFriendRequestToNearbyPeer(peerId: String, displayName: String, username: String) =
        viewModelScope.launch { container.repository.sendFriendRequestToNearbyPeer(peerId, displayName, username) }
    fun dismissIncomingPairingRequest() = container.repository.dismissIncomingPairingRequest()
    fun retryMediaDownload(messageId: String, peerId: String, mediaPath: String?) = viewModelScope.launch { container.repository.retryMediaDownload(messageId, peerId, mediaPath) }
    fun revokePeer(peerId: String) = viewModelScope.launch { container.repository.revokePeer(peerId) }
    fun blockPeer(peerId: String) = viewModelScope.launch { container.repository.blockPeer(peerId) }
    fun togglePin(peerId: String) = viewModelScope.launch { container.repository.toggleContactPin(peerId) }
    fun toggleMute(peerId: String) = viewModelScope.launch { container.repository.toggleContactMute(peerId) }
    fun toggleArchive(peerId: String) = viewModelScope.launch { container.repository.toggleContactArchive(peerId) }

    fun sendText(peerId: String, text: String, replyToId: String? = null, replyPreview: String? = null) {
        viewModelScope.launch {
            container.repository.sendDirectMessage(peerId, text, MessageType.TEXT, replyToId, replyPreview)
        }
    }

    fun markConversationAsRead(targetId: String, isGroup: Boolean) {
        viewModelScope.launch {
            container.repository.markConversationAsRead(targetId, isGroup)
        }
    }

    fun sendTypedMessage(peerId: String, body: String, type: MessageType) {
        viewModelScope.launch {
            container.repository.sendDirectMessage(peerId, body, type)
        }
    }

    fun sendGroupMessage(groupId: String, body: String, type: MessageType = MessageType.TEXT) {
        viewModelScope.launch {
            container.repository.sendGroupMessage(groupId, body, type)
        }
    }

    fun sendGroupFile(groupId: String, file: java.io.File, mime: String = "application/octet-stream") {
        viewModelScope.launch {
            container.repository.sendGroupFile(groupId, file, mime)
        }
    }

    fun sendGroupFile(groupId: String, uri: Uri) {
        viewModelScope.launch {
            container.repository.sendGroupFile(groupId, uri)
        }
    }

    fun createGroup(name: String, desc: String, members: List<String>) {
        viewModelScope.launch {
            container.repository.createGroup(name, desc, members)
                .onSuccess { _statusBanner.value = "Group \"$name\" created" }
                .onFailure { _statusBanner.value = "Group error: ${it.message}" }
        }
    }

    fun editMessage(msgId: String, peerId: String?, body: String) =
        viewModelScope.launch { container.repository.editMessage(msgId, peerId, body) }

    fun deleteMessage(msgId: String, peerId: String?) =
        viewModelScope.launch { container.repository.deleteMessageForEveryone(msgId, peerId) }

    fun deleteMessageForMe(msgId: String) =
        viewModelScope.launch { container.repository.deleteMessageForMe(msgId) }

    fun deleteMessageForEveryone(msgId: String, peerId: String?) =
        viewModelScope.launch { container.repository.deleteMessageForEveryone(msgId, peerId) }

    fun reactToMessage(msgId: String, peerId: String?, emoji: String) =
        viewModelScope.launch { container.repository.reactToMessage(msgId, peerId, emoji) }

    fun togglePinMessage(msgId: String) =
        viewModelScope.launch { container.repository.togglePinMessage(msgId) }

    fun setTyping(peerId: String, typing: Boolean) =
        viewModelScope.launch { container.repository.sendTypingIndicator(peerId, typing) }

    fun sendFile(peerId: String, uri: Uri) =
        viewModelScope.launch { container.repository.sendFileToPeer(peerId, uri) }

    fun sendMultipleFiles(peerId: String, uris: List<Uri>) =
        viewModelScope.launch { container.repository.sendMultipleFilesToPeer(peerId, uris) }

    fun sendVoiceNote(peerId: String, audioFile: java.io.File, durationSec: Int) =
        viewModelScope.launch { container.repository.sendVoiceNoteToPeer(peerId, audioFile, durationSec) }

    fun pauseTransfer(id: String) = container.repository.pauseTransfer(id)
    fun resumeTransfer(id: String) = viewModelScope.launch { container.repository.resumeTransfer(id) }
    fun cancelTransfer(id: String) = container.repository.cancelTransfer(id)

    fun updateGroupSettings(groupId: String, name: String, desc: String, members: List<String>) =
        viewModelScope.launch {
            container.repository.updateGroupSettings(groupId, name, desc, members)
            _statusBanner.value = "Group settings updated & synced"
        }

    fun toggleGroupPin(groupId: String) = viewModelScope.launch { container.repository.toggleGroupPin(groupId) }
    fun toggleGroupMute(groupId: String) = viewModelScope.launch { container.repository.toggleGroupMute(groupId) }
    fun leaveGroup(groupId: String) = viewModelScope.launch {
        container.repository.leaveGroup(groupId)
        _statusBanner.value = "Left group"
    }

    fun preWarmForPeer(peerId: String) = container.webRtcEngine.preWarmForCall(peerId)

    fun deleteChat(targetId: String, isGroup: Boolean = false) = viewModelScope.launch {
        container.repository.deleteConversation(targetId, isGroup)
        _statusBanner.value = "Chat deleted"
    }

    fun deleteChats(peerIds: Set<String>) = viewModelScope.launch {
        for (pid in peerIds) {
            container.repository.deleteConversation(pid, isGroup = false)
        }
        _statusBanner.value = if (peerIds.size == 1) "Chat deleted" else "${peerIds.size} chats deleted"
    }

    fun refreshHotspotSecurityPin(): String = container.hotspotApkServer.refreshSecurityPin()

    fun startCall(peerId: String, peerName: String, type: CallType, mediaProjIntent: Intent? = null) {
        val contact = contacts.value.firstOrNull { it.peerId == peerId }
        if (contact?.pairingStatus != com.sharyar.pulseshare.domain.model.PairingStatus.APPROVED.name) {
            postBanner("Accept or send a Friend Request first before calling.")
            return
        }
        if (settings.value.selectedNetworkMode == com.sharyar.pulseshare.domain.model.NetworkMode.BLUETOOTH) {
            postBanner("Calling is disabled in Bluetooth-only mode. Switch to Auto, LAN, or WAN.")
            return
        }
        val selfRoute = selfNetwork.value.activeRoute
        val hasLocalPeer = container.lanEngine.discoveredPeers.value.containsKey(peerId)
        val hasWan = container.signaling.connected.value
        if (selfRoute == ConnectionType.OFFLINE && !hasLocalPeer && !hasWan) {
            postBanner("Calling requires Wi-Fi, LAN, or Internet. Calling is unavailable offline.")
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                container.webRtcEngine.startOutgoingCall(peerId, peerName, type, mediaProjIntent)
                container.database.callLogDao().upsert(
                    CallLogEntity(
                        callId = java.util.UUID.randomUUID().toString(),
                        peerId = peerId,
                        peerName = peerName,
                        callType = type.name,
                        isOutgoing = true,
                        durationSec = 0,
                        iceRoute = "WebRTC",
                        status = "STARTED",
                        timestampMs = System.currentTimeMillis()
                    )
                )
            }.onFailure { err ->
                android.util.Log.e("PulseViewModel", "startCall error: ${err.message}", err)
            }
        }
    }

    fun acceptCall() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { container.webRtcEngine.acceptIncomingCall() }
            .onFailure { err ->
                android.util.Log.e("PulseViewModel", "acceptCall error: ${err.message}", err)
            }
    }
    fun rejectCall() = container.webRtcEngine.rejectIncomingCall()
    fun endCall() = container.webRtcEngine.endCall()

    fun approveIncomingScreenShare() = viewModelScope.launch { container.webRtcEngine.acceptIncomingScreenShare() }
    fun declineIncomingScreenShare() = container.webRtcEngine.declineIncomingScreenShare()

    fun setPendingScreenSharePeer(peerId: String, name: String) {
        _pendingMediaProjectionIntent.value = peerId to name
    }

    fun clearPendingScreenSharePeer() {
        _pendingMediaProjectionIntent.value = null
    }

    fun sendCurrentLocation(peerId: String) {
        viewModelScope.launch {
            val loc = container.locationManager.getBestLastKnownLocation()
            if (loc != null) {
                container.repository.sendStaticLocationToPeer(peerId, loc.latitude, loc.longitude, loc.accuracy)
                _statusBanner.value = "Current real GPS location sent"
            } else {
                _statusBanner.value = "Acquiring GPS fix..."
                container.locationManager.requestSingleFix { freshLoc ->
                    if (freshLoc != null) {
                        viewModelScope.launch {
                            container.repository.sendStaticLocationToPeer(peerId, freshLoc.latitude, freshLoc.longitude, freshLoc.accuracy)
                            _statusBanner.value = "Current real GPS location sent"
                        }
                    } else {
                        _statusBanner.value = "Could not get GPS fix. Please ensure Location is enabled."
                    }
                }
            }
        }
    }

    fun startLocationSharing(peerId: String, durationMinutes: Int) {
        container.repository.let {
            viewModelScope.launch {
                it.startLiveLocationInChat(peerId, durationMinutes)
            }
        }
        val desc = if (durationMinutes <= 0) "Until you stop" else "$durationMinutes min"
        _statusBanner.value = "Live location sharing started ($desc)"
    }

    fun startLiveLocationInChat(peerId: String) {
        startLocationSharing(peerId, 0)
    }

    fun stopLocationSharing() {
        container.locationManager.stopSharing()
        _statusBanner.value = "Live location sharing stopped"
    }

    fun startTempVideoChannel(peerId: String, uri: Uri, title: String, minutes: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = container.tempVideoManager.createHostedSession(
                recipientPeerId = peerId,
                videoUri = uri,
                title = title,
                durationMinutes = minutes,
                myPeerId = identity.peerId
            )
            result.onSuccess { sess ->
                container.database.messageDao().upsert(
                    com.sharyar.pulseshare.data.local.MessageEntity(
                        messageId = "vstream_${sess.sessionId}",
                        conversationId = "dm_$peerId",
                        senderPeerId = identity.peerId,
                        senderName = "You",
                        msgType = com.sharyar.pulseshare.domain.model.MessageType.TEXT.name,
                        body = "[VIDEO_STREAM:${sess.sessionId}] ${sess.title}",
                        mediaPath = null,
                        mediaMime = null,
                        mediaSizeBytes = 0,
                        replyToId = null,
                        replyPreview = null,
                        reactionsJson = "{}",
                        status = com.sharyar.pulseshare.domain.model.MessageStatus.SENT.name,
                        isIncoming = false,
                        isEdited = false,
                        isDeleted = false,
                        isPinned = false,
                        timestampMs = System.currentTimeMillis()
                    )
                )
                _statusBanner.value = "Video Stream live for $minutes min"
            }
                .onFailure { _statusBanner.value = "Failed: ${it.message}" }
        }
    }

    fun revokeTempVideo(sessionId: String) {
        container.tempVideoManager.revokeSession(sessionId)
        _statusBanner.value = "Video Stream access revoked & cache cleared"
    }

    fun startHotspotApkShare() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val st = container.hotspotApkServer.startSharing()
            _statusBanner.value = "APK Sharing active: ${st.serverUrl}"
        }
    }

    fun startPcWebPortal() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val st = container.hotspotApkServer.startPcWebPortal()
            _statusBanner.value = "PC Web active: ${st.serverUrl}"
        }
    }

    fun generatePublicCommLink() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            container.hotspotApkServer.generatePublicCommLink()
                .onSuccess { url -> _statusBanner.value = "Public Communication Link ready!" }
                .onFailure { err -> _statusBanner.value = "Public link failed: ${err.message}" }
        }
    }

    fun generatePublicApkLink() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            container.hotspotApkServer.generatePublicApkLink()
                .onSuccess { url -> _statusBanner.value = "Public APK link ready: $url" }
                .onFailure { err -> _statusBanner.value = "Public link failed: ${err.message}" }
        }
    }

    suspend fun shareFileDualLinks(
        file: java.io.File,
        fileName: String,
        mimeType: String,
        includePublic: Boolean = true
    ) = container.hotspotApkServer.shareFileWithDualLinks(file, fileName, mimeType, includePublic)

    fun stopHotspotApkShare() {
        container.hotspotApkServer.stopSharing()
        _statusBanner.value = "Hotspot APK Server stopped"
    }

    fun setSignalingUrl(url: String) = viewModelScope.launch {
        container.settingsStore.setSignalingUrl(url)
        container.signaling.reconnectNow()
        _statusBanner.value = "Signaling URL updated"
    }

    fun setStunUrl(url: String) = viewModelScope.launch {
        container.settingsStore.setStunUrl(url)
        _statusBanner.value = "STUN URL updated"
    }

    fun setTurnConfig(url: String, username: String, credential: String) = viewModelScope.launch {
        container.settingsStore.setTurnConfig(url, username, credential)
        _statusBanner.value = "TURN server settings saved"
    }

    fun setNetworkMode(mode: NetworkMode) = viewModelScope.launch {
        container.settingsStore.setNetworkMode(mode)
        container.connectionManager.evaluateAllRoutes()
        _statusBanner.value = "Network mode set to ${mode.label}"
    }

    fun setNetworkPrefs(preferLan: Boolean, allowTurn: Boolean) = viewModelScope.launch {
        container.settingsStore.setNetworkPreferences(preferLan, allowTurn)
        container.connectionManager.evaluateAllRoutes()
    }

    fun setTheme(pref: ThemePreference) = viewModelScope.launch {
        container.settingsStore.setTheme(pref)
    }

    fun setPrivacy(readReceipts: Boolean, typing: Boolean, flagSecure: Boolean) = viewModelScope.launch {
        container.settingsStore.setPrivacySettings(readReceipts, typing, flagSecure)
    }

    fun connectGoogleAccount(email: String, accessToken: String) = viewModelScope.launch {
        container.settingsStore.setGoogleConnection(email, accessToken)
        if (email.isNotBlank() && accessToken.isBlank()) {
            container.backupManager.acquireDriveOAuthToken(email)
        }
        _statusBanner.value = if (email.isBlank()) "Google Account disconnected" else "Connected $email"
    }

    fun setBackupPrefs(auto: Boolean, wifiOnly: Boolean, media: Boolean, exclLarge: Boolean) = viewModelScope.launch {
        container.settingsStore.setBackupOptions(auto, wifiOnly, media, exclLarge)
    }

    fun runGoogleBackupNow(passphrase: String) {
        viewModelScope.launch {
            container.backupManager.uploadBackupToGoogleDrive(passphrase)
                .onSuccess { _statusBanner.value = "Encrypted backup uploaded to Google Drive" }
                .onFailure { _statusBanner.value = "Backup failed: ${it.message}" }
        }
    }

    fun restoreFromDriveBackup(driveFileId: String, passphrase: String) {
        viewModelScope.launch {
            container.backupManager.downloadAndRestoreFromGoogleDrive(driveFileId, passphrase)
                .onSuccess { _statusBanner.value = it }
                .onFailure { _statusBanner.value = "Restore failed: ${it.message}" }
        }
    }

    fun setAppLock(enabled: Boolean, pin: String = "", biometric: Boolean = true) {
        _appLockBypassForSession.value = true
        viewModelScope.launch {
            container.settingsStore.setAppLock(enabled, pin, biometric)
            _statusBanner.value = if (enabled) "App Lock enabled successfully" else "App Lock disabled"
        }
    }

    fun setAvatarUri(uri: String) = viewModelScope.launch {
        container.settingsStore.setAvatarUri(uri)
        container.repository.broadcastProfileAvatarToContacts()
        _statusBanner.value = "Profile picture updated & synced"
    }

    fun refreshRoutesNow() = viewModelScope.launch {
        container.connectionManager.evaluateAllRoutes()
        container.repository.flushOfflineOutbox()
        container.repository.syncPendingFromBackend()
    }

    fun deleteAllReceivedFiles() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        container.receivedFileManager.deleteAllFiles()
        _statusBanner.value = "All received files and history cleared."
    }

    fun pruneMissingReceivedFiles() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        container.receivedFileManager.pruneMissingFiles()
        _statusBanner.value = "Missing and deleted files pruned."
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = PulseViewModel(container) as T
    }
}
