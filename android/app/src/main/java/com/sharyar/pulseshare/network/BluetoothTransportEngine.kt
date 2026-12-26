package com.sharyar.pulseshare.network

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.data.local.SettingsDataStore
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
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BtPeerInfo(
    val peerId: String,
    val displayName: String,
    val deviceAddress: String,
    val latencyMs: Int? = null,
    val lastSeenMs: Long = System.currentTimeMillis()
)

sealed class BtTransportEvent {
    data class FrameReceived(val fromPeerId: String, val json: JSONObject) : BtTransportEvent()
    data class FileChunkProgress(
        val transferId: String,
        val peerId: String,
        val fileName: String,
        val mimeType: String,
        val transferredBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long,
        val completedFile: File?,
        val sha256: String
    ) : BtTransportEvent()
    data class WifiHandshakeReceived(
        val fromPeerId: String,
        val endpoints: List<String>,
        val isHotspot: Boolean
    ) : BtTransportEvent()
}

/**
 * Bluetooth Classic RFCOMM peer-to-peer transport channel.
 * Enables zero-internet / zero-Wi-Fi messaging, live location, and pairing between
 * Bluetooth-paired Android devices, and seamlessly coexists with LAN, Hotspot, and WAN.
 */
class BluetoothTransportEngine(
    private val context: Context,
    private val crypto: CryptoManager,
    private val settingsStore: SettingsDataStore
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "BT async error: ${t.message}", t)
        }
    )
    private val btAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _connectedPeers = MutableStateFlow<Map<String, BtPeerInfo>>(emptyMap())
    val connectedPeers: StateFlow<Map<String, BtPeerInfo>> = _connectedPeers

    private val _events = MutableSharedFlow<BtTransportEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<BtTransportEvent> = _events

    private val activeSockets = ConcurrentHashMap<String, BluetoothSocket>()
    private val socketLocks = ConcurrentHashMap<String, Any>()
    private val outputStreams = ConcurrentHashMap<String, DataOutputStream>()
    private val connectingAddrs = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var running = false
    private var serverSocket: BluetoothServerSocket? = null
    private var acceptJob: Job? = null
    private var connectLoopJob: Job? = null

    fun hasBtPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun isBluetoothReady(): Boolean {
        return btAdapter != null && btAdapter.isEnabled && hasBtPermission()
    }

    fun start() {
        if (running) return
        running = true
        acceptJob = scope.launch { acceptLoop() }
        connectLoopJob = scope.launch { bondedConnectLoop() }
    }

    fun stop() {
        running = false
        acceptJob?.cancel()
        connectLoopJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSockets.values.forEach { runCatching { it.close() } }
        activeSockets.clear()
        _connectedPeers.value = emptyMap()
    }

    fun triggerProbeNow() {
        if (!running) return
        scope.launch { probeBondedDevicesOnce() }
    }

    private val receivedDir: File by lazy {
        File(context.filesDir, "received_files").apply { mkdirs() }
    }

    private data class IncomingBtFileState(
        val transferId: String,
        val peerId: String,
        val fileName: String,
        val mimeType: String,
        val totalBytes: Long,
        val sha256: String,
        val partFile: File,
        val finalFile: File,
        val fos: BufferedOutputStream,
        val digest: MessageDigest,
        var receivedBytes: Long = 0L,
        var lastBpsTime: Long = System.currentTimeMillis(),
        var lastBpsBytes: Long = 0L
    )

    private val incomingBtFiles = ConcurrentHashMap<String, IncomingBtFileState>()

    fun sendFrameToPeer(peerId: String, json: JSONObject): Boolean {
        val sock = activeSockets[peerId] ?: return false
        if (!sock.isConnected) return false
        val me = crypto.getOrCreateIdentity().peerId
        json.put("fromPeerId", me)
        return writeFrame(peerId, sock, json)
    }

    fun broadcastWifiHandshake(endpoints: List<String>, isHotspot: Boolean) {
        val payload = JSONObject().apply {
            put("type", "bt_wifi_handshake")
            put("endpoints", org.json.JSONArray(endpoints))
            put("isHotspot", isHotspot)
        }
        activeSockets.keys.forEach { pid ->
            sendFrameToPeer(pid, payload)
        }
    }

    suspend fun sendFileOverBluetooth(
        peerId: String,
        transferId: String,
        file: File,
        mimeType: String,
        sha256: String,
        isCancelled: () -> Boolean = { false },
        onProgress: (sent: Long, total: Long, bps: Long) -> Unit
    ): Result<Unit> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        runCatching {
            val sock = activeSockets[peerId] ?: throw IllegalStateException("Bluetooth peer not connected")
            if (!sock.isConnected) throw IllegalStateException("Bluetooth socket disconnected")

            val fileName = file.name
            val totalBytes = file.length()
            val me = crypto.getOrCreateIdentity().peerId

            val startFrame = JSONObject().apply {
                put("type", "bt_file_start")
                put("fromPeerId", me)
                put("transferId", transferId)
                put("fileName", fileName)
                put("mimeType", mimeType)
                put("totalBytes", totalBytes)
                put("sha256", sha256)
            }
            if (!writeFrame(peerId, sock, startFrame)) {
                throw java.io.IOException("Failed to write bt_file_start")
            }

            val buf = ByteArray(64 * 1024)
            val tidBytes = transferId.toByteArray(Charsets.UTF_8)
            var transferred = 0L
            var lastBpsTime = System.currentTimeMillis()
            var lastBpsBytes = 0L
            var currentBps = 0L
            val lock = socketLocks.computeIfAbsent(peerId) { Any() }

            file.inputStream().buffered(128 * 1024).use { fis ->
                val dos = outputStreams.computeIfAbsent(peerId) {
                    DataOutputStream(BufferedOutputStream(sock.outputStream, 128 * 1024))
                }
                while (transferred < totalBytes) {
                    if (isCancelled() || !running || !sock.isConnected) {
                        throw java.io.IOException("Bluetooth transfer cancelled or disconnected")
                    }
                    val read = fis.read(buf)
                    if (read <= 0) break
                    // Binary frame: [4B totalLen][0x01][1B tidLen][tidBytes][raw chunk bytes] — zero Base64 overhead
                    val frameLen = 2 + tidBytes.size + read
                    val ok = synchronized(lock) {
                        runCatching {
                            dos.writeInt(frameLen)
                            dos.writeByte(0x01)
                            dos.writeByte(tidBytes.size)
                            dos.write(tidBytes)
                            dos.write(buf, 0, read)
                            true
                        }.getOrDefault(false)
                    }
                    if (!ok) {
                        throw java.io.IOException("Bluetooth socket write failed during binary chunk")
                    }
                    transferred += read

                    val now = System.currentTimeMillis()
                    val dt = now - lastBpsTime
                    if (dt >= 400 || transferred >= totalBytes) {
                        synchronized(lock) { runCatching { dos.flush() } }
                        currentBps = if (dt > 0) ((transferred - lastBpsBytes) * 1000L) / dt else currentBps
                        lastBpsTime = now
                        lastBpsBytes = transferred
                        onProgress(transferred, totalBytes, currentBps)
                    }
                }
                synchronized(lock) { runCatching { dos.flush() } }
            }

            val completeFrame = JSONObject().apply {
                put("type", "bt_file_complete")
                put("fromPeerId", me)
                put("transferId", transferId)
                put("sha256", sha256)
            }
            writeFrame(peerId, sock, completeFrame)
            onProgress(totalBytes, totalBytes, currentBps)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun acceptLoop() {
        while (running) {
            if (!isBluetoothReady()) {
                delay(4000)
                continue
            }
            try {
                val srv = btAdapter?.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                serverSocket = srv
                while (running && srv != null) {
                    val client = srv.accept()
                    scope.launch { handleSocket(client) }
                }
            } catch (_: Throwable) {
                runCatching { serverSocket?.close() }
                serverSocket = null
                delay(4000)
            }
        }
    }

    private suspend fun bondedConnectLoop() {
        while (running) {
            if (isBluetoothReady()) {
                probeBondedDevicesOnce()
            } else if (_connectedPeers.value.isNotEmpty()) {
                activeSockets.values.forEach { runCatching { it.close() } }
                activeSockets.clear()
                _connectedPeers.value = emptyMap()
            }
            delay(if (_connectedPeers.value.isEmpty()) 3500L else 8000L)
        }
    }

    fun triggerImmediateConnect() {
        if (!running || !isBluetoothReady()) return
        scope.launch {
            runCatching { probeBondedDevicesOnce() }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun probeBondedDevicesOnce() {
        if (!isBluetoothReady()) return
        val bonded = runCatching { btAdapter?.bondedDevices.orEmpty() }.getOrElse { emptySet() }
        val connectedAddrs = _connectedPeers.value.values.map { it.deviceAddress }.toSet()

        // Send keepalive ping to already connected peers
        _connectedPeers.value.keys.forEach { pid ->
            activeSockets[pid]?.let { sock ->
                writeFrame(pid, sock, JSONObject().put("type", "bt_ping").put("sentAtMs", System.currentTimeMillis()))
            }
        }

        for (dev in bonded) {
            if (!running) break
            val majorClass = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
            if (majorClass == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO ||
                majorClass == android.bluetooth.BluetoothClass.Device.Major.WEARABLE ||
                majorClass == android.bluetooth.BluetoothClass.Device.Major.PERIPHERAL ||
                majorClass == android.bluetooth.BluetoothClass.Device.Major.IMAGING ||
                majorClass == android.bluetooth.BluetoothClass.Device.Major.TOY ||
                majorClass == android.bluetooth.BluetoothClass.Device.Major.HEALTH
            ) {
                continue
            }
            val addr = dev.address ?: continue
            if (addr in connectedAddrs || !connectingAddrs.add(addr)) continue
            scope.launch {
                try {
                    connectToDevice(dev)
                } finally {
                    connectingAddrs.remove(addr)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectToDevice(device: BluetoothDevice) {
        try {
            runCatching { btAdapter?.cancelDiscovery() }
            val sock = try {
                device.createRfcommSocketToServiceRecord(SERVICE_UUID).also { it.connect() }
            } catch (_: Throwable) {
                device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID).also { it.connect() }
            }
            handleSocket(sock)
        } catch (_: Throwable) {
            // Peer device might not have PulseShare open or is out of range
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun handleSocket(sock: BluetoothSocket) {
        var boundPeerId: String? = null
        val addr = runCatching { sock.remoteDevice?.address.orEmpty() }.getOrDefault("")
        try {
            val settings = settingsStore.current()
            val me = crypto.getOrCreateIdentity()
            val hello = JSONObject().apply {
                put("type", "bt_hello")
                put("fromPeerId", me.peerId)
                put("username", settings.username.ifBlank { me.peerId.take(10) })
                put("displayName", settings.displayName.ifBlank { "PulseShare User" })
                put("ed25519PublicKey", me.ed25519PublicKeyB64)
                put("x25519PublicKey", me.x25519PublicKeyB64)
            }
            val rawHello = hello.toString().toByteArray(Charsets.UTF_8)
            val dos = DataOutputStream(sock.outputStream)
            dos.writeInt(rawHello.size)
            dos.write(rawHello)
            dos.flush()

            val dis = DataInputStream(java.io.BufferedInputStream(sock.inputStream, 64 * 1024))
            while (running && sock.isConnected) {
                val len = dis.readInt()
                if (len <= 0 || len > 8 * 1024 * 1024) break
                val buf = ByteArray(len)
                dis.readFully(buf)

                // Fast-path binary file chunk: [0x01][1B tidLen][tidBytes][raw chunk bytes]
                if (buf[0] == 0x01.toByte() && len > 2) {
                    val from = boundPeerId ?: continue
                    val tidLen = buf[1].toInt() and 0xFF
                    if (2 + tidLen <= len) {
                        val tid = String(buf, 2, tidLen, Charsets.UTF_8)
                        val rawOffset = 2 + tidLen
                        val rawLen = len - rawOffset
                        val st = incomingBtFiles[tid]
                        if (st != null && rawLen > 0) {
                            st.fos.write(buf, rawOffset, rawLen)
                            st.digest.update(buf, rawOffset, rawLen)
                            st.receivedBytes += rawLen
                            val now = System.currentTimeMillis()
                            val dt = now - st.lastBpsTime
                            if (dt >= 400 || st.receivedBytes >= st.totalBytes) {
                                val currentBps = if (dt > 0) ((st.receivedBytes - st.lastBpsBytes) * 1000L) / dt else 0L
                                st.lastBpsTime = now
                                st.lastBpsBytes = st.receivedBytes
                                _events.emit(
                                    BtTransportEvent.FileChunkProgress(
                                        transferId = tid,
                                        peerId = from,
                                        fileName = st.fileName,
                                        mimeType = st.mimeType,
                                        transferredBytes = st.receivedBytes,
                                        totalBytes = st.totalBytes,
                                        speedBytesPerSec = currentBps,
                                        completedFile = null,
                                        sha256 = st.sha256
                                    )
                                )
                            }
                        }
                    }
                    continue
                }

                val json = runCatching { JSONObject(String(buf, Charsets.UTF_8)) }.getOrNull() ?: continue
                val type = json.optString("type")
                val from = json.optString("fromPeerId").takeIf { it.isNotBlank() } ?: boundPeerId

                if (type == "bt_hello" && from != null) {
                    boundPeerId = from
                    val old = activeSockets.put(from, sock)
                    if (old != null && old !== sock) {
                        runCatching { old.close() }
                    }
                    val dName = json.optString("displayName", from.take(10))
                    _connectedPeers.value = _connectedPeers.value + (
                        from to BtPeerInfo(
                            peerId = from,
                            displayName = dName,
                            deviceAddress = addr,
                            latencyMs = 25,
                            lastSeenMs = System.currentTimeMillis()
                        )
                    )
                    _events.emit(BtTransportEvent.FrameReceived(from, json))
                    continue
                }

                if (from == null) continue
                when (type) {
                    "bt_ping" -> {
                        writeFrame(
                            from,
                            sock,
                            JSONObject()
                                .put("type", "bt_pong")
                                .put("fromPeerId", me.peerId)
                                .put("sentAtMs", json.optLong("sentAtMs", System.currentTimeMillis()))
                        )
                    }
                    "bt_pong" -> {
                        val sentAt = json.optLong("sentAtMs", 0L)
                        val rtt = if (sentAt > 0L) (System.currentTimeMillis() - sentAt).toInt().coerceIn(1, 5000) else 25
                        _connectedPeers.value[from]?.let { cur ->
                            _connectedPeers.value = _connectedPeers.value + (
                                from to cur.copy(latencyMs = rtt, lastSeenMs = System.currentTimeMillis())
                            )
                        }
                    }
                    "bt_wifi_handshake" -> {
                        val arr = json.optJSONArray("endpoints")
                        val eps = mutableListOf<String>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) eps.add(arr.getString(i))
                        }
                        val isHotspot = json.optBoolean("isHotspot", false)
                        _events.emit(BtTransportEvent.WifiHandshakeReceived(from, eps, isHotspot))
                    }
                    "bt_file_start" -> {
                        val tid = json.getString("transferId")
                        val fName = json.getString("fileName")
                        val mime = json.optString("mimeType", "application/octet-stream")
                        val tot = json.optLong("totalBytes", 0L)
                        val sha = json.optString("sha256", "")
                        val partFile = File(receivedDir, "$tid.part")
                        val finalFile = File(receivedDir, fName)
                        val st = IncomingBtFileState(
                            transferId = tid,
                            peerId = from,
                            fileName = fName,
                            mimeType = mime,
                            totalBytes = tot,
                            sha256 = sha,
                            partFile = partFile,
                            finalFile = finalFile,
                            fos = BufferedOutputStream(FileOutputStream(partFile), 64 * 1024),
                            digest = MessageDigest.getInstance("SHA-256")
                        )
                        incomingBtFiles[tid] = st
                        _events.emit(
                            BtTransportEvent.FileChunkProgress(
                                transferId = tid,
                                peerId = from,
                                fileName = fName,
                                mimeType = mime,
                                transferredBytes = 0L,
                                totalBytes = tot,
                                speedBytesPerSec = 0L,
                                completedFile = null,
                                sha256 = sha
                            )
                        )
                    }
                    "bt_file_chunk" -> {
                        val tid = json.getString("transferId")
                        val st = incomingBtFiles[tid]
                        if (st != null) {
                            val b64 = json.getString("dataB64")
                            val raw = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                            st.fos.write(raw)
                            st.digest.update(raw)
                            st.receivedBytes += raw.size
                            val now = System.currentTimeMillis()
                            val dt = now - st.lastBpsTime
                            if (dt >= 400 || st.receivedBytes >= st.totalBytes) {
                                val currentBps = if (dt > 0) ((st.receivedBytes - st.lastBpsBytes) * 1000L) / dt else 0L
                                st.lastBpsTime = now
                                st.lastBpsBytes = st.receivedBytes
                                _events.emit(
                                    BtTransportEvent.FileChunkProgress(
                                        transferId = tid,
                                        peerId = from,
                                        fileName = st.fileName,
                                        mimeType = st.mimeType,
                                        transferredBytes = st.receivedBytes,
                                        totalBytes = st.totalBytes,
                                        speedBytesPerSec = currentBps,
                                        completedFile = null,
                                        sha256 = st.sha256
                                    )
                                )
                            }
                        }
                    }
                    "bt_file_complete" -> {
                        val tid = json.getString("transferId")
                        val st = incomingBtFiles.remove(tid)
                        if (st != null) {
                            runCatching {
                                st.fos.flush()
                                st.fos.close()
                            }
                            val computedSha = st.digest.digest().joinToString("") { "%02x".format(it) }
                            val finalTarget = if (st.partFile.renameTo(st.finalFile)) st.finalFile else st.partFile
                            _events.emit(
                                BtTransportEvent.FileChunkProgress(
                                    transferId = tid,
                                    peerId = from,
                                    fileName = st.fileName,
                                    mimeType = st.mimeType,
                                    transferredBytes = st.receivedBytes,
                                    totalBytes = st.totalBytes,
                                    speedBytesPerSec = 0L,
                                    completedFile = finalTarget,
                                    sha256 = computedSha
                                )
                            )
                        }
                    }
                    else -> {
                        _connectedPeers.value[from]?.let { cur ->
                            _connectedPeers.value = _connectedPeers.value + (
                                from to cur.copy(lastSeenMs = System.currentTimeMillis())
                            )
                        }
                        _events.emit(BtTransportEvent.FrameReceived(from, json))
                    }
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "BT socket closed for $boundPeerId: ${t.message}")
        } finally {
            runCatching { sock.close() }
            val pid = boundPeerId
            if (pid != null && activeSockets[pid] === sock) {
                activeSockets.remove(pid)
                outputStreams.remove(pid)
                _connectedPeers.value = _connectedPeers.value - pid
            }
        }
    }

    private fun writeFrame(peerId: String, sock: BluetoothSocket, json: JSONObject): Boolean {
        val lock = socketLocks.getOrPut(peerId) { Any() }
        return synchronized(lock) {
            runCatching {
                val bytes = json.toString().toByteArray(Charsets.UTF_8)
                val dos = outputStreams.computeIfAbsent(peerId) {
                    DataOutputStream(BufferedOutputStream(sock.outputStream, 128 * 1024))
                }
                dos.writeInt(bytes.size)
                dos.write(bytes)
                dos.flush()
                true
            }.onFailure {
                outputStreams.remove(peerId)
            }.getOrDefault(false)
        }
    }

    companion object {
        private const val TAG = "PulseBT"
        private const val SERVICE_NAME = "PulseShareBT"
        private val SERVICE_UUID: UUID = UUID.fromString("8f5e3c10-7b2a-4c9d-9e1f-4a6b8c0d1e2f")
    }
}
