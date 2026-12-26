package com.sharyar.pulseshare.webrtc

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.sharyar.pulseshare.data.remote.BackendApiClient
import com.sharyar.pulseshare.data.remote.SignalingSocketClient
import com.sharyar.pulseshare.domain.model.CallState
import com.sharyar.pulseshare.domain.model.CallType
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.network.HybridConnectionManager
import com.sharyar.pulseshare.network.LanTransportEngine
import com.sharyar.pulseshare.service.NotificationHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.media.AudioDeviceInfo
import org.json.JSONObject
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.UUID

data class ActiveCallSession(
    val callId: String = "",
    val peerId: String = "",
    val peerName: String = "",
    val callType: CallType = CallType.AUDIO,
    val state: CallState = CallState.IDLE,
    val micMuted: Boolean = false,
    val cameraEnabled: Boolean = true,
    val speakerOn: Boolean = false,
    val usingFrontCamera: Boolean = true,
    val isScreenSharing: Boolean = false,
    val durationSec: Int = 0,
    val iceRouteLabel: String = "Initializing ICE...",
    val isTurnRelay: Boolean = false
)

data class IncomingScreenShareRequest(
    val callId: String,
    val fromPeerId: String,
    val fromName: String,
    val requestedAtMs: Long = System.currentTimeMillis()
)

data class TurnSettings(
    val url: String = "",
    val username: String = "",
    val credential: String = ""
)

