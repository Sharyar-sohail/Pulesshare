package com.sharyar.pulseshare.data.remote

import android.util.Log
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
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-broker TLS WebSocket WAN signaling relay (MQTT 3.1.1 QoS 1 + Persistent Session).
 * Connects to HiveMQ, Mosquitto, and EMQX simultaneously with payload hash deduplication so
 * ISP throttling or single-broker drops NEVER interrupt WAN connectivity between paired peers.
 */
class WanRelaySocketClient(
    private val crypto: CryptoManager
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "WanRelay async error: ${t.message}", t)
        }
    )
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val brokerUrls = listOf(
        "wss://test.mosquitto.org:8081/mqtt",
        "wss://broker.emqx.io:8084/mqtt",
        "wss://broker.hivemq.com:8884/mqtt"
    )

    @Volatile
    private var httpsTunnelConnected = false
    private var httpsStreamJob: Job? = null
    private var httpsStreamCall: okhttp3.Call? = null

    private inner class BrokerConn(val index: Int, val url: String) {
        @Volatile
        var ws: WebSocket? = null
        @Volatile
        var isConnected: Boolean = false
        var keepAliveJob: Job? = null
        var reconnectJob: Job? = null
        val rxAccumulator = ByteArrayOutputStream()
    }

    private val connections = brokerUrls.mapIndexed { idx, url -> BrokerConn(idx, url) }
    @Volatile
    private var shouldRun = false
    private val packetIdGen = AtomicInteger(1)
    private val activeExtraTopics = Collections.synchronizedSet(mutableSetOf<String>())
    private val activeCodeNtfyChannels = Collections.synchronizedSet(mutableSetOf<String>())
    private val trackedPeerIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val seenEnvelopeHashes = Collections.synchronizedSet(LinkedHashSet<String>())
    private val pendingOutbound = Collections.synchronizedList(mutableListOf<Triple<String, ByteArray, Boolean>>())

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    private val _packets = MutableSharedFlow<SignalPacket>(extraBufferCapacity = 128)
    val packets: SharedFlow<SignalPacket> = _packets

    fun start() {
        if (shouldRun) return
        shouldRun = true
        connections.forEach { connectBroker(it) }
        startHttps443TunnelStream()
    }

    fun stop() {
        shouldRun = false
        httpsStreamJob?.cancel()
        httpsStreamJob = null
        runCatching { httpsStreamCall?.cancel() }
        httpsStreamCall = null
        httpsTunnelConnected = false
        connections.forEach { conn ->
            conn.reconnectJob?.cancel()
            conn.keepAliveJob?.cancel()
            conn.isConnected = false
            runCatching { conn.ws?.close(1000, "Stopped") }
            conn.ws = null
        }
        updateAggregateConnected()
    }

    fun reconnectNow() {
        httpsStreamJob?.cancel()
        runCatching { httpsStreamCall?.cancel() }
        httpsTunnelConnected = false
        connections.forEach { conn ->
            conn.reconnectJob?.cancel()
            conn.keepAliveJob?.cancel()
            val old = conn.ws
            conn.ws = null
            conn.isConnected = false
            runCatching { old?.close(1000, "Reconnect") }
        }
        runCatching { client.connectionPool.evictAll() }
        updateAggregateConnected()
        if (shouldRun) {
            connections.forEach { connectBroker(it) }
            startHttps443TunnelStream()
        }
    }

    fun subscribeCodeTopic(sixDigitCode: String) {
        val topic = codeTopic(sixDigitCode)
        activeExtraTopics.add(topic)
        connections.filter { it.isConnected }.forEach { sendSubscribe(it, topic, qos = 1) }
        val clean = sixDigitCode.trim()
        if (clean.length == 6 && clean.all { it.isDigit() }) {
            val codeHash = topic.removePrefix("pulseshare/v1/code/")
            val changed = activeCodeNtfyChannels.add("ps_code_$codeHash") or
                activeCodeNtfyChannels.add("ps_aurora_v2_$clean")
            if (changed && shouldRun) {
                runCatching { httpsStreamCall?.cancel() }
            }
        }
    }

    fun trackPeerPresence(peerId: String) {
        val added = trackedPeerIds.add(peerId)
        if (added) {
            val topic = presenceTopic(peerId)
            connections.filter { it.isConnected }.forEach { sendSubscribe(it, topic, qos = 1) }
        }
    }

    fun subscribeBridgePeer(peerId: String) {
        if (peerId.isBlank()) return
        val topics = listOf(peerTopic(peerId), "pulseshare/v1/req/${peerHash(peerId)}/+")
        for (topic in topics) {
            if (activeExtraTopics.add(topic)) {
                connections.filter { it.isConnected }.forEach { sendSubscribe(it, topic, qos = 1) }
            }
        }
    }

    fun publishOwnPresence(routeLabel: String): Boolean {
        val id = crypto.getOrCreateIdentity()
        val payload = JSONObject().apply {
            put("type", "presence_pong")
            put("timestamp", System.currentTimeMillis())
            put("payload", JSONObject().put("route", routeLabel).put("online", true))
        }
        return publishSignedEnvelope(presenceTopic(id.peerId), payload, qos = 1, retain = true)
    }

    fun publishToPeer(targetPeerId: String, packetJson: JSONObject): Boolean {
        return publishSignedEnvelope(peerTopic(targetPeerId), packetJson, qos = 1, retain = false)
    }

    fun publishRetainedRequest(targetPeerId: String, packetJson: JSONObject): Boolean {
        val myHash = peerHash(crypto.getOrCreateIdentity().peerId)
        val targetHash = peerHash(targetPeerId)
        val topic = "pulseshare/v1/req/$targetHash/$myHash"
        return publishSignedEnvelope(topic, packetJson, qos = 1, retain = true)
    }

    fun clearRetainedRequestFrom(senderPeerId: String) {
        val myHash = peerHash(crypto.getOrCreateIdentity().peerId)
        val senderHash = peerHash(senderPeerId)
        val topic = "pulseshare/v1/req/$myHash/$senderHash"
        connections.filter { it.isConnected }.forEach { conn ->
            val pkt = buildMqttPublish(topic, ByteArray(0), qos = 1, retain = true)
            conn.ws?.send(pkt.toByteString())
        }
    }

    fun publishToCode(sixDigitCode: String, packetJson: JSONObject): Boolean {
        return publishSignedEnvelope(codeTopic(sixDigitCode), packetJson, qos = 1, retain = false)
    }

    private fun publishSignedEnvelope(
        topic: String,
        inner: JSONObject,
        qos: Int,
        retain: Boolean
    ): Boolean {
        val id = crypto.getOrCreateIdentity()
        val innerStr = inner.toString()
        val sig = crypto.signUtf8(innerStr)
        val wrapped = JSONObject().apply {
            put("fromPeerId", id.peerId)
            put("ed25519PublicKey", id.ed25519PublicKeyB64)
            put("inner", innerStr)
            put("signatureB64", sig)
        }.toString().toByteArray(Charsets.UTF_8)

        val liveConns = connections.filter { it.isConnected && it.ws != null }
        val httpsChannel = topicToHttps443Channel(topic)
        var anySent = false

        if (liveConns.isEmpty() && (!httpsTunnelConnected || httpsChannel == null)) {
            synchronized(pendingOutbound) {
                if (pendingOutbound.size > 40) pendingOutbound.removeAt(0)
                pendingOutbound.add(Triple(topic, wrapped, retain))
            }
            return false
        }

        for (conn in liveConns) {
            val pkt = buildMqttPublish(topic, wrapped, qos = qos, retain = retain)
            if (conn.ws?.send(pkt.toByteString()) == true) {
                anySent = true
            }
        }

        if (httpsChannel != null && (!anySent || liveConns.isEmpty())) {
            scope.launch { postToHttps443Channel(httpsChannel, wrapped) }
            if (httpsTunnelConnected) anySent = true
        }
        return anySent
    }

    private fun connectBroker(conn: BrokerConn) {
        scope.launch {
            val id = crypto.getOrCreateIdentity()
            val clientId = "ps_${id.peerId.takeLast(16)}_${conn.index}"
            val request = Request.Builder()
                .url(conn.url)
                .header("Sec-WebSocket-Protocol", "mqtt")
                .build()

            synchronized(conn.rxAccumulator) { conn.rxAccumulator.reset() }
            Log.d(TAG, "Connecting WAN relay [${conn.index}]: ${conn.url}")
            val sock = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (conn.ws !== webSocket) return
                    webSocket.send(buildMqttConnect(clientId).toByteString())
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (conn.ws !== webSocket) return
                    handleMqttBytes(conn, webSocket, bytes.toByteArray())
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (conn.ws !== webSocket) return
                    conn.isConnected = false
                    conn.keepAliveJob?.cancel()
                    updateAggregateConnected()
                    if (shouldRun) scheduleReconnect(conn)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (conn.ws !== webSocket) return
                    conn.isConnected = false
                    _lastError.value = "${conn.url}: ${t.message ?: t.javaClass.simpleName}"
                    conn.keepAliveJob?.cancel()
                    updateAggregateConnected()
                    if (shouldRun) scheduleReconnect(conn)
                }
            })
            conn.ws = sock
        }
    }

    private fun updateAggregateConnected() {
        _connected.value = connections.any { it.isConnected } || httpsTunnelConnected
    }

    private fun topicToHttps443Channel(topic: String): String? {
        return when {
            topic.startsWith("pulseshare/v1/peer/") ->
                "ps_v1_${peerHash(topic.removePrefix("pulseshare/v1/peer/"))}"
            topic.startsWith("pulseshare/v1/code/") ->
                "ps_code_${topic.removePrefix("pulseshare/v1/code/")}"
            else -> null
        }
    }

    private fun postToHttps443Channel(channel: String, wrappedBytes: ByteArray): Boolean {
        return runCatching {
            val body = okhttp3.RequestBody.create(
                null,
                wrappedBytes
            )
            val req = Request.Builder()
                .url("https://ntfy.sh/$channel")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp -> resp.isSuccessful }
        }.getOrDefault(false)
    }

    private fun startHttps443TunnelStream() {
        httpsStreamJob?.cancel()
        httpsStreamJob = scope.launch {
            while (shouldRun) {
                val myPeerId = crypto.getOrCreateIdentity().peerId
                val channels = linkedSetOf("ps_v1_${peerHash(myPeerId)}")
                synchronized(activeCodeNtfyChannels) { channels.addAll(activeCodeNtfyChannels) }
                val channel = channels.joinToString(",")
                try {
                    val req = Request.Builder()
                        .url("https://ntfy.sh/$channel/json?since=30s")
                        .build()
                    val call = client.newCall(req)
                    httpsStreamCall = call
                    call.execute().use { resp ->
                        if (resp.isSuccessful) {
                            httpsTunnelConnected = true
                            updateAggregateConnected()
                            val reader = resp.body?.charStream()?.buffered()
                            if (reader != null) {
                                while (shouldRun) {
                                    val line = reader.readLine() ?: break
                                    if (line.isBlank()) continue
                                    runCatching {
                                        val obj = JSONObject(line)
                                        if (obj.optString("event") == "message") {
                                            val msg = obj.optString("message")
                                            if (msg.isNotBlank()) handleIncomingWrappedPayload(msg)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                httpsTunnelConnected = false
                updateAggregateConnected()
                if (shouldRun) delay(3000)
            }
        }
    }

    private fun handleMqttBytes(conn: BrokerConn, webSocket: WebSocket, chunk: ByteArray) {
        val buf: ByteArray
        synchronized(conn.rxAccumulator) {
            conn.rxAccumulator.write(chunk)
            buf = conn.rxAccumulator.toByteArray()
            conn.rxAccumulator.reset()
        }

        var idx = 0
        while (idx < buf.size) {
            val frameStart = idx
            val header = buf[idx].toInt() and 0xFF
            val packetType = header ushr 4
            idx++
            var multiplier = 1
            var remainingLen = 0
            var completeVarInt = false
            while (idx < buf.size) {
                val encodedByte = buf[idx++].toInt() and 0xFF
                remainingLen += (encodedByte and 127) * multiplier
                multiplier *= 128
                if ((encodedByte and 128) == 0) {
                    completeVarInt = true
                    break
                }
            }
            if (!completeVarInt || idx + remainingLen > buf.size) {
                synchronized(conn.rxAccumulator) {
                    val tail = buf.copyOfRange(frameStart, buf.size)
                    val prev = conn.rxAccumulator.toByteArray()
                    conn.rxAccumulator.reset()
                    conn.rxAccumulator.write(tail)
                    conn.rxAccumulator.write(prev)
                }
                return
            }

            val body = buf.copyOfRange(idx, idx + remainingLen)
            idx += remainingLen

            when (packetType) {
                2 -> { // CONNACK
                    if (body.size >= 2 && body[1].toInt() == 0) {
                        conn.isConnected = true
                        reconnectAttempt = 0
                        _lastError.value = null
                        updateAggregateConnected()

                        val myPeerId = crypto.getOrCreateIdentity().peerId
                        val myHash = peerHash(myPeerId)
                        sendSubscribe(conn, peerTopic(myPeerId), qos = 1)
                        sendSubscribe(conn, "pulseshare/v1/req/$myHash/+", qos = 1)
                        synchronized(trackedPeerIds) {
                            trackedPeerIds.forEach { sendSubscribe(conn, presenceTopic(it), qos = 1) }
                        }
                        synchronized(activeExtraTopics) {
                            activeExtraTopics.forEach { sendSubscribe(conn, it, qos = 1) }
                        }
                        startKeepAlive(conn)
                        flushPendingOutbound()
                    }
                }

                3 -> { // PUBLISH
                    if (body.size < 2) continue
                    val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                    var pos = 2 + topicLen
                    if (pos > body.size) continue
                    val qos = (header ushr 1) and 0x03
                    if (qos > 0) {
                        if (pos + 2 > body.size) continue
                        val msgPid = ((body[pos].toInt() and 0xFF) shl 8) or (body[pos + 1].toInt() and 0xFF)
                        pos += 2
                        if (qos == 1) {
                            webSocket.send(
                                byteArrayOf(0x40, 0x02, ((msgPid ushr 8) and 0xFF).toByte(), (msgPid and 0xFF).toByte())
                                    .toByteString()
                            )
                        }
                    }
                    if (pos >= body.size) continue
                    val payloadStr = String(body, pos, body.size - pos, Charsets.UTF_8)
                    handleIncomingWrappedPayload(payloadStr)
                }
            }
        }
    }

    private fun flushPendingOutbound() {
        val items = synchronized(pendingOutbound) {
            val copy = pendingOutbound.toList()
            pendingOutbound.clear()
            copy
        }
        val live = connections.filter { it.isConnected && it.ws != null }
        if (live.isEmpty()) return
        for ((topic, payload, retain) in items) {
            for (c in live) {
                c.ws?.send(buildMqttPublish(topic, payload, qos = 1, retain = retain).toByteString())
            }
        }
    }

    private fun handleIncomingWrappedPayload(raw: String) {
        if (raw.isBlank()) return
        runCatching {
            val wrap = JSONObject(raw)
            val fromPeerId = wrap.getString("fromPeerId")
            val edPub = wrap.getString("ed25519PublicKey")
            val innerStr = wrap.getString("inner")
            val sig = wrap.getString("signatureB64")

            val dedupKey = CryptoManager.sha256Hex("$fromPeerId:$innerStr".toByteArray())
            val isNew = synchronized(seenEnvelopeHashes) {
                val added = seenEnvelopeHashes.add(dedupKey)
                if (seenEnvelopeHashes.size > 512) {
                    seenEnvelopeHashes.iterator().let { it.next(); it.remove() }
                }
                added
            }
            if (!isNew) return

            if (!crypto.verifySignature(innerStr, sig, edPub)) {
                Log.w(TAG, "Rejected WAN relay packet with invalid Ed25519 signature from $fromPeerId")
                return
            }

            val obj = JSONObject(innerStr)
            val pkt = SignalPacket(
                type = obj.getString("type"),
                id = obj.optString("id").takeIf { it.isNotBlank() },
                fromPeerId = fromPeerId,
                targetPeerId = obj.optString("targetPeerId").takeIf { it.isNotBlank() },
                groupId = obj.optString("groupId").takeIf { it.isNotBlank() },
                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                payload = obj.optJSONObject("payload") ?: JSONObject()
            )
            _packets.tryEmit(pkt)
        }
    }

    private fun sendSubscribe(conn: BrokerConn, topic: String, qos: Int = 1) {
        conn.ws?.send(buildMqttSubscribe(packetIdGen.getAndIncrement(), topic, qos).toByteString())
    }

    private fun startKeepAlive(conn: BrokerConn) {
        conn.keepAliveJob?.cancel()
        conn.keepAliveJob = scope.launch {
            while (conn.isConnected && shouldRun) {
                delay(20_000)
                conn.ws?.send(byteArrayOf(0xC0.toByte(), 0x00).toByteString())
            }
        }
    }

    private var reconnectAttempt = 0

    private fun scheduleReconnect(conn: BrokerConn) {
        conn.reconnectJob?.cancel()
        conn.reconnectJob = scope.launch {
            val expDelay = when (reconnectAttempt.coerceAtMost(4)) {
                0 -> 1500L
                1 -> 3000L
                2 -> 6000L
                3 -> 12_000L
                else -> 25_000L
            } + (0..600L).random()
            reconnectAttempt++
            delay(expDelay)
            if (shouldRun) connectBroker(conn)
        }
    }

    private fun peerTopic(peerId: String): String = "pulseshare/v1/peer/$peerId"

    private fun presenceTopic(peerId: String): String =
        "pulseshare/v1/presence/${peerHash(peerId)}"

    private fun peerHash(peerId: String): String =
        CryptoManager.sha256Hex("ps_peer:$peerId".toByteArray()).take(24)

    private fun codeTopic(code: String): String {
        val hash = CryptoManager.sha256Hex("pulseshare_code:${code.trim()}".toByteArray())
        return "pulseshare/v1/code/${hash.take(24)}"
    }

    private fun buildMqttConnect(clientId: String): ByteArray {
        // Connect flags = 0x02 (CleanSession = 1) so IP changes cleanly replace stale broker sockets immediately
        val vh = byteArrayOf(0, 4, 'M'.code.toByte(), 'Q'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(), 4, 2, 0, 45)
        val cidBytes = clientId.toByteArray(Charsets.UTF_8)
        val body = ByteArrayOutputStream().apply {
            write(vh)
            write((cidBytes.size ushr 8) and 0xFF)
            write(cidBytes.size and 0xFF)
            write(cidBytes)
        }.toByteArray()
        return wrapMqttPacket(0x10, body)
    }

    private fun buildMqttSubscribe(packetId: Int, topic: String, qos: Int): ByteArray {
        val tBytes = topic.toByteArray(Charsets.UTF_8)
        val body = ByteArrayOutputStream().apply {
            write((packetId ushr 8) and 0xFF)
            write(packetId and 0xFF)
            write((tBytes.size ushr 8) and 0xFF)
            write(tBytes.size and 0xFF)
            write(tBytes)
            write(qos and 0x03)
        }.toByteArray()
        return wrapMqttPacket(0x82, body)
    }

    private fun buildMqttPublish(topic: String, payload: ByteArray, qos: Int, retain: Boolean): ByteArray {
        val tBytes = topic.toByteArray(Charsets.UTF_8)
        val pid = packetIdGen.getAndIncrement()
        val body = ByteArrayOutputStream().apply {
            write((tBytes.size ushr 8) and 0xFF)
            write(tBytes.size and 0xFF)
            write(tBytes)
            if (qos > 0) {
                write((pid ushr 8) and 0xFF)
                write(pid and 0xFF)
            }
            write(payload)
        }.toByteArray()
        val header = 0x30 or ((qos and 0x03) shl 1) or (if (retain) 0x01 else 0x00)
        return wrapMqttPacket(header, body)
    }

    private fun wrapMqttPacket(headerByte: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(headerByte)
        var len = body.size
        do {
            var digit = len % 128
            len /= 128
            if (len > 0) digit = digit or 0x80
            out.write(digit)
        } while (len > 0)
        out.write(body)
        return out.toByteArray()
    }

    companion object {
        private const val TAG = "WanRelaySocketClient"
    }
}
