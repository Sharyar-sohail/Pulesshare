package com.sharyar.pulseshare.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import com.sharyar.pulseshare.crypto.CryptoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredLocalPeer(
    val peerId: String,
    val username: String,
    val displayName: String,
    val ed25519PublicKey: String,
    val x25519PublicKey: String,
    val host: String,
    val tcpPort: Int,
    val isHotspotSubnet: Boolean,
    val rttMs: Int? = null,
    var lastSeenMs: Long = System.currentTimeMillis()
)

sealed class LocalTransportEvent {
    data class FrameReceived(val fromPeerId: String, val json: JSONObject, val viaHotspot: Boolean) :
        LocalTransportEvent()

    data class FileChunkProgress(
        val transferId: String,
        val peerId: String,
        val fileName: String,
        val transferredBytes: Long,
        val totalBytes: Long,
        val sha256: String,
        val mimeType: String,
        val speedBytesPerSec: Long = 0L,
        val completedFile: File? = null
    ) : LocalTransportEvent()
}

/**
 * Direct LAN & Mobile Hotspot P2P transport and discovery engine.
 * Handles Android 10-15 dynamic Hotspot subnets, AP broadcast isolation fallback via gateway/subnet TCP probe,
 * NsdManager (_pulseshare._tcp.), UDP interface-directed beacons, and signed TCP framed transport.
 */
