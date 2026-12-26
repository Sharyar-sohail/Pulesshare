package com.sharyar.pulseshare.data.remote

import com.sharyar.pulseshare.crypto.CryptoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SignalPacket(
    val type: String,
    val id: String?,
    val fromPeerId: String?,
    val targetPeerId: String?,
    val groupId: String?,
    val timestamp: Long,
    val payload: JSONObject
)

class SignalingSocketClient(
    private val crypto: CryptoManager,
    private val apiClient: BackendApiClient,
    private val baseUrlProvider: suspend () -> String
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("SignalingSocketClient", "Async error: ${t.message}", t)
        }
    )
    private val wsClient = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    val wanRelay = WanRelaySocketClient(crypto)

    private var socket: WebSocket? = null
    private var shouldRun = false
    private var reconnectJob: Job? = null
    private var customWsConnected = false

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _packets = MutableSharedFlow<SignalPacket>(extraBufferCapacity = 128)
    val packets: SharedFlow<SignalPacket> = _packets

    init {
        scope.launch {
            wanRelay.connected.collect { relayUp ->
                _connected.value = customWsConnected || relayUp
            }
        }
        scope.launch {
            wanRelay.packets.collect { pkt ->
                _packets.emit(pkt)
            }
        }
    }

    fun start() {
        if (shouldRun) return
        shouldRun = true
        wanRelay.start()
        connectCustomBackendIfConfigured()
    }

    fun stop() {
        shouldRun = false
        reconnectJob?.cancel()
        socket?.close(1000, "Client stopped")
        socket = null
        customWsConnected = false
        wanRelay.stop()
        _connected.value = false
    }

    fun reconnectNow() {
        socket?.close(1000, "Reconnecting")
        socket = null
        customWsConnected = false
        wanRelay.reconnectNow()
        _connected.value = wanRelay.connected.value
        if (shouldRun) connectCustomBackendIfConfigured()
    }

    private fun connectCustomBackendIfConfigured() {
        scope.launch {
            val base = baseUrlProvider()
            if (base.isBlank()) return@launch

            val token = crypto.getAuthToken()
                ?: apiClient.authenticateWithChallenge().getOrNull()
                ?: run {
                    scheduleReconnect()
                    return@launch
                }

            val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
            val request = Request.Builder().url("$wsBase/ws?token=$token").build()

            socket = wsClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    customWsConnected = true
                    _connected.value = true
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val obj = JSONObject(text)
                        val packet = SignalPacket(
                            type = obj.getString("type"),
                            id = obj.optString("id").takeIf { it.isNotBlank() },
                            fromPeerId = obj.optString("fromPeerId").takeIf { it.isNotBlank() },
                            targetPeerId = obj.optString("targetPeerId").takeIf { it.isNotBlank() },
                            groupId = obj.optString("groupId").takeIf { it.isNotBlank() },
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            payload = obj.optJSONObject("payload") ?: JSONObject()
                        )
                        _packets.tryEmit(packet)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    customWsConnected = false
                    _connected.value = wanRelay.connected.value
                    if (shouldRun) scheduleReconnect()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    customWsConnected = false
                    _connected.value = wanRelay.connected.value
                    if (shouldRun) scheduleReconnect()
                }
            })
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(5000)
            if (shouldRun) connectCustomBackendIfConfigured()
        }
    }

    fun sendSignal(
        type: String,
        targetPeerId: String? = null,
        groupId: String? = null,
        payload: JSONObject = JSONObject()
    ): Boolean {
        val envelope = JSONObject().apply {
            put("type", type)
            targetPeerId?.let { put("targetPeerId", it) }
            groupId?.let { put("groupId", it) }
            put("timestamp", System.currentTimeMillis())
            put("payload", payload)
        }
        if (customWsConnected && socket?.send(envelope.toString()) == true) {
            return true
        }
        if (targetPeerId != null) {
            return wanRelay.publishToPeer(targetPeerId, envelope)
        }
        return false
    }
}