class WebRtcEngine(
    private val context: Context,
    private val apiClient: BackendApiClient,
    private val signaling: SignalingSocketClient,
    private val lanEngine: LanTransportEngine,
    private val connectionManager: HybridConnectionManager,
    private val crypto: com.sharyar.pulseshare.crypto.CryptoManager? = null,
    private val defaultStunProvider: suspend () -> String,
    private val customTurnProvider: suspend () -> TurnSettings
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "WebRtcEngine async error: ${t.message}", t)
        }
    )
    private val signalDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var iceCheckingWatchdogJob: Job? = null
    @Volatile
    private var nativeInitialized = false

    @Synchronized
    private fun ensureNativeOnly() {
        if (!nativeInitialized) {
            runCatching {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
            }
            nativeInitialized = true
        }
    }

    @Synchronized
    fun ensureInitialized() {
        ensureNativeOnly()
        // Touch lazy eglBase & factory safely under lock after native library is loaded
        runCatching { eglBase }
        runCatching { factory }
    }

    val eglBase: EglBase by lazy {
        ensureNativeOnly()
        EglBase.create()
    }

    private val factory: PeerConnectionFactory by lazy {
        ensureNativeOnly()
        val audioModule = runCatching {
            JavaAudioDeviceModule.builder(context)
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setUseHardwareAcousticEchoCanceler(
                    runCatching { JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported() }.getOrDefault(false)
                )
                .setUseHardwareNoiseSuppressor(
                    runCatching { JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported() }.getOrDefault(false)
                )
                .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                    override fun onWebRtcAudioRecordInitError(errorMessage: String?) {
                        Log.w(TAG, "AudioRecord init error: $errorMessage")
                    }
                    override fun onWebRtcAudioRecordStartError(
                        errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                        errorMessage: String?
                    ) {
                        Log.w(TAG, "AudioRecord start error ($errorCode): $errorMessage")
                    }
                    override fun onWebRtcAudioRecordError(errorMessage: String?) {
                        Log.w(TAG, "AudioRecord error: $errorMessage")
                    }
                })
                .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                    override fun onWebRtcAudioTrackInitError(errorMessage: String?) {
                        Log.w(TAG, "AudioTrack init error: $errorMessage")
                    }
                    override fun onWebRtcAudioTrackStartError(
                        errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                        errorMessage: String?
                    ) {
                        Log.w(TAG, "AudioTrack start error ($errorCode): $errorMessage")
                    }
                    override fun onWebRtcAudioTrackError(errorMessage: String?) {
                        Log.w(TAG, "AudioTrack error: $errorMessage")
                    }
                })
                .createAudioDeviceModule()
        }.getOrNull()

        PeerConnectionFactory.builder().apply {
            if (audioModule != null) setAudioDeviceModule(audioModule)
            runCatching { setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)) }
            runCatching { setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext)) }
        }.createPeerConnectionFactory()
    }

    private data class PeerSession(
        val peerId: String,
        val pc: PeerConnection,
        @Volatile var dc: DataChannel? = null,
        @Volatile var remoteDescSet: Boolean = false,
        val pendingIce: MutableList<IceCandidate> = mutableListOf(),
        var openDeferred: CompletableDeferred<Boolean>? = null,
        var heartbeatJob: Job? = null
    )

    private val dataSessions = java.util.concurrent.ConcurrentHashMap<String, PeerSession>()

    @Volatile private var peerConnection: PeerConnection? = null
    @Volatile private var activeDataPeerId: String? = null
    @Volatile private var dataChannel: DataChannel? = null
    private var dataChannelOpenDeferred: CompletableDeferred<Boolean>? = null
    private var dataChannelHeartbeatJob: Job? = null
    private var ringingTimeoutJob: Job? = null

    @Volatile private var localAudioTrack: AudioTrack? = null
    @Volatile private var localVideoTrack: VideoTrack? = null
    @Volatile private var remoteVideoTrack: VideoTrack? = null
    @Volatile private var videoCapturer: VideoCapturer? = null
    @Volatile private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var timerJob: Job? = null
    private var statsJob: Job? = null
    private var disconnectWatchdogJob: Job? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    @Volatile private var pendingRemoteOffer: SessionDescription? = null
    @Volatile private var pendingScreenProjectionIntent: Intent? = null
    @Volatile private var remoteDescriptionSet = false
    @Volatile private var lastAppliedOfferKey: String = ""
    private val pendingRemoteIceCandidates = mutableListOf<IceCandidate>()
    private val callMutex = kotlinx.coroutines.sync.Mutex()

    private val _callSession = MutableStateFlow(ActiveCallSession())
    val callSession: StateFlow<ActiveCallSession> = _callSession

    private val _incomingScreenShare = MutableStateFlow<IncomingScreenShareRequest?>(null)
    val incomingScreenShare: StateFlow<IncomingScreenShareRequest?> = _incomingScreenShare

    private val _hotspotRemoteBitmap = MutableStateFlow<android.graphics.Bitmap?>(null)
    val hotspotRemoteBitmap: StateFlow<android.graphics.Bitmap?> = _hotspotRemoteBitmap

    @Volatile private var hotspotMediaActive = false
    private var hotspotAudioJob: Job? = null
    private var hotspotAudioRecord: android.media.AudioRecord? = null
    private var hotspotAudioTrack: android.media.AudioTrack? = null
    private var hotspotVideoSink: org.webrtc.VideoSink? = null
    @Volatile private var lastHotspotFrameAtMs = 0L

    private val _dataChannelMessages = MutableSharedFlow<Pair<String, ByteArray>>(extraBufferCapacity = 256)
    val dataChannelMessages: SharedFlow<Pair<String, ByteArray>> = _dataChannelMessages

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val rendererLock = Any()
    @Volatile private var isRemoteSinkAttached = false
    @Volatile private var isLocalSinkAttached = false
    @Volatile private var cleanupJob: Job? = null

    fun bindLocalRenderer(local: SurfaceViewRenderer?) = synchronized(rendererLock) {
        if (local == null) return
        if (localRenderer != local) {
            if (isLocalSinkAttached) {
                localRenderer?.let { prev -> runCatching { localVideoTrack?.removeSink(prev) } }
                isLocalSinkAttached = false
            }
            localRenderer = local
            runCatching { local.setMirror(_callSession.value.usingFrontCamera) }
        }
        val track = localVideoTrack
        if (track != null && !isLocalSinkAttached) {
            runCatching {
                track.setEnabled(true)
                track.addSink(local)
                isLocalSinkAttached = true
            }
        }
    }

    fun unbindLocalRenderer(local: SurfaceViewRenderer?) = synchronized(rendererLock) {
        runCatching { local?.let { localVideoTrack?.removeSink(it) } }
        if (local == null || localRenderer == local) {
            localRenderer?.let { prev -> runCatching { localVideoTrack?.removeSink(prev) } }
            localRenderer = null
            isLocalSinkAttached = false
        }
    }

    fun bindRemoteRenderer(remote: SurfaceViewRenderer?) = synchronized(rendererLock) {
        if (remote == null) return
        if (remoteRenderer != remote) {
            if (isRemoteSinkAttached) {
                remoteRenderer?.let { prev -> runCatching { remoteVideoTrack?.removeSink(prev) } }
                isRemoteSinkAttached = false
            }
            remoteRenderer = remote
            runCatching { remote.setMirror(false) }
        }
        val track = remoteVideoTrack
        if (track != null && !isRemoteSinkAttached) {
            runCatching {
                track.setEnabled(true)
                track.addSink(remote)
                isRemoteSinkAttached = true
            }
        }
    }

    fun unbindRemoteRenderer(remote: SurfaceViewRenderer?) = synchronized(rendererLock) {
        runCatching { remote?.let { remoteVideoTrack?.removeSink(it) } }
        if (remote == null || remoteRenderer == remote) {
            remoteRenderer?.let { prev -> runCatching { remoteVideoTrack?.removeSink(prev) } }
            remoteRenderer = null
            isRemoteSinkAttached = false
        }
    }

    fun preWarmForCall(peerId: String) {
        scope.launch {
            runCatching { ensureInitialized() }
            runCatching { connectionManager.getPeerEndpoints(peerId) }
        }
    }

    fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) = synchronized(rendererLock) {
        runCatching {
            if (local != null) bindLocalRenderer(local)
            if (remote != null) bindRemoteRenderer(remote)
        }
    }

    private fun sendHybridSignal(type: String, targetPeerId: String, payload: JSONObject) {
        val frameJson = JSONObject().put("type", type).put("payload", payload)
        signalDispatcher.execute {
            runCatching {
                var delivered = false
                val localPeer = lanEngine.discoveredPeers.value[targetPeerId]
                if (localPeer != null) {
                    delivered = lanEngine.sendFrameToHost(
                        localPeer.host,
                        localPeer.tcpPort,
                        frameJson,
                        connectTimeoutMs = 900,
                        maxAttempts = 1
                    )
                }
                if (!delivered) {
                    val eps = kotlinx.coroutines.runBlocking {
                        connectionManager.getPeerEndpoints(targetPeerId)
                    }
                    for (ep in eps) {
                        val parts = ep.split(":")
                        val host = parts[0]
                        val port = parts.getOrNull(1)?.toIntOrNull() ?: LanTransportEngine.DEFAULT_TCP_PORT
                        if (lanEngine.sendFrameToHost(host, port, frameJson, connectTimeoutMs = 900, maxAttempts = 1)) {
                            delivered = true
                            break
                        }
                    }
                }
                if (!delivered) {
                    val gw = lanEngine.getActiveGatewayIp()
                    if (gw != null) {
                        lanEngine.sendFrameToHost(
                            gw,
                            LanTransportEngine.DEFAULT_TCP_PORT,
                            frameJson,
                            connectTimeoutMs = 900,
                            maxAttempts = 1
                        )
                    }
                }
            }
        }
        signaling.sendSignal(type = type, targetPeerId = targetPeerId, payload = payload)
    }

    suspend fun startOutgoingCall(
        peerId: String,
        peerName: String,
        callType: CallType,
        mediaProjectionPermissionData: Intent? = null
    ) = withContext(Dispatchers.IO) {
        callMutex.withLock {
            try {
                cleanupCall(notifyRemote = false)
                runCatching { cleanupJob?.join() }
                ensureInitialized()
            val callId = UUID.randomUUID().toString()
            val defaultSpeaker = (callType == CallType.VIDEO || callType == CallType.SCREEN_SHARE)
            _callSession.value = ActiveCallSession(
                callId = callId,
                peerId = peerId,
                peerName = peerName,
                callType = callType,
                state = CallState.OUTGOING_CALLING,
                cameraEnabled = callType != CallType.AUDIO,
                speakerOn = defaultSpeaker,
                isScreenSharing = callType == CallType.SCREEN_SHARE,
                iceRouteLabel = if (callType == CallType.SCREEN_SHARE) "Waiting for $peerName to approve..." else "Calling..."
            )

            configureAudioRouting(speakerOn = defaultSpeaker)
            if (callType == CallType.SCREEN_SHARE) {
                pendingScreenProjectionIntent = mediaProjectionPermissionData
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, com.sharyar.pulseshare.service.CallForegroundService::class.java)
                            .putExtra("title", "Screen Share with $peerName")
                            .putExtra("screenShare", true)
                    )
                }
                sendHybridSignal(
                    "screen_share_invite",
                    peerId,
                    JSONObject().put("callId", callId).put("callType", callType.name)
                )
                return@withLock
            }

            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, com.sharyar.pulseshare.service.CallForegroundService::class.java)
                        .putExtra("title", "Call with $peerName")
                        .putExtra("peerName", peerName)
                        .putExtra("callType", callType.name)
                )
            }
            NotificationHelper.startOutgoingRingback()
            sendHybridSignal(
                "call_invite",
                peerId,
                JSONObject().put("callId", callId).put("callType", callType.name)
            )
            // Small yield so previous PeerConnection/Camera hardware release completes cleanly before opening new one
            kotlinx.coroutines.delay(120)
            setupPeerConnection(peerId, callType, mediaProjectionPermissionData)
            createAndSendOffer(peerId, callId, callType != CallType.AUDIO)

            // 40-second outgoing call timeout watchdog
            ringingTimeoutJob?.cancel()
            ringingTimeoutJob = scope.launch {
                delay(40_000L)
                if ((_callSession.value.state == CallState.OUTGOING_CALLING || _callSession.value.state == CallState.OUTGOING_RINGING) && _callSession.value.callId == callId) {
                    Log.d(TAG, "Outgoing call timed out with no answer from peer")
                    NotificationHelper.stopCallRingtone(context)
                    NotificationHelper.playBusyTone(context, 2000L)
                    cleanupCall(notifyRemote = true)
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error starting outgoing call safely: ${e.message}", e)
            NotificationHelper.stopCallRingtone(context)
            NotificationHelper.playBusyTone(context, 1500L)
            cleanupCall(notifyRemote = false)
        }
        }
    }

    fun onIncomingCallInvite(
        fromPeerId: String,
        fromName: String,
        callId: String,
        callType: CallType
    ): Boolean {
        val cur = _callSession.value
        if (cur.callId == callId) {
            return false
        }
        if (cur.state != CallState.IDLE) {
            // Check for call glare: both users simultaneously called each other
            if (cur.peerId == fromPeerId && (cur.state == CallState.OUTGOING_RINGING || cur.state == CallState.OUTGOING_CALLING)) {
                val myId = crypto?.getOrCreateIdentity()?.peerId ?: ""
                if (myId.isNotBlank() && myId < fromPeerId) {
                    // This device yields to the peer's call to avoid collision
                    Log.d(TAG, "Resolving call glare: yielding to $fromPeerId")
                    cleanupCall(notifyRemote = false)
                    _callSession.value = ActiveCallSession(
                        callId = callId,
                        peerId = fromPeerId,
                        peerName = fromName,
                        callType = callType,
                        state = CallState.INCOMING_RINGING,
                        cameraEnabled = callType == CallType.VIDEO,
                        speakerOn = callType != CallType.AUDIO
                    )
                    NotificationHelper.startCallRingtone(context)
                    return true
                } else {
                    // The other peer should yield to our call
                    sendHybridSignal(
                        "call_reject",
                        fromPeerId,
                        JSONObject().put("callId", callId).put("reason", "GLARE_YIELD")
                    )
                    return false
                }
            }
            sendHybridSignal(
                "call_reject",
                fromPeerId,
                JSONObject().put("callId", callId).put("reason", "BUSY")
            )
            return false
        }
        _callSession.value = ActiveCallSession(
            callId = callId,
            peerId = fromPeerId,
            peerName = fromName,
            callType = callType,
            state = CallState.INCOMING_RINGING,
            cameraEnabled = callType == CallType.VIDEO,
            speakerOn = callType != CallType.AUDIO
        )
        // Immediately notify caller that our device is ringing
        sendHybridSignal("call_ringing", fromPeerId, JSONObject().put("callId", callId))
        NotificationHelper.startCallRingtone(context)

        // 35-second incoming call timeout watchdog
        ringingTimeoutJob?.cancel()
        ringingTimeoutJob = scope.launch {
            delay(35_000L)
            if (_callSession.value.state == CallState.INCOMING_RINGING && _callSession.value.callId == callId) {
                Log.d(TAG, "Incoming call ringing timed out (no answer)")
                NotificationHelper.stopCallRingtone(context)
                cleanupCall(notifyRemote = true)
            }
        }
        return true
    }

    fun onIncomingScreenShareInvite(
        fromPeerId: String,
        fromName: String,
        callId: String
    ): Boolean {
        val myId = crypto?.getOrCreateIdentity()?.peerId
        if (!myId.isNullOrBlank() && fromPeerId == myId) return false
        val curReq = _incomingScreenShare.value
        if (curReq?.callId == callId) return false
        val curSession = _callSession.value
        if (curSession.state != CallState.IDLE) {
            if (curSession.callId == callId || curSession.isScreenSharing) {
                return false
            }
            sendHybridSignal("call_reject", fromPeerId, JSONObject().put("callId", callId).put("reason", "BUSY"))
            return false
        }
        _incomingScreenShare.value = IncomingScreenShareRequest(
            callId = callId,
            fromPeerId = fromPeerId,
            fromName = fromName
        )
        return true
    }

    suspend fun acceptIncomingScreenShare() = runCatching {
        val req = _incomingScreenShare.value ?: return@runCatching
        _incomingScreenShare.value = null
        NotificationHelper.stopCallRingtone(context)
        _callSession.value = ActiveCallSession(
            callId = req.callId,
            peerId = req.fromPeerId,
            peerName = req.fromName,
            callType = CallType.SCREEN_SHARE,
            state = CallState.CONNECTING,
            cameraEnabled = false,
            speakerOn = true,
            isScreenSharing = false,
            iceRouteLabel = "Connecting screen share..."
        )
        runCatching { configureAudioRouting(true) }
        if (peerConnection == null) {
            setupPeerConnection(req.fromPeerId, CallType.SCREEN_SHARE, null)
        }
        sendHybridSignal("screen_share_accept", req.fromPeerId, JSONObject().put("callId", req.callId))
        pendingRemoteOffer?.let { sdp ->
            applyRemoteOfferAndSendAnswer(req.fromPeerId, req.callId, sdp, true)
            pendingRemoteOffer = null
        }
    }.onFailure {
        Log.e(TAG, "Error accepting incoming screen share: ${it.message}", it)
    }

    fun declineIncomingScreenShare() {
        val req = _incomingScreenShare.value ?: return
        _incomingScreenShare.value = null
        pendingRemoteOffer = null
        sendHybridSignal("screen_share_revoke", req.fromPeerId, JSONObject().put("callId", req.callId))
    }

    fun onRemoteRinging(callId: String) {
        val cur = _callSession.value
        if (cur.state == CallState.OUTGOING_CALLING && (callId.isBlank() || cur.callId == callId)) {
            _callSession.value = cur.copy(
                state = CallState.OUTGOING_RINGING,
                iceRouteLabel = "Ringing..."
            )
            NotificationHelper.startOutgoingRingback()
        }
    }

    fun onRemoteCallAccepted(callId: String) {
        NotificationHelper.stopCallRingtone(context)
        val cur = _callSession.value
        if ((cur.state == CallState.OUTGOING_RINGING || cur.state == CallState.OUTGOING_CALLING) && (callId.isBlank() || cur.callId == callId)) {
            _callSession.value = cur.copy(
                state = CallState.CONNECTING,
                iceRouteLabel = if (cur.callType == CallType.SCREEN_SHARE) "Approved — connecting screen..." else "Connecting media..."
            )
            scheduleHotspotMediaFallback(cur.peerId)
            val projIntent = pendingScreenProjectionIntent
            if (cur.callType == CallType.SCREEN_SHARE && projIntent != null && peerConnection == null) {
                pendingScreenProjectionIntent = null
                scope.launch {
                    runCatching {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, com.sharyar.pulseshare.service.CallForegroundService::class.java)
                                .putExtra("title", "Screen Share with ${cur.peerName}")
                                .putExtra("screenShare", true)
                        )
                    }
                    delay(300)
                    setupPeerConnection(cur.peerId, CallType.SCREEN_SHARE, projIntent)
                    createAndSendOffer(cur.peerId, cur.callId, includeVideo = true)
                }
            } else if (cur.callType != CallType.SCREEN_SHARE) {
                val pc = peerConnection
                val localSdp = pc?.localDescription
                if (localSdp != null) {
                    sendHybridSignal(
                        "rtc_offer",
                        cur.peerId,
                        JSONObject()
                            .put("callId", cur.callId)
                            .put("sdp", localSdp.description)
                            .put("dataOnly", false)
                    )
                }
            }
        }
    }

    suspend fun acceptIncomingCall() {
        val cur = _callSession.value
        if (cur.state != CallState.INCOMING_RINGING) return
        callMutex.withLock {
            val latest = _callSession.value
            if (latest.state != CallState.INCOMING_RINGING) return@withLock
            try {
                ensureInitialized()
                NotificationHelper.stopCallRingtone(context)
                runCatching {
                    val fgsIntent = android.content.Intent(context, com.sharyar.pulseshare.service.CallForegroundService::class.java).apply {
                        putExtra("peerName", latest.peerName)
                        putExtra("callType", latest.callType.name)
                        putExtra("video", latest.callType == CallType.VIDEO)
                    }
                    androidx.core.content.ContextCompat.startForegroundService(context, fgsIntent)
                }
                val defaultSpeaker = (latest.callType == CallType.VIDEO || latest.callType == CallType.SCREEN_SHARE)
                _callSession.value = latest.copy(state = CallState.CONNECTING, speakerOn = defaultSpeaker)
                scheduleHotspotMediaFallback(latest.peerId)
                runCatching { configureAudioRouting(speakerOn = defaultSpeaker) }

                val acceptType = if (latest.callType == CallType.SCREEN_SHARE) "screen_share_accept" else "call_accept"
                sendHybridSignal(acceptType, latest.peerId, JSONObject().put("callId", latest.callId))

                if (peerConnection == null) {
                    runCatching { cleanupJob?.join() }
                    setupPeerConnection(latest.peerId, latest.callType, null)
                }
                pendingRemoteOffer?.let { sdp ->
                    applyRemoteOfferAndSendAnswer(latest.peerId, latest.callId, sdp, latest.callType != CallType.AUDIO)
                    pendingRemoteOffer = null
                }
            } catch (e: Throwable) {
                Log.e(TAG, "acceptIncomingCall handled error: ${e.message}", e)
                _callSession.value = latest.copy(
                    state = CallState.ENDED,
                    iceRouteLabel = "Failed: ${e.message ?: "Hardware error"}"
                )
                scope.launch {
                    delay(2000L)
                    cleanupCall(notifyRemote = true)
                }
            }
        }
    }

    fun rejectIncomingCall() {
        NotificationHelper.stopCallRingtone(context)
        val cur = _callSession.value
        if (cur.peerId.isNotBlank()) {
            sendHybridSignal("call_reject", cur.peerId, JSONObject().put("callId", cur.callId))
        }
        cleanupCall(notifyRemote = false)
    }

    fun endCall() {
        cleanupCall(notifyRemote = true)
    }

    /**
     * Switches an active Audio or Video call directly into Screen Sharing without dropping the call.
     */
    fun switchToScreenShareDuringCall(mediaProjectionIntent: Intent) {
        val cur = _callSession.value
        val pc = peerConnection ?: return
        if (cur.state == CallState.IDLE) return

        scope.launch {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, com.sharyar.pulseshare.service.CallForegroundService::class.java)
                        .putExtra("title", "Screen Share with ${cur.peerName}")
                        .putExtra("screenShare", true)
                )
            }
            delay(300)
            runCatching { localRenderer?.let { localVideoTrack?.removeSink(it) } }
            runCatching { videoCapturer?.stopCapture() }
            runCatching { videoCapturer?.dispose() }
            runCatching { surfaceTextureHelper?.dispose() }
            videoCapturer = null
            surfaceTextureHelper = null

            val dm = context.resources.displayMetrics
            val sw = (minOf(dm.widthPixels, 720) and 0xFFFE).coerceAtLeast(360)
            val sh = ((sw * dm.heightPixels / dm.widthPixels.coerceAtLeast(1)) and 0xFFFE).coerceAtLeast(640)
            val screenCapturer = runCatching {
                ScreenCapturerAndroid(
                    mediaProjectionIntent,
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            switchBackToCameraDuringCall()
                        }
                    }
                )
            }.onFailure { Log.e(TAG, "In-call ScreenCapturerAndroid init failed: ${it.message}", it) }.getOrNull()
            if (screenCapturer == null) {
                Log.w(TAG, "Cannot start screen capture - capturer is null")
                return@launch
            }
            val sth = runCatching { SurfaceTextureHelper.create("PulseScreenThread", eglBase.eglBaseContext) }.getOrNull() ?: return@launch
            surfaceTextureHelper = sth
            val videoSource = factory.createVideoSource(true)
            runCatching { screenCapturer.initialize(sth, context, videoSource.capturerObserver) }
            runCatching { screenCapturer.startCapture(sw, sh, 15) }
            videoCapturer = screenCapturer

            val screenTrack = factory.createVideoTrack("pulseshare_video", videoSource).apply { setEnabled(true) }
            localVideoTrack = screenTrack

            val existingVideoSender = runCatching { pc.senders.firstOrNull { it.track()?.kind() == "video" } }.getOrNull()
            if (existingVideoSender != null) {
                runCatching { existingVideoSender.setTrack(screenTrack, true) }
            } else {
                runCatching {
                    pc.addTrack(screenTrack, listOf("pulseshare_stream"))
                    createAndSendOffer(cur.peerId, cur.callId, includeVideo = true)
                }
            }
            _callSession.value = cur.copy(
                callType = CallType.SCREEN_SHARE,
                isScreenSharing = true,
                cameraEnabled = true,
                speakerOn = true
            )
            if (hotspotMediaActive) attachHotspotVideoSink(cur.peerId, screenTrack)
        }
    }

    fun switchBackToCameraDuringCall() {
        val cur = _callSession.value
        val pc = peerConnection ?: return
        if (cur.state == CallState.IDLE) return

        scope.launch {
            runCatching { videoCapturer?.stopCapture() }
            runCatching { videoCapturer?.dispose() }
            runCatching { surfaceTextureHelper?.dispose() }
            videoCapturer = null
            surfaceTextureHelper = null

            val cam = createCameraCapturer()
            if (cam != null && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                val sth = runCatching { SurfaceTextureHelper.create("PulseCamThread", eglBase.eglBaseContext) }.getOrNull() ?: return@launch
                surfaceTextureHelper = sth
                val videoSource = factory.createVideoSource(false)
                runCatching { cam.initialize(sth, context, videoSource.capturerObserver) }
                runCatching { cam.startCapture(1280, 720, 30) }
                videoCapturer = cam
                val camTrack = factory.createVideoTrack("pulseshare_video", videoSource).apply { setEnabled(true) }
                localVideoTrack = camTrack
                synchronized(rendererLock) {
                    val ren = localRenderer
                    if (ren != null && !isLocalSinkAttached) {
                        runCatching {
                            camTrack.addSink(ren)
                            isLocalSinkAttached = true
                        }
                    }
                }
                val existingVideoSender = runCatching { pc.senders.firstOrNull { it.track()?.kind() == "video" } }.getOrNull()
                if (existingVideoSender != null) {
                    runCatching { existingVideoSender.setTrack(camTrack, true) }
                } else {
                    runCatching {
                        pc.addTrack(camTrack, listOf("pulseshare_stream"))
                        createAndSendOffer(cur.peerId, cur.callId, includeVideo = true)
                    }
                }
                _callSession.value = cur.copy(callType = CallType.VIDEO, isScreenSharing = false, cameraEnabled = true)
                if (hotspotMediaActive) attachHotspotVideoSink(cur.peerId, camTrack)
            } else {
                runCatching { localVideoTrack?.setEnabled(false) }
                _callSession.value = cur.copy(callType = CallType.AUDIO, isScreenSharing = false, cameraEnabled = false)
            }
        }
    }

    fun restartIceIfInCall() {
        if (_callSession.value.state == CallState.CONNECTED || _callSession.value.state == CallState.RECONNECTING) {
            runCatching { peerConnection?.restartIce() }
        }
    }

    fun toggleMic(): Boolean {
        val next = !_callSession.value.micMuted
        runCatching { localAudioTrack?.setEnabled(!next) }
        _callSession.value = _callSession.value.copy(micMuted = next)
        return next
    }

    fun toggleCamera(): Boolean {
        val next = !_callSession.value.cameraEnabled
        runCatching { localVideoTrack?.setEnabled(next) }
        _callSession.value = _callSession.value.copy(cameraEnabled = next)
        return next
    }

    fun switchCamera() {
        val cam = videoCapturer as? CameraVideoCapturer ?: return
        runCatching {
            cam.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                    synchronized(rendererLock) {
                        runCatching { localRenderer?.setMirror(isFrontCamera) }
                    }
                    _callSession.value = _callSession.value.copy(usingFrontCamera = isFrontCamera)
                }

                override fun onCameraSwitchError(err: String?) {}
            })
        }
    }

    fun toggleSpeaker(): Boolean {
        val next = !_callSession.value.speakerOn
        configureAudioRouting(next)
        _callSession.value = _callSession.value.copy(speakerOn = next)
        return next
    }

    fun handleRemoteOffer(fromPeerId: String, sdpText: String, isDataOnly: Boolean = false) {
        val sdp = SessionDescription(SessionDescription.Type.OFFER, sdpText)
        if (isDataOnly) {
            scope.launch {
                val sess = createDataOnlySession(fromPeerId) ?: return@launch
                runCatching {
                    sess.pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            sess.remoteDescSet = true
                            val copy: List<IceCandidate>
                            synchronized(sess.pendingIce) {
                                copy = sess.pendingIce.toList()
                                sess.pendingIce.clear()
                            }
                            copy.forEach { runCatching { sess.pc.addIceCandidate(it) } }
                            val constraints = MediaConstraints().apply {
                                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
                                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                            }
                            runCatching {
                                sess.pc.createAnswer(object : SimpleSdpObserver() {
                                    override fun onCreateSuccess(ans: SessionDescription) {
                                        runCatching { sess.pc.setLocalDescription(SimpleSdpObserver(), ans) }
                                        sendHybridSignal(
                                            "rtc_answer",
                                            fromPeerId,
                                            JSONObject().put("callId", "dc").put("sdp", ans.description).put("dataOnly", true)
                                        )
                                    }
                                }, constraints)
                            }
                        }
                    }, sdp)
                }
            }
            return
        }
        val curState = _callSession.value.state
        if (curState == CallState.IDLE || curState == CallState.INCOMING_RINGING) {
            pendingRemoteOffer = sdp
            return
        }
        val offerHasVideo = sdpText.contains("m=video")
        if (offerHasVideo && _callSession.value.callType == CallType.AUDIO) {
            _callSession.value = _callSession.value.copy(callType = CallType.SCREEN_SHARE)
        }
        scope.launch {
            callMutex.withLock {
                val activeState = _callSession.value.state
                if (activeState == CallState.IDLE || activeState == CallState.INCOMING_RINGING) {
                    pendingRemoteOffer = sdp
                    return@withLock
                }
                if (peerConnection == null) {
                    runCatching { cleanupJob?.join() }
                    setupPeerConnection(fromPeerId, _callSession.value.callType, null)
                }
                applyRemoteOfferAndSendAnswer(
                    fromPeerId,
                    _callSession.value.callId,
                    sdp,
                    _callSession.value.callType != CallType.AUDIO || offerHasVideo
                )
            }
        }
    }

    fun handleRemoteAnswer(
        sdpText: String,
        fromPeerId: String? = null,
        isDataOnly: Boolean = false,
        callId: String = ""
    ) {
        val sdp = SessionDescription(SessionDescription.Type.ANSWER, sdpText)
        val routeToData = isDataOnly || callId == "dc"
        val dataSess = if (routeToData) fromPeerId?.let { dataSessions[it] } else null
        if (dataSess != null && runCatching { dataSess.pc.signalingState() }.getOrNull() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
            runCatching {
                dataSess.pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        dataSess.remoteDescSet = true
                        val copy: List<IceCandidate>
                        synchronized(dataSess.pendingIce) {
                            copy = dataSess.pendingIce.toList()
                            dataSess.pendingIce.clear()
                        }
                        copy.forEach { runCatching { dataSess.pc.addIceCandidate(it) } }
                    }
                }, sdp)
            }
            return
        }
        if (routeToData) return
        val pc = peerConnection ?: return
        if (runCatching { pc.signalingState() }.getOrNull() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
            return
        }
        runCatching {
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    if (peerConnection === pc) {
                        flushPendingRemoteCandidates()
                    }
                }
            }, sdp)
        }
    }

    fun handleRemoteIceCandidate(
        sdpMid: String,
        sdpMLineIndex: Int,
        candidate: String,
        fromPeerId: String? = null,
        isDataOnly: Boolean = false,
        callId: String = ""
    ) {
        if (candidate.isBlank()) return
        val ice = IceCandidate(sdpMid.ifBlank { null }, sdpMLineIndex, candidate)
        val routeToData = isDataOnly || callId == "dc"
        val dataSess = if (routeToData || (fromPeerId != null && _callSession.value.peerId != fromPeerId)) {
            fromPeerId?.let { dataSessions[it] }
        } else null
        if (dataSess != null) {
            synchronized(dataSess.pendingIce) {
                if (dataSess.remoteDescSet) {
                    runCatching { dataSess.pc.addIceCandidate(ice) }
                } else {
                    dataSess.pendingIce.add(ice)
                }
            }
            return
        }
        if (routeToData) return
        val pc = peerConnection
        if (pc != null && remoteDescriptionSet) {
            runCatching { pc.addIceCandidate(ice) }
        } else {
            synchronized(pendingRemoteIceCandidates) {
                pendingRemoteIceCandidates.add(ice)
            }
        }
    }

    private fun flushPendingRemoteCandidates() {
        remoteDescriptionSet = true
        val pc = peerConnection ?: return
        val copy: List<IceCandidate>
        synchronized(pendingRemoteIceCandidates) {
            copy = pendingRemoteIceCandidates.toList()
            pendingRemoteIceCandidates.clear()
        }
        copy.forEach { ice -> runCatching { pc.addIceCandidate(ice) } }
    }

    /**
     * Ensures a WebRTC DataChannel is open with [peerId] for WAN direct P2P / TURN file & message transfer.
     */
    suspend fun ensureDataChannelOpen(peerId: String): Boolean {
        val existingSession = dataSessions[peerId]
        if (existingSession?.dc?.state() == DataChannel.State.OPEN) {
            return true
        }
        val existing = dataChannel
        if (existing != null && existing.state() == DataChannel.State.OPEN && activeDataPeerId == peerId) {
            return true
        }
        val sess = createDataOnlySession(peerId) ?: return false
        val ready = CompletableDeferred<Boolean>()
        sess.openDeferred = ready
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }
        sess.pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                sess.pc.setLocalDescription(SimpleSdpObserver(), sdp)
                sendHybridSignal(
                    "rtc_offer",
                    peerId,
                    JSONObject()
                        .put("callId", "dc")
                        .put("sdp", sdp.description)
                        .put("dataOnly", true)
                )
            }
        }, constraints)
        return withTimeoutOrNull(12_000L) { ready.await() } == true
    }

    fun isDataChannelOpenFor(peerId: String): Boolean {
        if (dataSessions[peerId]?.dc?.state() == DataChannel.State.OPEN) return true
        val dc = dataChannel ?: return false
        return activeDataPeerId == peerId && dc.state() == DataChannel.State.OPEN
    }

    fun sendDataChannelBytesTo(peerId: String, bytes: ByteArray): Boolean {
        val peerDc = dataSessions[peerId]?.dc
        if (peerDc != null && peerDc.state() == DataChannel.State.OPEN) {
            return peerDc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
        }
        val dc = dataChannel ?: return false
        if (activeDataPeerId != peerId || dc.state() != DataChannel.State.OPEN) return false
        return dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
    }

    fun sendDataChannelBytes(bytes: ByteArray): Boolean {
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        return dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
    }

    private suspend fun createDataOnlySession(peerId: String): PeerSession? {
        dataSessions[peerId]?.let { existing ->
            val st = runCatching { existing.pc.iceConnectionState() }.getOrNull()
            if (st != null && st != PeerConnection.IceConnectionState.CLOSED && st != PeerConnection.IceConnectionState.FAILED) {
                return existing
            }
            existing.heartbeatJob?.cancel()
            runCatching { existing.dc?.close() }
            runCatching { existing.pc.dispose() }
            dataSessions.remove(peerId)
        }
        val rtcIceServers = mutableListOf<PeerConnection.IceServer>()
        val iceConfigs = kotlinx.coroutines.withTimeoutOrNull(450L) { apiClient.getIceServers().getOrNull() }.orEmpty()
        iceConfigs.forEach { cfg ->
            val builder = PeerConnection.IceServer.builder(cfg.urls)
            if (!cfg.username.isNullOrBlank()) builder.setUsername(cfg.username)
            if (!cfg.credential.isNullOrBlank()) builder.setPassword(cfg.credential)
            rtcIceServers.add(builder.createIceServer())
        }
        if (rtcIceServers.none { it.uri.startsWith("stun:") }) {
            rtcIceServers.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        }
        val rtcConfig = PeerConnection.RTCConfiguration(rtcIceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        var sessionRef: PeerSession? = null
        val pc = runCatching { factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                sendHybridSignal(
                    "rtc_ice_candidate",
                    peerId,
                    JSONObject()
                        .put("sdpMid", c.sdpMid ?: "")
                        .put("sdpMLineIndex", c.sdpMLineIndex)
                        .put("candidate", c.sdp ?: "")
                        .put("dataOnly", true)
                        .put("callId", "dc")
                )
            }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                if (state == PeerConnection.IceConnectionState.CONNECTED || state == PeerConnection.IceConnectionState.COMPLETED) {
                    connectionManager.updateWebRtcRoute(peerId, ConnectionType.DIRECT_P2P, 28)
                } else if (state == PeerConnection.IceConnectionState.FAILED || state == PeerConnection.IceConnectionState.CLOSED) {
                    connectionManager.updateWebRtcRoute(peerId, null, null)
                }
            }
            override fun onDataChannel(dc: DataChannel) {
                sessionRef?.let { attachSessionDataChannel(it, dc) }
            }
            override fun onTrack(t: RtpTransceiver?) {}
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {}
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onRenegotiationNeeded() {}
        }) }.getOrNull() ?: return null
        val sess = PeerSession(peerId = peerId, pc = pc)
        sessionRef = sess
        dataSessions[peerId] = sess
        val dcInit = DataChannel.Init().apply { ordered = true }
        pc.createDataChannel("pulseshare-p2p", dcInit)?.let { attachSessionDataChannel(sess, it) }
        return sess
    }

    private fun attachSessionDataChannel(sess: PeerSession, dc: DataChannel) {
        sess.dc = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(prev: Long) {}
            override fun onStateChange() {
                val state = runCatching { dc.state() }.getOrNull() ?: return
                if (state == DataChannel.State.OPEN) {
                    sess.openDeferred?.complete(true)
                    sess.heartbeatJob?.cancel()
                    sess.heartbeatJob = scope.launch {
                        while (isActive && runCatching { dc.state() }.getOrNull() == DataChannel.State.OPEN) {
                            val ping = JSONObject().put("type", "dc_ping").put("sentAtMs", System.currentTimeMillis())
                                .toString().toByteArray(Charsets.UTF_8)
                            runCatching { dc.send(DataChannel.Buffer(ByteBuffer.wrap(ping), false)) }
                            delay(6000L)
                        }
                    }
                } else if (state == DataChannel.State.CLOSED) {
                    sess.heartbeatJob?.cancel()
                    sess.heartbeatJob = null
                    connectionManager.updateWebRtcRoute(sess.peerId, null, null)
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                _dataChannelMessages.tryEmit(sess.peerId to bytes)
            }
        })
    }

    /**
     * High-speed raw binary file streaming over WebRTC DataChannel with SCTP flow control.
     * Frame format: [4-byte headerLen][UTF-8 JSON header][optional raw binary chunk bytes]
     */
    suspend fun streamFileOverDataChannel(
        transferId: String,
        file: File,
        mimeType: String,
        sha256: String,
        isPaused: () -> Boolean,
        isCancelled: () -> Boolean,
        targetPeerId: String? = null,
        onProgress: suspend (Long, Long, Long) -> Unit
    ): Result<String> = runCatching {
        val dc = (targetPeerId?.let { dataSessions[it]?.dc } ?: dataChannel) ?: error("WebRTC DataChannel unavailable")
        require(dc.state() == DataChannel.State.OPEN) { "WebRTC DataChannel not open" }

        val total = file.length()
        val startJson = JSONObject().apply {
            put("type", "dc_bin_start")
            put("transferId", transferId)
            put("fileName", file.name)
            put("mimeType", mimeType)
            put("totalBytes", total)
            put("sha256", sha256)
        }.toString().toByteArray(Charsets.UTF_8)
        sendBinaryFrameTo(dc, startJson, ByteArray(0), 0)

        val buf = ByteArray(128 * 1024)
        var sent = 0L
        val t0 = System.currentTimeMillis()
        var lastEmit = t0
        val chunkMeta = JSONObject().put("type", "dc_bin_chunk").put("transferId", transferId)
            .toString().toByteArray(Charsets.UTF_8)

        BufferedInputStream(FileInputStream(file), 512 * 1024).use { bis ->
            while (sent < total) {
                if (isCancelled()) error("Transfer cancelled")
                if (isPaused()) error("Transfer paused")
                while (dc.bufferedAmount() > 12 * 1024 * 1024) {
                    if (isCancelled()) error("Transfer cancelled")
                    delay(4)
                }
                val n = bis.read(buf)
                if (n <= 0) break
                sendBinaryFrameTo(dc, chunkMeta, buf, n)
                sent += n
                val now = System.currentTimeMillis()
                if (now - lastEmit > 150 || sent == total) {
                    lastEmit = now
                    val sec = ((now - t0).coerceAtLeast(1L)) / 1000.0
                    val bps = (sent / sec).toLong()
                    onProgress(sent, total, bps)
                }
            }
        }

        val endJson = JSONObject().put("type", "dc_bin_end").put("transferId", transferId)
            .toString().toByteArray(Charsets.UTF_8)
        sendBinaryFrameTo(dc, endJson, ByteArray(0), 0)
        if (_callSession.value.isTurnRelay) "TURN Relay Fallback" else "WebRTC Direct P2P"
    }

    private fun sendBinaryFrameTo(dc: DataChannel?, headerBytes: ByteArray, payload: ByteArray, payloadLen: Int) {
        val bb = ByteBuffer.allocate(4 + headerBytes.size + payloadLen)
        bb.putInt(headerBytes.size)
        bb.put(headerBytes)
        if (payloadLen > 0) bb.put(payload, 0, payloadLen)
        bb.flip()
        dc?.send(DataChannel.Buffer(bb, true))
    }

    private suspend fun setupPeerConnection(
        peerId: String,
        callType: CallType,
        mediaProjectionIntent: Intent?,
        dataOnly: Boolean = false
    ) {
        remoteDescriptionSet = false
        lastAppliedOfferKey = ""
        activeDataPeerId = peerId
        val rtcIceServers = mutableListOf<PeerConnection.IceServer>()

        val isLocalDirect = lanEngine.isHotspotInterfaceActive() ||
            lanEngine.discoveredPeers.value.containsKey(peerId) ||
            !signaling.connected.value

        val iceConfigs = if (isLocalDirect) emptyList() else {
            kotlinx.coroutines.withTimeoutOrNull(450L) { apiClient.getIceServers().getOrNull() }.orEmpty()
        }
        iceConfigs.forEach { cfg ->
            val b = PeerConnection.IceServer.builder(cfg.urls)
            cfg.username?.let { b.setUsername(it) }
            cfg.credential?.let { b.setPassword(it) }
            rtcIceServers.add(b.createIceServer())
        }

        val customTurn = customTurnProvider()
        if (customTurn.url.isNotBlank()) {
            val tb = PeerConnection.IceServer.builder(customTurn.url)
            if (customTurn.username.isNotBlank()) tb.setUsername(customTurn.username)
            if (customTurn.credential.isNotBlank()) tb.setPassword(customTurn.credential)
            rtcIceServers.add(tb.createIceServer())
        } else if (!isLocalDirect && iceConfigs.isEmpty()) {
            // Standard Google/Cloudflare STUN
        }

        if (signaling.connected.value) {
            val stunList = listOf(
                defaultStunProvider(),
                "stun:stun.l.google.com:19302",
                "stun:stun1.l.google.com:19302",
                "stun:stun2.l.google.com:19302",
                "stun:stun.cloudflare.com:3478"
            ).filter { it.isNotBlank() }.distinct()
            rtcIceServers.add(PeerConnection.IceServer.builder(stunList).createIceServer())
        }

        val rtcConfig = PeerConnection.RTCConfiguration(rtcIceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            iceCandidatePoolSize = 0
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        var sessionRef: PeerSession? = null
        val pc = runCatching { factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                runCatching {
                    sendHybridSignal(
                        "rtc_ice_candidate",
                        peerId,
                        JSONObject()
                            .put("sdpMid", candidate.sdpMid ?: "")
                            .put("sdpMLineIndex", candidate.sdpMLineIndex)
                            .put("candidate", candidate.sdp ?: "")
                            .put("dataOnly", dataOnly)
                            .put("callId", _callSession.value.callId)
                    )
                }
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                runCatching {
                    if (newState == PeerConnection.PeerConnectionState.CONNECTED && !dataOnly) {
                        disconnectWatchdogJob?.cancel()
                        NotificationHelper.stopCallRingtone(context)
                        if (_callSession.value.state != CallState.CONNECTED) {
                            _callSession.value = _callSession.value.copy(state = CallState.CONNECTED)
                            startCallTimers(peerId)
                        }
                    }
                }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                runCatching {
                    Log.d(TAG, "ICE state -> $newState")
                    when (newState) {
                        PeerConnection.IceConnectionState.CHECKING -> {
                            if (!dataOnly) {
                                _callSession.value = _callSession.value.copy(iceRouteLabel = "Negotiating ICE...")
                                scheduleHotspotMediaFallback(peerId)
                            }
                        }

                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> {
                            iceCheckingWatchdogJob?.cancel()
                            disconnectWatchdogJob?.cancel()
                            if (!dataOnly) {
                                NotificationHelper.stopCallRingtone(context)
                                _callSession.value = _callSession.value.copy(state = CallState.CONNECTED)
                                startCallTimers(peerId)
                            }
                        }

                        PeerConnection.IceConnectionState.DISCONNECTED -> {
                            if (!dataOnly) {
                                _callSession.value = _callSession.value.copy(
                                    state = CallState.RECONNECTING,
                                    iceRouteLabel = "Reconnecting..."
                                )
                                disconnectWatchdogJob?.cancel()
                                disconnectWatchdogJob = scope.launch {
                                    delay(6000)
                                    if (_callSession.value.state == CallState.RECONNECTING) {
                                        connectionManager.updateWebRtcRoute(peerId, ConnectionType.RECONNECTING, null)
                                    }
                                    delay(3500)
                                    if (_callSession.value.state == CallState.RECONNECTING) {
                                        cleanupCall(notifyRemote = false)
                                    }
                                }
                            } else {
                                disconnectWatchdogJob?.cancel()
                                disconnectWatchdogJob = scope.launch {
                                    delay(6000)
                                    connectionManager.updateWebRtcRoute(peerId, ConnectionType.RECONNECTING, null)
                                }
                            }
                        }

                        PeerConnection.IceConnectionState.FAILED -> {
                            if (!dataOnly) {
                                _callSession.value = _callSession.value.copy(
                                    state = CallState.RECONNECTING,
                                    iceRouteLabel = "ICE failed — restarting..."
                                )
                                disconnectWatchdogJob?.cancel()
                                disconnectWatchdogJob = scope.launch {
                                    delay(8500)
                                    if (_callSession.value.state == CallState.RECONNECTING) {
                                        cleanupCall(notifyRemote = false)
                                    }
                                }
                            }
                            runCatching { peerConnection?.restartIce() }
                        }

                        PeerConnection.IceConnectionState.CLOSED -> {
                            if (!dataOnly && peerConnection != null && _callSession.value.state != CallState.IDLE) {
                                cleanupCall(notifyRemote = false)
                            }
                        }

                        else -> Unit
                    }
                }.onFailure { Log.e(TAG, "onIceConnectionChange handled error: ${it.message}", it) }
            }

            override fun onDataChannel(dc: DataChannel) {
                runCatching { attachDataChannel(peerId, dc) }
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                runCatching {
                    val track = transceiver?.receiver?.track()
                    handleRemoteTrack(track)
                }
            }

            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
                runCatching { handleRemoteTrack(receiver?.track()) }
            }

            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {
                runCatching {
                    s?.videoTracks?.forEach { handleRemoteTrack(it) }
                    s?.audioTracks?.forEach { handleRemoteTrack(it) }
                }
            }
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onRenegotiationNeeded() {}
        }) }.getOrNull() ?: return

        peerConnection = pc

        if (!dataOnly) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                val audioConstraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation2", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googDAEchoCancellation", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression2", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googTypingNoiseDetection", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
                }
                runCatching {
                    val audioSource = factory.createAudioSource(audioConstraints)
                    val audioTrack = factory.createAudioTrack("pulseshare_audio", audioSource).apply {
                        setEnabled(true)
                        setVolume(1.0)
                    }
                    localAudioTrack = audioTrack
                    pc.addTrack(audioTrack, listOf("pulseshare_stream"))
                }.onFailure { Log.e(TAG, "Audio track setup failed: ${it.message}", it) }
            }

            if (callType == CallType.SCREEN_SHARE && mediaProjectionIntent != null) {
                val dm = context.resources.displayMetrics
                val sw = (minOf(dm.widthPixels, 1080) and 0xFFFE).coerceAtLeast(480)
                val sh = ((sw * dm.heightPixels / dm.widthPixels.coerceAtLeast(1)) and 0xFFFE).coerceAtLeast(800)
                val screenCapturer = runCatching {
                    ScreenCapturerAndroid(
                        mediaProjectionIntent,
                        object : MediaProjection.Callback() {
                            override fun onStop() {
                                endCall()
                            }
                        }
                    )
                }.onFailure { Log.e(TAG, "ScreenCapturerAndroid init failed: ${it.message}", it) }.getOrNull()
                if (screenCapturer != null) {
                    startVideoCapturer(pc, screenCapturer, sw, sh, 30, maxBitrateBps = 6_000_000)
                }
            } else if (callType == CallType.VIDEO) {
                var capturerStarted = false
                val isLocal = lanEngine.isHotspotInterfaceActive() || lanEngine.discoveredPeers.value.containsKey(peerId)
                val targetBitrate = if (isLocal) 12_000_000 else 6_000_000
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    runCatching {
                        createCameraCapturer()?.let { cam ->
                            startVideoCapturer(pc, cam, 1280, 720, 30, maxBitrateBps = targetBitrate)
                            capturerStarted = true
                        }
                    }.onFailure { Log.e(TAG, "Camera capturer startup failed: ${it.message}", it) }
                }
                if (!capturerStarted) {
                    runCatching {
                        pc.addTransceiver(
                            org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
                        )
                    }
                }
            }
        }

        val dcInit = DataChannel.Init().apply { ordered = true }
        pc.createDataChannel("pulseshare-p2p", dcInit)?.let { attachDataChannel(peerId, it) }
    }

    private fun handleRemoteTrack(track: org.webrtc.MediaStreamTrack?) {
        runCatching {
            if (track is AudioTrack) {
                track.setEnabled(true)
                track.setVolume(1.0)
            } else if (track is VideoTrack) {
                track.setEnabled(true)
                synchronized(rendererLock) {
                    val sameTrack = (remoteVideoTrack === track)
                    if (!sameTrack && isRemoteSinkAttached) {
                        remoteRenderer?.let { prev -> runCatching { remoteVideoTrack?.removeSink(prev) } }
                        isRemoteSinkAttached = false
                    }
                    remoteVideoTrack = track
                    val renderer = remoteRenderer
                    if (renderer != null && !isRemoteSinkAttached) {
                        runCatching {
                            track.addSink(renderer)
                            isRemoteSinkAttached = true
                        }
                    }
                }
            }
        }.onFailure { Log.e(TAG, "handleRemoteTrack failed: ${it.message}", it) }
    }

    private fun startVideoCapturer(
        pc: PeerConnection,
        capturer: VideoCapturer,
        w: Int,
        h: Int,
        fps: Int,
        maxBitrateBps: Int = 2_000_000
    ) {
        runCatching {
            videoCapturer = capturer
            val sth = SurfaceTextureHelper.create("PulseCaptureThread", eglBase.eglBaseContext)
                ?: run {
                    Log.e(TAG, "SurfaceTextureHelper.create returned null")
                    return
                }
            surfaceTextureHelper = sth
            val videoSource = factory.createVideoSource(capturer.isScreencast)
            capturer.initialize(sth, context, videoSource.capturerObserver)

            // Try ladder of common capture formats so front/back cameras never fail silently
            val formatLadder = if (capturer.isScreencast) {
                listOf(
                    Triple(w, h, fps),
                    Triple(1920, 1080, fps),
                    Triple(1280, 720, fps),
                    Triple(960, 540, fps)
                )
            } else {
                listOf(
                    Triple(w, h, fps),
                    Triple(1920, 1080, 30),
                    Triple(1280, 720, 30),
                    Triple(960, 540, 30),
                    Triple(640, 480, 30),
                    Triple(480, 360, 24)
                )
            }
            var captureStarted = false
            for (fmt in formatLadder) {
                val ok = runCatching {
                    capturer.startCapture(fmt.first, fmt.second, fmt.third)
                    true
                }.getOrDefault(false)
                if (ok) {
                    captureStarted = true
                    Log.d(TAG, "Video capturer started at ${fmt.first}x${fmt.second}@${fmt.third}fps")
                    break
                }
            }
            if (!captureStarted) {
                runCatching { capturer.startCapture(w, h, fps) }
            }

            val track = factory.createVideoTrack("pulseshare_video", videoSource).apply { setEnabled(true) }
            localVideoTrack = track
            synchronized(rendererLock) {
                val ren = localRenderer
                if (ren != null) {
                    runCatching {
                        track.addSink(ren)
                        isLocalSinkAttached = true
                    }
                }
            }
        val existingSender = pc.senders.firstOrNull { it.track()?.kind() == "video" }
            ?: pc.senders.firstOrNull { it.track() == null }
        val sender = if (existingSender != null) {
            runCatching { existingSender.setTrack(track, true) }
            existingSender
        } else {
            pc.addTrack(track, listOf("pulseshare_stream"))
        }
        runCatching {
            val params = sender?.parameters
            if (params != null) {
                params.degradationPreference = if (capturer.isScreencast) {
                    RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                } else {
                    RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
                }
                params.encodings.forEach { enc ->
                    enc.maxBitrateBps = maxBitrateBps
                    enc.minBitrateBps = if (capturer.isScreencast) 1_500_000 else 300_000
                    enc.maxFramerate = fps
                }
                sender.parameters = params
            }
        }
        }.onFailure { Log.e(TAG, "startVideoCapturer failed: ${it.message}", it) }
    }

    private fun createCameraCapturer(): VideoCapturer? {
        val cam2 = runCatching {
            if (Camera2Enumerator.isSupported(context)) {
                val enumerator = Camera2Enumerator(context)
                val devices = enumerator.deviceNames.orEmpty()
                val front = devices.firstOrNull { runCatching { enumerator.isFrontFacing(it) }.getOrDefault(false) }
                val back = devices.firstOrNull { runCatching { enumerator.isBackFacing(it) }.getOrDefault(false) }
                val chosen = front ?: back ?: devices.firstOrNull()
                if (chosen != null) enumerator.createCapturer(chosen, null) else null
            } else null
        }.getOrNull()
        if (cam2 != null) return cam2

        return runCatching {
            val enumerator = Camera1Enumerator(true)
            val devices = enumerator.deviceNames.orEmpty()
            val front = devices.firstOrNull { runCatching { enumerator.isFrontFacing(it) }.getOrDefault(false) }
            val back = devices.firstOrNull { runCatching { enumerator.isBackFacing(it) }.getOrDefault(false) }
            val chosen = front ?: back ?: devices.firstOrNull()
            if (chosen != null) enumerator.createCapturer(chosen, null) else null
        }.getOrNull()
    }

    private fun attachDataChannel(peerId: String, dc: DataChannel) {
        dataChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(prev: Long) {}
            override fun onStateChange() {
                val state = runCatching { dc.state() }.getOrNull() ?: return
                if (state == DataChannel.State.OPEN) {
                    dataChannelOpenDeferred?.complete(true)
                    dataChannelHeartbeatJob?.cancel()
                    dataChannelHeartbeatJob = scope.launch {
                        while (isActive && runCatching { dc.state() }.getOrNull() == DataChannel.State.OPEN) {
                            val ping = JSONObject()
                                .put("type", "dc_ping")
                                .put("sentAtMs", System.currentTimeMillis())
                                .toString()
                                .toByteArray(Charsets.UTF_8)
                            runCatching { dc.send(DataChannel.Buffer(ByteBuffer.wrap(ping), false)) }
                            delay(6000L)
                        }
                    }
                } else if (state == DataChannel.State.CLOSED) {
                    dataChannelHeartbeatJob?.cancel()
                    dataChannelHeartbeatJob = null
                    connectionManager.updateWebRtcRoute(peerId, null, null)
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                _dataChannelMessages.tryEmit(peerId to bytes)
            }
        })
    }

    private fun createAndSendOffer(
        peerId: String,
        callId: String,
        includeVideo: Boolean,
        isDataOnly: Boolean = false
    ) {
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", (!isDataOnly).toString()))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", includeVideo.toString()))
        }
        runCatching {
            pc.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(sdp: SessionDescription) {
                    if (peerConnection !== pc) return
                    runCatching {
                        pc.setLocalDescription(SimpleSdpObserver(), sdp)
                        sendHybridSignal(
                            "rtc_offer",
                            peerId,
                            JSONObject()
                                .put("callId", callId)
                                .put("sdp", sdp.description)
                                .put("dataOnly", isDataOnly)
                        )
                    }
                }
            }, constraints)
        }
    }

    private fun applyRemoteOfferAndSendAnswer(
        peerId: String,
        callId: String,
        offer: SessionDescription,
        includeVideo: Boolean,
        isDataOnly: Boolean = false
    ) {
        val pc = peerConnection ?: return
        val offerKey = "$callId:${offer.description.hashCode()}"
        if (offerKey == lastAppliedOfferKey) return
        val sigState = pc.signalingState()
        if (sigState != PeerConnection.SignalingState.STABLE && sigState != PeerConnection.SignalingState.HAVE_REMOTE_OFFER) {
            return
        }
        lastAppliedOfferKey = offerKey
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", (!isDataOnly).toString()))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", (includeVideo && !isDataOnly).toString()))
        }
        runCatching {
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    if (peerConnection !== pc) return
                    flushPendingRemoteCandidates()
                    runCatching {
                        pc.createAnswer(object : SimpleSdpObserver() {
                            override fun onCreateSuccess(answer: SessionDescription) {
                                if (peerConnection !== pc) return
                                runCatching {
                                    pc.setLocalDescription(SimpleSdpObserver(), answer)
                                    sendHybridSignal(
                                        "rtc_answer",
                                        peerId,
                                        JSONObject().put("callId", callId).put("sdp", answer.description)
                                    )
                                }
                            }
                        }, constraints)
                    }
                }
            }, offer)
        }
    }

    private fun startCallTimers(peerId: String) {
        if (timerJob?.isActive == true) return
        timerJob = scope.launch {
            while (_callSession.value.state == CallState.CONNECTED) {
                delay(1000)
                _callSession.value = _callSession.value.copy(
                    durationSec = _callSession.value.durationSec + 1
                )
            }
        }
        if (hotspotMediaActive) return
        statsJob = scope.launch {
            while (_callSession.value.state == CallState.CONNECTED) {
                runCatching {
                    peerConnection?.getStats { report ->
                        runCatching {
                            if (_callSession.value.state != CallState.CONNECTED) return@runCatching
                            val statsMap = report.statsMap
                            val activePair = statsMap.values.firstOrNull {
                                it.type == "candidate-pair" && it.members["nominated"] == true
                            }
                            if (activePair != null) {
                                val localId = activePair.members["localCandidateId"] as? String
                                val localCand = localId?.let { statsMap[it] }
                                val candType = localCand?.members?.get("candidateType") as? String
                                val rttSec = (activePair.members["currentRoundTripTime"] as? Double) ?: 0.0
                                val rttMs = (rttSec * 1000).toInt().takeIf { it > 0 }
                                val isRelay = candType == "relay"
                                val route = if (isRelay) ConnectionType.RELAY else ConnectionType.DIRECT_P2P
                                val label = if (isRelay) {
                                    "TURN Relay (${rttMs ?: "--"} ms)"
                                } else {
                                    "Direct P2P ($candType, ${rttMs ?: "--"} ms)"
                                }
                                _callSession.value = _callSession.value.copy(
                                    iceRouteLabel = label,
                                    isTurnRelay = isRelay
                                )
                                connectionManager.updateWebRtcRoute(peerId, route, rttMs)
                            }
                        }
                    }
                }
                delay(4000)
            }
        }
    }

    private fun configureAudioRouting(speakerOn: Boolean) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isMicrophoneMute = false
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = speakerOn

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                if (speakerOn) {
                    val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (speaker != null) audioManager.setCommunicationDevice(speaker)
                } else {
                    val headset = devices.firstOrNull { 
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || 
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || 
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    val earpiece = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    val target = headset ?: earpiece
                    if (target != null) audioManager.setCommunicationDevice(target)
                }
            }
        }
    }

    fun markCallBusy(label: String) {
        val cur = _callSession.value
        _callSession.value = cur.copy(
            state = CallState.ENDED,
            iceRouteLabel = label
        )
        scope.launch {
            delay(2800)
            if (_callSession.value.callId == cur.callId) {
                cleanupCall(notifyRemote = false)
            }
        }
    }

    fun cleanupCall(notifyRemote: Boolean = false) {
        NotificationHelper.stopCallRingtone(context)
        _incomingScreenShare.value = null
        val cur = _callSession.value
        _callSession.value = ActiveCallSession(state = CallState.IDLE)

        timerJob?.cancel()
        statsJob?.cancel()
        iceCheckingWatchdogJob?.cancel()
        disconnectWatchdogJob?.cancel()
        stopHotspotDirectMediaBridge()
        ringingTimeoutJob?.cancel()
        ringingTimeoutJob = null
        dataChannelHeartbeatJob?.cancel()
        dataChannelHeartbeatJob = null

        val prevCap = videoCapturer
        val prevSth = surfaceTextureHelper
        val prevDc = dataChannel
        val prevPc = peerConnection
        val prevLocalTrack = localVideoTrack
        val prevRemoteTrack = remoteVideoTrack
        val prevLocalRen = localRenderer
        val prevRemoteRen = remoteRenderer
        val prevFocus = audioFocusRequest

        synchronized(rendererLock) {
            runCatching { prevLocalRen?.let { prevLocalTrack?.removeSink(it) } }
            runCatching { prevRemoteRen?.let { prevRemoteTrack?.removeSink(it) } }
            isRemoteSinkAttached = false
            isLocalSinkAttached = false
            localRenderer = null
            remoteRenderer = null
        }
        videoCapturer = null
        surfaceTextureHelper = null
        localVideoTrack = null
        remoteVideoTrack = null
        localAudioTrack = null
        dataChannel = null
        dataChannelOpenDeferred = null
        peerConnection = null
        activeDataPeerId = null
        pendingRemoteOffer = null
        pendingScreenProjectionIntent = null
        remoteDescriptionSet = false
        lastAppliedOfferKey = ""
        synchronized(pendingRemoteIceCandidates) { pendingRemoteIceCandidates.clear() }

        cleanupJob = scope.launch(Dispatchers.IO) {
            runCatching {
                if (notifyRemote && cur.peerId.isNotBlank()) {
                    val endType = if (cur.isScreenSharing) "screen_share_revoke" else "call_hangup"
                    sendHybridSignal(endType, cur.peerId, JSONObject().put("callId", cur.callId))
                }
                runCatching { prevCap?.stopCapture() }
                runCatching { prevCap?.dispose() }
                runCatching { prevDc?.close() }
                runCatching { prevPc?.close() }
                runCatching { prevSth?.dispose() }
                if (cur.peerId.isNotBlank()) {
                    connectionManager.updateWebRtcRoute(cur.peerId, null, null)
                }
            }
            if (_callSession.value.state == CallState.IDLE) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        prevFocus?.let { audioManager.abandonAudioFocusRequest(it) }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        audioManager.clearCommunicationDevice()
                    }
                    audioManager.mode = AudioManager.MODE_NORMAL
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = false
                }
            }
        }
    }

    private fun scheduleHotspotMediaFallback(peerId: String) {
        if (hotspotMediaActive) return
        if (iceCheckingWatchdogJob?.isActive == true) return
        iceCheckingWatchdogJob = scope.launch {
            delay(2000L)
            if (_callSession.value.state == CallState.CONNECTING && _callSession.value.peerId == peerId && !hotspotMediaActive) {
                runCatching { peerConnection?.restartIce() }
            }
            delay(1500L)
            val cur = _callSession.value
            val hasDirectEndpoint = runCatching {
                kotlinx.coroutines.runBlocking { connectionManager.getPeerEndpoints(peerId).isNotEmpty() }
            }.getOrDefault(false)
            val isLocalOrHotspot = lanEngine.isHotspotInterfaceActive() ||
                lanEngine.discoveredPeers.value.containsKey(peerId) ||
                hasDirectEndpoint ||
                !signaling.connected.value
            if (cur.state == CallState.CONNECTING && cur.peerId == peerId && isLocalOrHotspot && !hotspotMediaActive) {
                startHotspotDirectMediaBridge(peerId)
                sendLanDirectFrame(peerId, JSONObject().put("type", "hs_media_ready"))
            }
        }
    }

    private fun sendLanDirectFrame(peerId: String, frameJson: JSONObject): Boolean {
        val localPeer = lanEngine.discoveredPeers.value[peerId]
        if (localPeer != null) {
            if (lanEngine.sendFrameToHost(localPeer.host, localPeer.tcpPort, frameJson, connectTimeoutMs = 900, maxAttempts = 1)) {
                return true
            }
        }
        val knownEndpoints = runCatching {
            kotlinx.coroutines.runBlocking { connectionManager.getPeerEndpoints(peerId) }
        }.getOrDefault(emptyList())
        for (ep in knownEndpoints) {
            val parts = ep.split(":")
            val host = parts.getOrNull(0)?.trim().orEmpty()
            val port = parts.getOrNull(1)?.toIntOrNull() ?: LanTransportEngine.DEFAULT_TCP_PORT
            if (host.isNotBlank() && lanEngine.sendFrameToHost(host, port, frameJson, connectTimeoutMs = 900, maxAttempts = 1)) {
                return true
            }
        }
        val gw = lanEngine.getActiveGatewayIp()
        if (gw != null && lanEngine.sendFrameToHost(gw, LanTransportEngine.DEFAULT_TCP_PORT, frameJson, connectTimeoutMs = 900, maxAttempts = 1)) {
            return true
        }
        return false
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startHotspotDirectMediaBridge(peerId: String) {
        if (hotspotMediaActive) return
        val cur = _callSession.value
        if (cur.state != CallState.CONNECTING && cur.state != CallState.CONNECTED) return
        hotspotMediaActive = true
        NotificationHelper.stopCallRingtone(context)
        _callSession.value = cur.copy(
            state = CallState.CONNECTED,
            iceRouteLabel = "Hotspot Direct TCP"
        )
        startCallTimers(peerId)

        // Attach video/screen sink if this is a video or screen share call
        localVideoTrack?.let { attachHotspotVideoSink(peerId, it) }

        // Start full-duplex 16kHz PCM audio over LanTransportEngine TCP
        hotspotAudioJob?.cancel()
        hotspotAudioJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minRec = android.media.AudioRecord.getMinBufferSize(
                sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(1280)
            val minPlay = android.media.AudioTrack.getMinBufferSize(
                sampleRate,
                android.media.AudioFormat.CHANNEL_OUT_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(1280)

            val track = runCatching {
                android.media.AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        android.media.AudioFormat.Builder()
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minPlay * 2)
                    .build()
                    .apply { play() }
            }.getOrNull()
            hotspotAudioTrack = track

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                val rec = runCatching {
                    android.media.AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        sampleRate,
                        android.media.AudioFormat.CHANNEL_IN_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT,
                        minRec * 2
                    ).apply { startRecording() }
                }.getOrNull()
                hotspotAudioRecord = rec
                val buf = ByteArray(1280) // 40ms @ 16kHz 16-bit mono
                while (hotspotMediaActive && rec != null) {
                    val read = runCatching { rec.read(buf, 0, buf.size) }.getOrDefault(-1)
                    if (read > 0 && !_callSession.value.micMuted) {
                        val b64 = android.util.Base64.encodeToString(buf, 0, read, android.util.Base64.NO_WRAP)
                        sendLanDirectFrame(
                            peerId,
                            JSONObject().put("type", "hs_audio").put("pcmB64", b64)
                        )
                    } else {
                        delay(20L)
                    }
                }
            }
        }
    }

    private fun attachHotspotVideoSink(peerId: String, track: VideoTrack) {
        hotspotVideoSink?.let { prev -> runCatching { localVideoTrack?.removeSink(prev) } }
        val sink = org.webrtc.VideoSink { frame ->
            if (!hotspotMediaActive || !_callSession.value.cameraEnabled) return@VideoSink
            val now = System.currentTimeMillis()
            if (now - lastHotspotFrameAtMs < 66L) return@VideoSink
            lastHotspotFrameAtMs = now
            var i420: org.webrtc.VideoFrame.I420Buffer? = null
            try {
                val buf = frame.buffer.toI420()
                if (buf != null) {
                    i420 = buf
                    val w = buf.width
                    val h = buf.height
                    val nv21 = ByteArray(w * h * 3 / 2)
                    val yBuf = buf.dataY
                    val uBuf = buf.dataU
                    val vBuf = buf.dataV
                    val yStride = buf.strideY
                    val uStride = buf.strideU
                    val vStride = buf.strideV
                    for (row in 0 until h) {
                        yBuf.position(row * yStride)
                        yBuf.get(nv21, row * w, w)
                    }
                    var uvOffset = w * h
                    val chromaH = h / 2
                    val chromaW = w / 2
                    for (row in 0 until chromaH) {
                        for (col in 0 until chromaW) {
                            nv21[uvOffset++] = vBuf.get(row * vStride + col)
                            nv21[uvOffset++] = uBuf.get(row * uStride + col)
                        }
                    }
                    val yuv = android.graphics.YuvImage(nv21, android.graphics.ImageFormat.NV21, w, h, null)
                    val baos = java.io.ByteArrayOutputStream()
                    yuv.compressToJpeg(android.graphics.Rect(0, 0, w, h), 58, baos)
                    val jpgB64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                    scope.launch(Dispatchers.IO) {
                        sendLanDirectFrame(
                            peerId,
                            JSONObject()
                                .put("type", "hs_video")
                                .put("jpgB64", jpgB64)
                                .put("rot", frame.rotation)
                        )
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { i420?.release() }
            }
        }
        hotspotVideoSink = sink
        runCatching { track.addSink(sink) }
    }

    fun onHotspotMediaFrame(fromPeerId: String, json: JSONObject) {
        val cur = _callSession.value
        if (cur.peerId != fromPeerId) return
        when (json.optString("type")) {
            "hs_media_ready" -> {
                if (cur.state == CallState.CONNECTING && !hotspotMediaActive) {
                    startHotspotDirectMediaBridge(fromPeerId)
                }
            }
            "hs_audio" -> {
                if (!hotspotMediaActive) return
                val b64 = json.optString("pcmB64")
                if (b64.isNotBlank()) {
                    runCatching {
                        val bytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                        hotspotAudioTrack?.write(bytes, 0, bytes.size)
                    }
                }
            }
            "hs_video" -> {
                if (!hotspotMediaActive) return
                val b64 = json.optString("jpgB64")
                val rot = json.optInt("rot", 0)
                if (b64.isNotBlank()) {
                    runCatching {
                        val bytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                        val finalBmp = if (rot != 0) {
                            val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
                            android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                                if (it !== bmp) bmp.recycle()
                            }
                        } else bmp
                        _hotspotRemoteBitmap.value = finalBmp
                    }
                }
            }
        }
    }

    private fun stopHotspotDirectMediaBridge() {
        hotspotMediaActive = false
        hotspotAudioJob?.cancel()
        hotspotAudioJob = null
        hotspotVideoSink?.let { sink -> runCatching { localVideoTrack?.removeSink(sink) } }
        hotspotVideoSink = null
        runCatching { hotspotAudioRecord?.stop(); hotspotAudioRecord?.release() }
        hotspotAudioRecord = null
        runCatching { hotspotAudioTrack?.stop(); hotspotAudioTrack?.release() }
        hotspotAudioTrack = null
        _hotspotRemoteBitmap.value = null
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) {
            Log.w(TAG, "SDP create failure: $err")
        }
        override fun onSetFailure(err: String?) {
            Log.w(TAG, "SDP set failure: $err")
        }
    }

    companion object {
        private const val TAG = "WebRtcEngine"
    }
}