class LanTransportEngine(
    private val context: Context,
    private val crypto: CryptoManager,
    private val profileProvider: () -> Triple<String, String, String>
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "LAN async error: ${t.message}", t)
        }
    )
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val nsdManager: NsdManager? = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    var boundPort: Int = DEFAULT_TCP_PORT
        private set
    private var running = false
    private var beaconJob: Job? = null
    private var activePairingCode: String? = null
    private var activePairingCodeExpiresMs: Long = 0L

    private val _discoveredPeers = MutableStateFlow<Map<String, DiscoveredLocalPeer>>(emptyMap())
    val discoveredPeers: StateFlow<Map<String, DiscoveredLocalPeer>> = _discoveredPeers

    private val _events = MutableSharedFlow<LocalTransportEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<LocalTransportEvent> = _events

    private data class PersistentFrameSocket(
        val sock: Socket,
        val out: DataOutputStream,
        val inp: DataInputStream,
        val lock: Any = Any()
    )

    private val pausedTransfers = ConcurrentHashMap<String, Boolean>()
    private val cancelledTransfers = ConcurrentHashMap<String, Boolean>()
    private val persistentSockets = ConcurrentHashMap<String, PersistentFrameSocket>()

    fun setActivePairingCode(code: String?, expiresAtMs: Long) {
        activePairingCode = code?.trim()
        activePairingCodeExpiresMs = expiresAtMs
    }

    fun start() {
        if (running) return
        running = true

        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicastLock = wifi?.createMulticastLock("pulseshare_nsd_lock")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
        @Suppress("DEPRECATION")
        wifiLock = wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "pulseshare_wifi_lock")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }

        startTcpServer()
        startUdpListenerAndBeacon()
        startNsd()
    }

    fun stop() {
        running = false
        beaconJob?.cancel()
        runCatching { serverSocket?.close() }
        runCatching { udpSocket?.close() }
        runCatching { registrationListener?.let { nsdManager?.unregisterService(it) } }
        runCatching { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        runCatching { if (multicastLock?.isHeld == true) multicastLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        persistentSockets.values.forEach { conn -> runCatching { conn.sock.close() } }
        persistentSockets.clear()
        serverSocket = null
        udpSocket = null
    }

    fun getLocalIpv4Addresses(): List<Pair<String, Boolean>> {
        val result = mutableListOf<Pair<String, Boolean>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                val isApIface = name.startsWith("ap") ||
                    name.startsWith("swlan") ||
                    name.startsWith("wlan1") ||
                    name.startsWith("wlan2") ||
                    name.contains("rndis") ||
                    name.contains("tether")
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val isHotspotIp = isApIface || isKnownHotspotIp(ip)
                        result.add(ip to isHotspotIp)
                    }
                }
            }
        }
        return result
    }

    fun isHotspotInterfaceActive(): Boolean {
        if (getLocalIpv4Addresses().any { it.second }) return true
        // Also check if connected as a client to an Android hotspot gateway
        val gw = getActiveGatewayIp()
        return gw != null && isKnownHotspotIp(gw)
    }

    fun getLocalEndpoints(): List<String> =
        getLocalIpv4Addresses().map { "${it.first}:$boundPort" }

    fun getActiveGatewayIp(): String? {
        return runCatching {
            val active = connectivityManager?.activeNetwork ?: return@runCatching null
            val lp = connectivityManager.getLinkProperties(active) ?: return@runCatching null
            lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                ?.gateway?.hostAddress
        }.getOrNull()
    }

    private fun getInterfaceBroadcastAddresses(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    if (ia.address is Inet4Address && ia.broadcast != null) {
                        list.add(ia.broadcast)
                    }
                }
            }
        }
        return list
    }

    private fun startTcpServer() {
        scope.launch {
            val ss = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    receiveBufferSize = 4 * 1024 * 1024
                    bind(InetSocketAddress(DEFAULT_TCP_PORT))
                }
            }.getOrElse {
                ServerSocket().apply {
                    reuseAddress = true
                    receiveBufferSize = 4 * 1024 * 1024
                    bind(InetSocketAddress(0))
                }
            }
            serverSocket = ss
            boundPort = ss.localPort
            Log.d(TAG, "TCP server listening on port $boundPort")
            while (running) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                scope.launch { handleIncomingTcpClient(client) }
            }
        }
    }

    private suspend fun handleIncomingTcpClient(socket: Socket) {
        socket.use { sock ->
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.sendBufferSize = 4 * 1024 * 1024
            sock.receiveBufferSize = 4 * 1024 * 1024
            sock.soTimeout = 60_000
            val input = DataInputStream(BufferedInputStream(sock.getInputStream(), 1024 * 1024))
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 1024 * 1024))

            val remoteIp = sock.inetAddress?.hostAddress ?: ""
            val isHotspot = isKnownHotspotIp(remoteIp) || isHotspotInterfaceActive()

            while (running && !sock.isClosed) {
                val firstLen = runCatching { input.readInt() }.getOrNull() ?: return
                if (firstLen <= 0 || firstLen > MAX_JSON_FRAME_BYTES) return
                val firstBytes = ByteArray(firstLen)
                runCatching { input.readFully(firstBytes) }.getOrNull() ?: return
                val header = runCatching { JSONObject(String(firstBytes, Charsets.UTF_8)) }.getOrNull() ?: return

                when (header.optString("kind")) {
                    "PING" -> {
                        val resp = JSONObject().put("kind", "PONG").put("ts", header.optLong("ts"))
                            .toString().toByteArray(Charsets.UTF_8)
                        output.writeInt(resp.size)
                        output.write(resp)
                        output.flush()
                        return
                    }

                    "DISCOVER_HELLO" -> {
                        val id = crypto.getOrCreateIdentity()
                        val (username, displayName, _) = profileProvider()
                        val callerId = header.optString("peerId")
                        if (callerId.isNotBlank() && callerId != id.peerId) {
                            val callerPort = header.optInt("tcpPort", DEFAULT_TCP_PORT)
                            registerDiscoveredPeer(
                                DiscoveredLocalPeer(
                                    peerId = callerId,
                                    username = header.optString("username", callerId),
                                    displayName = header.optString("displayName", "PulseShare User"),
                                    ed25519PublicKey = header.optString("ed25519PublicKey"),
                                    x25519PublicKey = header.optString("x25519PublicKey"),
                                    host = remoteIp,
                                    tcpPort = callerPort,
                                    isHotspotSubnet = isHotspot
                                )
                            )
                        }
                        val resp = JSONObject().apply {
                            put("kind", "DISCOVER_ACK")
                            put("peerId", id.peerId)
                            put("username", username.ifBlank { id.peerId.take(10) })
                            put("displayName", displayName.ifBlank { "PulseShare User" })
                            put("ed25519PublicKey", id.ed25519PublicKeyB64)
                            put("x25519PublicKey", id.x25519PublicKeyB64)
                            put("tcpPort", boundPort)
                        }.toString().toByteArray(Charsets.UTF_8)
                        output.writeInt(resp.size)
                        output.write(resp)
                        output.flush()
                        return
                    }

                    "PAIR_BY_CODE" -> {
                        val submittedCode = header.optString("code").trim()
                        val expected = activePairingCode
                        val valid = expected != null &&
                            System.currentTimeMillis() <= activePairingCodeExpiresMs &&
                            submittedCode == expected
                        val id = crypto.getOrCreateIdentity()
                        val (username, displayName, _) = profileProvider()

                        val respJson = JSONObject()
                        if (valid) {
                            val callerId = header.getString("peerId")
                            val callerPort = header.optInt("tcpPort", DEFAULT_TCP_PORT)
                            registerDiscoveredPeer(
                                DiscoveredLocalPeer(
                                    peerId = callerId,
                                    username = header.optString("username", callerId),
                                    displayName = header.optString("displayName", callerId),
                                    ed25519PublicKey = header.getString("ed25519PublicKey"),
                                    x25519PublicKey = header.getString("x25519PublicKey"),
                                    host = remoteIp,
                                    tcpPort = callerPort,
                                    isHotspotSubnet = isHotspot
                                )
                            )
                            _events.emit(
                                LocalTransportEvent.FrameReceived(
                                    callerId,
                                    JSONObject().apply {
                                        put("type", "local_pairing_hello")
                                        put("username", header.optString("username", callerId))
                                        put("displayName", header.optString("displayName", callerId))
                                        put("ed25519PublicKey", header.getString("ed25519PublicKey"))
                                        put("x25519PublicKey", header.getString("x25519PublicKey"))
                                    },
                                    isHotspot
                                )
                            )
                            respJson.put("ok", true)
                            respJson.put("peerId", id.peerId)
                            respJson.put("username", username.ifBlank { id.peerId.take(10) })
                            respJson.put("displayName", displayName.ifBlank { "PulseShare User" })
                            respJson.put("ed25519PublicKey", id.ed25519PublicKeyB64)
                            respJson.put("x25519PublicKey", id.x25519PublicKeyB64)
                        } else {
                            respJson.put("ok", false)
                            respJson.put("error", if (expected == null) "NO_ACTIVE_CODE" else "INVALID_OR_EXPIRED_CODE")
                        }
                        val respBytes = respJson.toString().toByteArray(Charsets.UTF_8)
                        output.writeInt(respBytes.size)
                        output.write(respBytes)
                        output.flush()
                        return
                    }

                    "FILE_STREAM" -> {
                        handleIncomingFileStream(header, input, output)
                        return
                    }
                }

                // Standard signed control/chat frame (kept open for persistent pooling)
                val fromPeerId = header.optString("fromPeerId")
                val edPub = header.optString("ed25519PublicKey")
                val sig = header.optString("signatureB64")
                val payloadStr = header.optString("payload")
                if (fromPeerId.isBlank() || !crypto.verifySignature(payloadStr, sig, edPub)) {
                    return
                }
                val senderPort = header.optInt("senderTcpPort", DEFAULT_TCP_PORT)
                val existing = _discoveredPeers.value[fromPeerId]
                if (existing == null || existing.host != remoteIp) {
                    registerDiscoveredPeer(
                        DiscoveredLocalPeer(
                            peerId = fromPeerId,
                            username = existing?.username ?: fromPeerId.take(10),
                            displayName = existing?.displayName ?: "PulseShare Peer",
                            ed25519PublicKey = edPub,
                            x25519PublicKey = header.optString("x25519PublicKey", existing?.x25519PublicKey.orEmpty()),
                            host = remoteIp,
                            tcpPort = senderPort,
                            isHotspotSubnet = isHotspot
                        )
                    )
                }

                val payloadJson = JSONObject(payloadStr)
                _events.emit(LocalTransportEvent.FrameReceived(fromPeerId, payloadJson, isHotspot))

                val ack = JSONObject().put("ok", true).toString().toByteArray(Charsets.UTF_8)
                output.writeInt(ack.size)
                output.write(ack)
                output.flush()
            }
        }
    }

    /**
     * Sweeps the active subnet and gateway on TCP port 45889 to discover peers even when UDP broadcast
     * or mDNS is blocked by router AP client isolation or Hotspot firewall rules.
     */
    suspend fun probeSubnetForPeers(): List<DiscoveredLocalPeer> {
        val me = crypto.getOrCreateIdentity()
        val (username, displayName, _) = profileProvider()
        val helloPayload = JSONObject().apply {
            put("kind", "DISCOVER_HELLO")
            put("peerId", me.peerId)
            put("username", username.ifBlank { me.peerId.take(10) })
            put("displayName", displayName.ifBlank { "PulseShare User" })
            put("ed25519PublicKey", me.ed25519PublicKeyB64)
            put("x25519PublicKey", me.x25519PublicKeyB64)
            put("tcpPort", boundPort)
        }.toString().toByteArray(Charsets.UTF_8)

        val candidates = linkedSetOf<String>()
        getActiveGatewayIp()?.let { candidates.add(it) }
        val localIps = getLocalIpv4Addresses().map { it.first }.toSet()
        for (ip in localIps) {
            val parts = ip.split('.')
            if (parts.size == 4) {
                val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                for (i in 1..254) {
                    val candidate = "$prefix.$i"
                    if (candidate !in localIps) candidates.add(candidate)
                }
            }
        }

        val sem = Semaphore(48)
        val found = mutableListOf<DiscoveredLocalPeer>()
        val jobs = candidates.map { host ->
            scope.async {
                sem.withPermit {
                    probeSingleHost(host, DEFAULT_TCP_PORT, helloPayload)
                }
            }
        }
        jobs.awaitAll().filterNotNull().forEach { peer ->
            registerDiscoveredPeer(peer)
            found.add(peer)
        }
        return found
    }

    fun probeSingleHost(host: String, port: Int, helloBytes: ByteArray? = null): DiscoveredLocalPeer? {
        return runCatching {
            val me = crypto.getOrCreateIdentity()
            val (username, displayName, _) = profileProvider()
            val bytes = helloBytes ?: JSONObject().apply {
                put("kind", "DISCOVER_HELLO")
                put("peerId", me.peerId)
                put("username", username.ifBlank { me.peerId.take(10) })
                put("displayName", displayName.ifBlank { "PulseShare User" })
                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                put("x25519PublicKey", me.x25519PublicKeyB64)
                put("tcpPort", boundPort)
            }.toString().toByteArray(Charsets.UTF_8)

            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), 350)
                sock.soTimeout = 1000
                val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))
                val inp = DataInputStream(BufferedInputStream(sock.getInputStream()))
                out.writeInt(bytes.size)
                out.write(bytes)
                out.flush()
                val len = inp.readInt()
                val buf = ByteArray(len)
                inp.readFully(buf)
                val resp = JSONObject(String(buf, Charsets.UTF_8))
                if (resp.optString("kind") != "DISCOVER_ACK") return null
                val peerId = resp.getString("peerId")
                if (peerId == me.peerId) return null
                DiscoveredLocalPeer(
                    peerId = peerId,
                    username = resp.optString("username", peerId),
                    displayName = resp.optString("displayName", peerId),
                    ed25519PublicKey = resp.getString("ed25519PublicKey"),
                    x25519PublicKey = resp.getString("x25519PublicKey"),
                    host = host,
                    tcpPort = resp.optInt("tcpPort", port),
                    isHotspotSubnet = isKnownHotspotIp(host) || isHotspotInterfaceActive()
                )
            }
        }.getOrNull()
    }

    /**
     * Attempts to pair directly over LAN/Hotspot using a 6-digit pairing code against all discovered
     * peers (and gateway/subnet if none discovered yet).
     */
    suspend fun pairByCodeLocally(sixDigitCode: String): DiscoveredLocalPeer? {
        if (_discoveredPeers.value.isEmpty()) {
            probeSubnetForPeers()
        }
        val me = crypto.getOrCreateIdentity()
        val (username, displayName, _) = profileProvider()
        val reqBytes = JSONObject().apply {
            put("kind", "PAIR_BY_CODE")
            put("code", sixDigitCode.trim())
            put("peerId", me.peerId)
            put("username", username.ifBlank { me.peerId.take(10) })
            put("displayName", displayName.ifBlank { "PulseShare User" })
            put("ed25519PublicKey", me.ed25519PublicKeyB64)
            put("x25519PublicKey", me.x25519PublicKeyB64)
            put("tcpPort", boundPort)
        }.toString().toByteArray(Charsets.UTF_8)

        for (candidate in _discoveredPeers.value.values) {
            val matched = runCatching {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(candidate.host, candidate.tcpPort), 2000)
                    sock.soTimeout = 3000
                    val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))
                    val inp = DataInputStream(BufferedInputStream(sock.getInputStream()))
                    out.writeInt(reqBytes.size)
                    out.write(reqBytes)
                    out.flush()
                    val len = inp.readInt()
                    val buf = ByteArray(len)
                    inp.readFully(buf)
                    val resp = JSONObject(String(buf, Charsets.UTF_8))
                    if (resp.optBoolean("ok", false)) {
                        DiscoveredLocalPeer(
                            peerId = resp.getString("peerId"),
                            username = resp.optString("username"),
                            displayName = resp.optString("displayName"),
                            ed25519PublicKey = resp.getString("ed25519PublicKey"),
                            x25519PublicKey = resp.getString("x25519PublicKey"),
                            host = candidate.host,
                            tcpPort = candidate.tcpPort,
                            isHotspotSubnet = candidate.isHotspotSubnet
                        )
                    } else null
                }
            }.getOrNull()
            if (matched != null) {
                registerDiscoveredPeer(matched)
                return matched
            }
        }
        return null
    }

    private suspend fun handleIncomingFileStream(
        header: JSONObject,
        input: DataInputStream,
        output: DataOutputStream
    ) {
        val transferId = header.getString("transferId")
        val fromPeerId = header.getString("fromPeerId")
        val fileName = File(header.getString("fileName")).name
        val mimeType = header.optString("mimeType", "application/octet-stream")
        val totalBytes = header.getLong("totalBytes")
        val expectedSha = header.getString("sha256")
        val edPub = header.getString("ed25519PublicKey")
        val sig = header.getString("signatureB64")

        val signTarget = "FILE:$transferId:$fileName:$totalBytes:$expectedSha"
        if (!crypto.verifySignature(signTarget, sig, edPub)) {
            output.writeLong(-1L)
            output.flush()
            return
        }

        val receivedDir = File(context.filesDir, "received").apply { mkdirs() }
        val partFile = File(receivedDir, "$transferId.part")
        val existingOffset = if (partFile.exists()) partFile.length() else 0L

        output.writeLong(existingOffset)
        output.flush()

        _events.emit(
            LocalTransportEvent.FileChunkProgress(
                transferId = transferId,
                peerId = fromPeerId,
                fileName = fileName,
                transferredBytes = existingOffset,
                totalBytes = totalBytes,
                sha256 = expectedSha,
                mimeType = mimeType,
                speedBytesPerSec = 0L
            )
        )

        val tStart = System.currentTimeMillis()
        RandomAccessFile(partFile, "rw").use { raf ->
            val channel = raf.channel
            channel.position(existingOffset)
            var current = existingOffset
            val buffer = ByteArray(1024 * 1024)
            var lastEmit = tStart
            while (current < totalBytes) {
                if (cancelledTransfers[transferId] == true) {
                    partFile.delete()
                    return
                }
                val toRead = minOf(buffer.size.toLong(), totalBytes - current).toInt()
                val n = input.read(buffer, 0, toRead)
                if (n <= 0) break
                val byteBuf = ByteBuffer.wrap(buffer, 0, n)
                while (byteBuf.hasRemaining()) {
                    channel.write(byteBuf)
                }
                current += n
                val now = System.currentTimeMillis()
                if (now - lastEmit > 200 || current == totalBytes) {
                    lastEmit = now
                    val elapsedSec = ((now - tStart).coerceAtLeast(1L)) / 1000.0
                    val bps = ((current - existingOffset) / elapsedSec).toLong()
                    _events.emit(
                        LocalTransportEvent.FileChunkProgress(
                            transferId = transferId,
                            peerId = fromPeerId,
                            fileName = fileName,
                            transferredBytes = current,
                            totalBytes = totalBytes,
                            sha256 = expectedSha,
                            mimeType = mimeType,
                            speedBytesPerSec = bps
                        )
                    )
                }
            }
        }

        if (partFile.length() == totalBytes) {
            val actualSha = CryptoManager.sha256Hex(partFile)
            if (actualSha.equals(expectedSha, ignoreCase = true)) {
                val finalFile = uniqueTargetFile(receivedDir, fileName)
                partFile.renameTo(finalFile)
                output.writeUTF("VERIFIED")
                output.flush()
                val elapsedSec = ((System.currentTimeMillis() - tStart).coerceAtLeast(1L)) / 1000.0
                val bps = ((totalBytes - existingOffset) / elapsedSec).toLong()
                _events.emit(
                    LocalTransportEvent.FileChunkProgress(
                        transferId = transferId,
                        peerId = fromPeerId,
                        fileName = finalFile.name,
                        transferredBytes = totalBytes,
                        totalBytes = totalBytes,
                        sha256 = actualSha,
                        mimeType = mimeType,
                        speedBytesPerSec = bps,
                        completedFile = finalFile
                    )
                )
            } else {
                partFile.delete()
                output.writeUTF("CHECKSUM_MISMATCH")
                output.flush()
            }
        }
    }

    private fun uniqueTargetFile(dir: File, rawName: String): File {
        var candidate = File(dir, rawName)
        if (!candidate.exists()) return candidate
        val dot = rawName.lastIndexOf('.')
        val base = if (dot > 0) rawName.substring(0, dot) else rawName
        val ext = if (dot > 0) rawName.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_($idx)$ext")
            idx++
        }
        return candidate
    }

    suspend fun probePeerLatencyMs(host: String, port: Int): Int? {
        return runCatching {
            val start = System.currentTimeMillis()
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), 800)
                sock.soTimeout = 1000
                val out = DataOutputStream(sock.getOutputStream())
                val inp = DataInputStream(sock.getInputStream())
                val req = JSONObject().put("kind", "PING").put("ts", start)
                    .toString().toByteArray(Charsets.UTF_8)
                out.writeInt(req.size)
                out.write(req)
                out.flush()
                val len = inp.readInt()
                val buf = ByteArray(len)
                inp.readFully(buf)
                (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }
        }.getOrNull()
    }

    fun sendFrameToHost(
        host: String,
        port: Int,
        payloadJson: JSONObject,
        connectTimeoutMs: Int = 3000,
        maxAttempts: Int = 2
    ): Boolean {
        return runCatching {
            val id = crypto.getOrCreateIdentity()
            val payloadStr = payloadJson.toString()
            val frame = JSONObject().apply {
                put("kind", "FRAME")
                put("fromPeerId", id.peerId)
                put("ed25519PublicKey", id.ed25519PublicKeyB64)
                put("x25519PublicKey", id.x25519PublicKeyB64)
                put("senderTcpPort", boundPort)
                put("payload", payloadStr)
                put("signatureB64", crypto.signUtf8(payloadStr))
            }.toString().toByteArray(Charsets.UTF_8)

            val key = "$host:$port"
            for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
                var conn = persistentSockets[key]
                if (conn == null || conn.sock.isClosed) {
                    val sock = Socket().apply {
                        tcpNoDelay = true
                        keepAlive = true
                        connect(InetSocketAddress(host, port), connectTimeoutMs)
                        soTimeout = 5000
                    }
                    conn = PersistentFrameSocket(
                        sock = sock,
                        out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 64 * 1024)),
                        inp = DataInputStream(BufferedInputStream(sock.getInputStream(), 64 * 1024))
                    )
                    persistentSockets[key] = conn
                }
                val ok = synchronized(conn.lock) {
                    runCatching {
                        conn.out.writeInt(frame.size)
                        conn.out.write(frame)
                        conn.out.flush()
                        val ackLen = conn.inp.readInt()
                        if (ackLen > 0) {
                            val ackBuf = ByteArray(ackLen.coerceAtMost(4096))
                            conn.inp.readFully(ackBuf)
                            true
                        } else false
                    }.getOrDefault(false)
                }
                if (ok) return@runCatching true
                persistentSockets.remove(key)
                runCatching { conn.sock.close() }
            }
            false
        }.getOrDefault(false)
    }

    fun sendFrameToLocalPeer(peer: DiscoveredLocalPeer, payloadJson: JSONObject): Boolean {
        return sendFrameToHost(peer.host, peer.tcpPort, payloadJson)
    }

    suspend fun sendFileOverLocalTcp(
        peer: DiscoveredLocalPeer,
        transferId: String,
        file: File,
        mimeType: String,
        sha256: String,
        onProgress: suspend (Long, Long, Long) -> Unit
    ): Result<Unit> {
        return runCatching {
            val id = crypto.getOrCreateIdentity()
            val total = file.length()
            val signTarget = "FILE:$transferId:${file.name}:$total:$sha256"
            val header = JSONObject().apply {
                put("kind", "FILE_STREAM")
                put("transferId", transferId)
                put("fromPeerId", id.peerId)
                put("ed25519PublicKey", id.ed25519PublicKeyB64)
                put("fileName", file.name)
                put("mimeType", mimeType)
                put("totalBytes", total)
                put("sha256", sha256)
                put("signatureB64", crypto.signUtf8(signTarget))
            }.toString().toByteArray(Charsets.UTF_8)

            Socket().use { sock ->
                sock.tcpNoDelay = true
                sock.sendBufferSize = 4 * 1024 * 1024
                sock.receiveBufferSize = 4 * 1024 * 1024
                sock.connect(InetSocketAddress(peer.host, peer.tcpPort), 4000)
                sock.soTimeout = 30_000
                val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 1024 * 1024))
                val inp = DataInputStream(BufferedInputStream(sock.getInputStream(), 64 * 1024))
                out.writeInt(header.size)
                out.write(header)
                out.flush()

                val resumeOffset = inp.readLong()
                if (resumeOffset < 0) error("Receiver rejected file signature")

                val tStart = System.currentTimeMillis()
                val fis = FileInputStream(file)
                if (resumeOffset > 0) {
                    fis.channel.position(resumeOffset)
                }
                BufferedInputStream(fis, 1024 * 1024).use { bis ->
                    var sent = resumeOffset
                    val buf = ByteArray(1024 * 1024)
                    var lastEmit = tStart
                    while (sent < total) {
                        if (cancelledTransfers[transferId] == true) error("Transfer cancelled")
                        if (pausedTransfers[transferId] == true) error("Transfer paused")
                        val read = bis.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        sent += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit > 200 || sent == total) {
                            lastEmit = now
                            val elapsedSec = ((now - tStart).coerceAtLeast(1L)) / 1000.0
                            val bps = ((sent - resumeOffset) / elapsedSec).toLong()
                            onProgress(sent, total, bps)
                        }
                    }
                    out.flush()
                }

                val verdict = inp.readUTF()
                if (verdict != "VERIFIED") error("Remote verification failed: $verdict")
            }
        }
    }

    fun setTransferPaused(transferId: String, paused: Boolean) {
        pausedTransfers[transferId] = paused
    }

    fun cancelTransfer(transferId: String) {
        cancelledTransfers[transferId] = true
    }

    fun registerDiscoveredPeer(peer: DiscoveredLocalPeer) {
        _discoveredPeers.value = _discoveredPeers.value + (peer.peerId to peer)
    }

    private fun startUdpListenerAndBeacon() {
        scope.launch {
            runCatching {
                val ds = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 2000
                    bind(InetSocketAddress(DEFAULT_UDP_DISCOVERY_PORT))
                }
                udpSocket = ds
                val buf = ByteArray(4096)
                while (running) {
                    val pkt = DatagramPacket(buf, buf.size)
                    val ok = runCatching { ds.receive(pkt); true }.getOrDefault(false)
                    if (!ok) continue
                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    val senderIp = pkt.address?.hostAddress ?: continue
                    processUdpBeacon(text, senderIp)
                }
            }.onFailure { err ->
                Log.w(TAG, "UDP discovery listener bind failed: ${err.message}")
            }
        }

        beaconJob = scope.launch {
            while (running) {
                sendUdpBroadcastBeacon()
                // Also probe gateway directly when connected as Hotspot client
                getActiveGatewayIp()?.let { gw ->
                    if (isKnownHotspotIp(gw)) {
                        probeSingleHost(gw, DEFAULT_TCP_PORT)?.let { registerDiscoveredPeer(it) }
                    }
                }
                pruneStalePeers()
                delay(7000)
            }
        }
    }

    private fun sendUdpBroadcastBeacon() {
        runCatching {
            val id = crypto.getOrCreateIdentity()
            val (username, displayName, _) = profileProvider()
            val payload = JSONObject().apply {
                put("magic", "PULSESHARE_BEACON_V1")
                put("peerId", id.peerId)
                put("username", username.ifBlank { id.peerId.take(10) })
                put("displayName", displayName.ifBlank { "PulseShare User" })
                put("ed25519PublicKey", id.ed25519PublicKeyB64)
                put("x25519PublicKey", id.x25519PublicKeyB64)
                put("tcpPort", boundPort)
            }.toString().toByteArray(Charsets.UTF_8)

            val sock = udpSocket ?: return
            val broadcastTargets = linkedSetOf<InetAddress>()
            // Interface-specific broadcast addresses (critical for Android Hotspot ap0/swlan0)
            broadcastTargets.addAll(getInterfaceBroadcastAddresses())
            getActiveGatewayIp()?.let { gw ->
                runCatching { broadcastTargets.add(InetAddress.getByName(gw)) }
            }
            for ((ip, _) in getLocalIpv4Addresses()) {
                val parts = ip.split('.')
                if (parts.size == 4) {
                    runCatching {
                        broadcastTargets.add(InetAddress.getByName("${parts[0]}.${parts[1]}.${parts[2]}.255"))
                    }
                }
            }
            runCatching { broadcastTargets.add(InetAddress.getByName("255.255.255.255")) }

            for (addr in broadcastTargets) {
                runCatching {
                    sock.send(DatagramPacket(payload, payload.size, addr, DEFAULT_UDP_DISCOVERY_PORT))
                }
            }
        }
    }

    private fun processUdpBeacon(raw: String, senderIp: String) {
        runCatching {
            val json = JSONObject(raw)
            if (json.optString("magic") != "PULSESHARE_BEACON_V1") return
            val peerId = json.getString("peerId")
            val me = crypto.getOrCreateIdentity().peerId
            if (peerId == me) return
            val edPub = json.getString("ed25519PublicKey")
            val xPub = json.getString("x25519PublicKey")
            val username = json.optString("username", peerId)
            val displayName = json.optString("displayName", username)
            val tcpPort = json.optInt("tcpPort", DEFAULT_TCP_PORT)

            val peer = DiscoveredLocalPeer(
                peerId = peerId,
                username = username,
                displayName = displayName,
                ed25519PublicKey = edPub,
                x25519PublicKey = xPub,
                host = senderIp,
                tcpPort = tcpPort,
                isHotspotSubnet = isKnownHotspotIp(senderIp) || isHotspotInterfaceActive(),
                lastSeenMs = System.currentTimeMillis()
            )
            registerDiscoveredPeer(peer)
        }
    }

    private fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        val active = _discoveredPeers.value.filterValues { peer ->
            // Keep peer active if beacon was received in the last 90 seconds
            if (now - peer.lastSeenMs < 90_000L) {
                true
            } else {
                // If beacon was dropped by Wi-Fi power-save, verify with a direct TCP socket check
                val isStillAlive = runCatching {
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(peer.host, peer.tcpPort), 1200)
                        true
                    }
                }.getOrDefault(false)
                if (isStillAlive) {
                    peer.lastSeenMs = now
                    true
                } else {
                    false
                }
            }
        }
        if (active.size != _discoveredPeers.value.size) {
            _discoveredPeers.value = active
        }
    }

    private fun startNsd() {
        val id = crypto.getOrCreateIdentity()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "PulseShare-${id.peerId.takeLast(8)}"
            serviceType = NSD_SERVICE_TYPE
            port = boundPort
            setAttribute("peerId", id.peerId)
        }
        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = regListener
        runCatching { nsdManager?.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener) }

        val discListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("pulseshare")) {
                    @Suppress("DEPRECATION")
                    nsdManager?.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            val peerIdBytes = info.attributes["peerId"] ?: return
                            val peerId = String(peerIdBytes, Charsets.UTF_8)
                            if (peerId == id.peerId) return
                            probeSingleHost(host, info.port)?.let { registerDiscoveredPeer(it) }
                        }
                    })
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = discListener
        runCatching { nsdManager?.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener) }
    }

    private fun isKnownHotspotIp(ip: String): Boolean =
        ip.startsWith("192.168.43.") ||
            ip.startsWith("192.168.49.") ||
            ip.startsWith("192.168.137.") ||
            ip.startsWith("172.20.10.") ||
            ip.startsWith("192.168.44.") ||
            ip.startsWith("192.168.50.") ||
            ip.startsWith("10.42.")

    companion object {
        private const val TAG = "LanTransportEngine"
        const val DEFAULT_TCP_PORT = 45889
        const val DEFAULT_UDP_DISCOVERY_PORT = 45888
        private const val NSD_SERVICE_TYPE = "_pulseshare._tcp."
        private const val MAX_JSON_FRAME_BYTES = 8 * 1024 * 1024
    }
}
