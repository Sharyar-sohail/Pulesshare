package com.sharyar.pulseshare.hotspot

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.domain.model.DualShareLinks
import com.sharyar.pulseshare.domain.model.HotspotShareState
import com.sharyar.pulseshare.network.LanTransportEngine
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Offline Hotspot & LAN App/File Sharing Portal + Public Internet Link generator:
 * - Clean APK Portal URLs: Hotspot + LAN endpoints (`http://<ip>:8080`)
 * - Public Internet APK & File download links via zero-auth HTTPS upload (Gofile / Tmpfiles)
 * - Supports HTTP Range (206 Partial Content) for fast resumable downloads of APKs or shared files
 */
interface WebPortalListener {
    suspend fun onWebPinUnlocked(remoteIp: String)
    suspend fun onWebPairingRequest(remoteIp: String, browserCode: String, submittedCode: String): Pair<Boolean, String>
    suspend fun checkWebPairStatus(remoteIp: String): String
    suspend fun onWebFileUpload(file: File, fileName: String, mimeType: String, remoteIp: String)
    suspend fun onWebChatMessage(remoteIp: String, senderName: String, text: String): Boolean
    suspend fun getWebChatMessages(remoteIp: String): List<JSONObject>
    suspend fun getChatFile(messageId: String): Triple<File, String, String>?
}

class HotspotApkServer(
    private val context: Context,
    private val lanEngine: LanTransportEngine
) {
    var webPortalListener: WebPortalListener? = null
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("HotspotApkServer", "Server async error: ${t.message}", t)
        }
    )
    private var server: ApkHttpServer? = null
    private var activeServerPort: Int = 8080
    private val sharedFiles = ConcurrentHashMap<String, Triple<File, String, String>>()

    fun shareFileFromChat(file: File, displayName: String, mimeType: String): String {
        val token = UUID.randomUUID().toString().replace("-", "").take(8)
        sharedFiles[token] = Triple(file, displayName, mimeType)
        return token
    }

    data class WebRadarClient(
        val clientId: String,
        val displayName: String,
        val ip: String,
        val pcCode: String? = null,
        val lastSeenMs: Long = System.currentTimeMillis()
    )

    private val _activeWebClients = MutableStateFlow<List<WebRadarClient>>(emptyList())
    val activeWebClients: StateFlow<List<WebRadarClient>> = _activeWebClients
    private val webRadarClientMap = ConcurrentHashMap<String, WebRadarClient>()

    private fun recordWebRadarClient(clientId: String, displayName: String, ip: String, pcCode: String? = null) {
        val now = System.currentTimeMillis()
        webRadarClientMap[clientId] = WebRadarClient(
            clientId = clientId,
            displayName = displayName.ifBlank { "PC Browser ($ip)" },
            ip = ip,
            pcCode = pcCode,
            lastSeenMs = now
        )
        pruneAndEmitWebRadarClients(now)
    }

    private fun pruneAndEmitWebRadarClients(now: Long = System.currentTimeMillis()) {
        val expired = webRadarClientMap.entries.filter { now - it.value.lastSeenMs > 45_000L }.map { it.key }
        expired.forEach { webRadarClientMap.remove(it) }
        val expiredPcCodes = pcRegisteredLastSeen.entries.filter { now - it.value > 60_000L }.map { it.key }
        expiredPcCodes.forEach { code ->
            pcRegisteredLastSeen.remove(code)
            pcRegisteredCodes.remove(code)
            pcRegisteredNames.remove(code)
        }
        _activeWebClients.value = webRadarClientMap.values.sortedByDescending { it.lastSeenMs }
    }

    private val _state = MutableStateFlow(HotspotShareState())
    val state: StateFlow<HotspotShareState> = _state

    fun startSharing(preferredPort: Int = 8080, generatePublicUrl: Boolean = true): HotspotShareState {
        if (server == null) {
            val apkFile = File(context.applicationInfo.sourceDir)
            val apkSha256 = CryptoManager.sha256Hex(apkFile)
            val certSha256 = getOwnSigningCertSha256()

            var activePort = preferredPort
            val httpServer = runCatching {
                ApkHttpServer(preferredPort, apkFile, apkSha256, certSha256).apply {
                    start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                }
            }.getOrElse {
                activePort = 8787
                ApkHttpServer(activePort, apkFile, apkSha256, certSha256).apply {
                    start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                }
            }
            server = httpServer
            activeServerPort = activePort
        }

        val ips = lanEngine.getLocalIpv4Addresses()
        val hotspotIp = ips.firstOrNull { it.second }?.first
        val lanIps = ips.filter { !it.second }.map { it.first }
        val preferredIp = hotspotIp ?: lanIps.firstOrNull() ?: "192.168.43.1"

        val portalUrl = "http://$preferredIp:$activeServerPort"
        val hotspotUrl = hotspotIp?.let { "http://$it:$activeServerPort" } ?: ""
        val lanUrls = lanIps.map { "http://$it:$activeServerPort" }
        val apkFile = File(context.applicationInfo.sourceDir)

        val pin = _state.value.securityPin.ifBlank {
            String.format("%06d", (100000..999999).random())
        }

        val next = _state.value.copy(
            active = true,
            serverUrl = portalUrl,
            hotspotUrl = hotspotUrl,
            lanUrls = lanUrls,
            qrPayload = portalUrl,
            apkSha256 = _state.value.apkSha256.ifBlank { CryptoManager.sha256Hex(apkFile) },
            signingCertSha256 = _state.value.signingCertSha256.ifBlank { getOwnSigningCertSha256() },
            apkSizeBytes = apkFile.length(),
            securityPin = pin
        )
        _state.value = next

        if (generatePublicUrl && next.publicUrl.isBlank() && !next.publicUploadBusy) {
            scope.launch { generatePublicApkLink() }
        }
        return next
    }

    fun startPcWebPortal(): HotspotShareState {
        val st = startSharing(generatePublicUrl = true)
        if (st.publicCommUrl.isBlank() && !st.publicCommBusy) {
            scope.launch { generatePublicCommLink() }
        }
        return _state.value
    }

    @Volatile
    private var activeTunnelSession: com.jcraft.jsch.Session? = null

    suspend fun generatePublicCommLink(): Result<String> = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(publicCommBusy = true)
        val res = runCatching {
            // 1. Open a live reverse SSH/TLS tunnel directly to this phone's localhost:8080
            // Active ONLY while this mobile server is running; zero third-party server installed.
            val tunnelUrl = openLiveReverseTunnel(activeServerPort)
            if (!tunnelUrl.isNullOrBlank()) {
                return@runCatching tunnelUrl
            }
            // 2. Fallback: Direct global IPv6 on mobile/Wi-Fi
            val globalIpv6 = findGlobalIpv6Address()
            if (!globalIpv6.isNullOrBlank()) {
                return@runCatching "http://[$globalIpv6]:$activeServerPort"
            }
            // 3. Fallback: UPnP IGD port mapping on Wi-Fi router + public IPv4
            val upnpUrl = tryOpenUpnpPort(activeServerPort)
            if (!upnpUrl.isNullOrBlank()) {
                return@runCatching upnpUrl
            }
            error("Live public tunnel unavailable on current network. Ensure internet is active and tap Retry.")
        }
        res.onSuccess { url ->
            _state.value = _state.value.copy(publicCommUrl = url, publicCommBusy = false)
        }.onFailure {
            _state.value = _state.value.copy(publicCommBusy = false)
        }
        res
    }

    private fun openLiveReverseTunnel(localPort: Int): String? {
        runCatching { activeTunnelSession?.disconnect() }
        activeTunnelSession = null

        data class TunnelTarget(val host: String, val port: Int, val user: String, val remotePort: Int, val useKey: Boolean = false)
        val targets = listOf(
            TunnelTarget("a.pinggy.io", 443, "a", 0, useKey = false),
            TunnelTarget("free.pinggy.io", 443, "a", 0, useKey = false),
            TunnelTarget("serveo.net", 22, "pulseshare", 80, useKey = false),
            TunnelTarget("localhost.run", 22, "nokey", 80, useKey = true)
        )

        for (t in targets) {
            val foundUrl = runCatching {
                val jsch = com.jcraft.jsch.JSch()
                if (t.useKey) {
                    runCatching {
                        val kp = com.jcraft.jsch.KeyPair.genKeyPair(jsch, com.jcraft.jsch.KeyPair.RSA, 2048)
                        val priv = java.io.ByteArrayOutputStream()
                        val pub = java.io.ByteArrayOutputStream()
                        kp.writePrivateKey(priv)
                        kp.writePublicKey(pub, "pulseshare@android")
                        kp.dispose()
                        jsch.addIdentity("pulseshare_ephemeral", priv.toByteArray(), pub.toByteArray(), null)
                    }
                }
                val session = jsch.getSession(t.user, t.host, t.port).apply {
                    setPassword("")
                    userInfo = object : com.jcraft.jsch.UserInfo {
                        override fun getPassphrase(): String? = null
                        override fun getPassword(): String? = ""
                        override fun promptPassword(message: String?): Boolean = true
                        override fun promptPassphrase(message: String?): Boolean = true
                        override fun promptYesNo(message: String?): Boolean = true
                        override fun showMessage(message: String?) {}
                    }
                    setConfig("StrictHostKeyChecking", "no")
                    setConfig(
                        "PreferredAuthentications",
                        if (t.useKey) "publickey,keyboard-interactive,password,none" else "none,keyboard-interactive,password"
                    )
                    serverAliveInterval = 20_000
                    serverAliveCountMax = 3
                }
                session.connect(10_000)
                session.setPortForwardingR(t.remotePort, "127.0.0.1", localPort)
                val channel = session.openChannel("shell") as com.jcraft.jsch.ChannelShell
                channel.setPty(true)
                channel.setPtyType("vt100")
                val inStream = channel.inputStream
                channel.connect(6_000)

                val urlRegex = Regex("https?://(?!dashboard\\.|admin\\.|www\\.)[a-zA-Z0-9-]+\\.(lhr\\.life|localhost\\.run|serveo\\.net|serveousercontent\\.com|a\\.pinggy\\.link|free\\.pinggy\\.link|pinggy\\.link)[^\\s\"'<>|│]*")
                val acc = StringBuilder()
                val buf = ByteArray(1024)
                var url: String? = null
                val deadline = System.currentTimeMillis() + 14_000L
                while (System.currentTimeMillis() < deadline && url == null) {
                    if (inStream.available() > 0) {
                        val n = inStream.read(buf)
                        if (n <= 0) break
                        acc.append(String(buf, 0, n, Charsets.UTF_8))
                        val clean = acc.toString().replace(Regex("\u001B\\[[;\\d]*[A-Za-z]"), "")
                        val m = urlRegex.find(clean)
                        if (m != null) {
                            url = m.value.trimEnd('.', ',', ';', ')', '|', '│', ']')
                            break
                        }
                    } else {
                        Thread.sleep(100)
                    }
                }
                if (url != null) {
                    activeTunnelSession = session
                    // Drain shell output in background so SSH channel buffer never stalls
                    scope.launch {
                        runCatching {
                            val drainBuf = ByteArray(1024)
                            while (session.isConnected && channel.isConnected) {
                                if (inStream.available() > 0) inStream.read(drainBuf) else kotlinx.coroutines.delay(500)
                            }
                        }
                    }
                    url
                } else {
                    runCatching { channel.disconnect() }
                    runCatching { session.disconnect() }
                    null
                }
            }.getOrNull()
            if (!foundUrl.isNullOrBlank()) return foundUrl
        }
        return null
    }

    private fun findGlobalIpv6Address(): String? {
        return runCatching {
            val ifaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is java.net.Inet6Address &&
                        !addr.isLoopbackAddress &&
                        !addr.isLinkLocalAddress &&
                        !addr.isSiteLocalAddress &&
                        !addr.isMulticastAddress
                    ) {
                        val host = addr.hostAddress?.substringBefore('%') ?: continue
                        if (!host.startsWith("fd", ignoreCase = true) && !host.startsWith("fc", ignoreCase = true)) {
                            return host
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun tryOpenUpnpPort(port: Int): String? {
        return runCatching {
            val localIp = lanEngine.getLocalIpv4Addresses().firstOrNull { !it.second }?.first ?: return null
            val mSearch = ("M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n").toByteArray()
            val pkt = java.net.DatagramPacket(ByteArray(2048), 2048)
            java.net.DatagramSocket().apply { soTimeout = 1800 }.use { sock ->
                val group = java.net.InetAddress.getByName("239.255.255.250")
                sock.send(java.net.DatagramPacket(mSearch, mSearch.size, group, 1900))
                sock.receive(pkt)
            }
            val resp = String(pkt.data, 0, pkt.length)
            val locLine = resp.lines().firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) } ?: return null
            val descUrl = locLine.substringAfter(":").trim()
            val client = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).build()
            val descBody = client.newCall(Request.Builder().url(descUrl).build()).execute().use { it.body?.string().orEmpty() }
            val ctrlMatch = Regex("<serviceType>urn:schemas-upnp-org:service:WANIPConnection:1</serviceType>[\\s\\S]*?<controlURL>(.*?)</controlURL>").find(descBody)
                ?: Regex("<serviceType>urn:schemas-upnp-org:service:WANPPPConnection:1</serviceType>[\\s\\S]*?<controlURL>(.*?)</controlURL>").find(descBody)
                ?: return null
            val ctrlPath = ctrlMatch.groupValues[1].trim()
            val baseUri = java.net.URI(descUrl)
            val ctrlUrl = if (ctrlPath.startsWith("http")) ctrlPath else "${baseUri.scheme}://${baseUri.authority}${if (ctrlPath.startsWith("/")) ctrlPath else "/$ctrlPath"}"
            val soap = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:AddPortMapping xmlns:u="urn:schemas-upnp-org:service:WANIPConnection:1"><NewRemoteHost></NewRemoteHost><NewExternalPort>$port</NewExternalPort><NewProtocol>TCP</NewProtocol><NewInternalPort>$port</NewInternalPort><NewInternalClient>$localIp</NewInternalClient><NewEnabled>1</NewEnabled><NewPortMappingDescription>PulseShare</NewPortMappingDescription><NewLeaseDuration>3600</NewLeaseDuration></u:AddPortMapping></s:Body></s:Envelope>"""
            val soapReq = Request.Builder()
                .url(ctrlUrl)
                .addHeader("SOAPAction", "\"urn:schemas-upnp-org:service:WANIPConnection:1#AddPortMapping\"")
                .post(okhttp3.RequestBody.create("text/xml; charset=utf-8".toMediaType(), soap))
                .build()
            val mapOk = client.newCall(soapReq).execute().use { it.isSuccessful }
            if (!mapOk) return null
            val pubIp = client.newCall(Request.Builder().url("https://api.ipify.org").build()).execute().use { it.body?.string()?.trim() }
            if (!pubIp.isNullOrBlank()) "http://$pubIp:$port" else null
        }.getOrNull()
    }

    private fun buildPortableLiveCommHtml(sessionPin: String): String {
        return """<!DOCTYPE html>
<html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>PulseShare Live Cross-Region Portal</title>
<script src="https://unpkg.com/mqtt/dist/mqtt.min.js"></script>
<style>
*{box-sizing:border-box;margin:0;padding:0;font-family:system-ui,-apple-system,sans-serif}
body{background:#060b16;color:#f8fafc;min-height:100vh;padding:20px;display:flex;justify-content:center}
.wrap{width:100%;max-width:680px}
.card{background:#0d1526;border:1px solid #1e293b;border-radius:18px;padding:20px;margin-bottom:16px}
.btn{background:#0284c7;color:#fff;border:none;border-radius:12px;padding:11px 18px;font-weight:700;cursor:pointer}
.btn-g{background:#059669}
.inp{width:100%;padding:12px;background:#070c17;border:1px solid #334155;border-radius:12px;color:#fff;font-size:15px}
.code-pill{display:inline-flex;align-items:center;gap:8px;background:#091326;border:1px solid #38bdf8;color:#38bdf8;padding:8px 14px;border-radius:12px;font-family:monospace;font-size:18px;font-weight:800;cursor:pointer;margin:4px}
.chat{height:260px;overflow-y:auto;background:#070c17;border:1px solid #1e293b;border-radius:12px;padding:12px;margin:12px 0;display:flex;flex-direction:column;gap:8px}
.b{max-width:80%;padding:9px 13px;border-radius:12px;font-size:14px}.me{align-self:flex-end;background:#0284c7}.them{align-self:flex-start;background:#1e293b}
</style></head><body><div class="wrap">
<div class="card" style="text-align:center">
  <h2 style="color:#38bdf8">⚡ PulseShare Live Communication</h2>
  <p style="color:#94a3b8;font-size:13px;margin-top:4px">Mobile-Hosted Live Session • Active only while host mobile is online</p>
</div>
<div id="lockBox" class="card" style="text-align:center">
  <h3 style="margin-bottom:8px">🔑 Enter the Key</h3>
  <p style="color:#94a3b8;font-size:13px;margin-bottom:12px">Enter the 6-digit key displayed on the PulseShare mobile app:</p>
  <input id="keyInp" class="inp" maxlength="6" placeholder="000000" style="text-align:center;font-family:monospace;font-size:24px;letter-spacing:6px;margin-bottom:12px">
  <button class="btn" style="width:100%" onclick="unlock()">Unlock Session</button>
</div>
<div id="mainBox" style="display:none">
  <div class="card">
    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:10px">
      <div><div style="font-size:11px;color:#94a3b8">YOUR 6-DIGIT PC CODE</div><div id="myCode" style="font-family:monospace;font-size:26px;font-weight:800;color:#38bdf8">------</div></div>
      <div id="hostStatus" style="font-size:12px;color:#f59e0b;font-weight:700">Connecting to mobile server...</div>
    </div>
  </div>
  <div class="card">
    <h3 style="margin-bottom:6px">🌐 Click Any Live PC Code to Chat</h3>
    <p style="color:#94a3b8;font-size:12px;margin-bottom:8px">Both users open this link and click each other's 6-digit code:</p>
    <div id="peersBox"><span style="color:#64748b;font-size:13px">Waiting for another PC...</span></div>
  </div>
  <div id="chatCard" class="card" style="display:none">
    <h3 id="chatTitle" style="color:#10b981;margin-bottom:6px">💬 Paired Chat</h3>
    <div id="chatBox" class="chat"></div>
    <div style="display:flex;gap:8px"><input id="msgInp" class="inp" placeholder="Type message..."><button class="btn btn-g" onclick="sendMsg()">Send</button></div>
  </div>
</div></div>
<script>
const EXPECTED="$sessionPin";
const myCode=sessionStorage.getItem('p_code')||Math.floor(100000+Math.random()*900000).toString();
sessionStorage.setItem('p_code',myCode);
let client=null,partner='',livePeers={},hostAlive=false;
const topicBase='pulseshare/pcweb/'+EXPECTED;
function unlock(){
  if(document.getElementById('keyInp').value.trim()!==EXPECTED){alert('Invalid key!');return;}
  document.getElementById('lockBox').style.display='none';
  document.getElementById('mainBox').style.display='block';
  document.getElementById('myCode').innerText=myCode;
  client=mqtt.connect('wss://broker.emqx.io:8084/mqtt');
  client.on('connect',()=>{
    client.subscribe(topicBase+'/#');
    client.publish(topicBase+'/presence',JSON.stringify({code:myCode,ts:Date.now()}));
    setInterval(()=>{if(client.connected)client.publish(topicBase+'/presence',JSON.stringify({code:myCode,ts:Date.now()}));},4000);
  });
  client.on('message',(t,p)=>{
    try{const d=JSON.parse(p.toString());
      if(t.endsWith('/host_alive')){hostAlive=true;document.getElementById('hostStatus').innerText='🟢 Mobile Server Live';document.getElementById('hostStatus').style.color='#10b981';}
      if(t.endsWith('/host_offline')){hostAlive=false;document.getElementById('hostStatus').innerText='🔴 Mobile Server Offline';document.getElementById('hostStatus').style.color='#ef4444';}
      if(t.endsWith('/presence')&&d.code&&d.code!==myCode){livePeers[d.code]=Date.now();renderPeers();}
      if(t.endsWith('/pair')&&d.to===myCode){partner=d.from;openChat();}
      if(t.endsWith('/chat')&&((d.from===myCode&&d.to===partner)||(d.from===partner&&d.to===myCode))){addBubble(d.from===myCode,d.text);}
    }catch(e){}
  });
}
function renderPeers(){
  const now=Date.now(),box=document.getElementById('peersBox');
  const codes=Object.keys(livePeers).filter(c=>now-livePeers[c]<15000);
  if(!codes.length){box.innerHTML='<span style="color:#64748b;font-size:13px">Waiting for another PC...</span>';return;}
  box.innerHTML=codes.map(c=>'<button class="code-pill" onclick="pairWith(\''+c+'\')">🖥️ '+c+' (Click to Chat)</button>').join('');
}
function pairWith(c){partner=c;client.publish(topicBase+'/pair',JSON.stringify({from:myCode,to:c}));openChat();}
function openChat(){document.getElementById('chatCard').style.display='block';document.getElementById('chatTitle').innerText='🟢 Chatting with PC: '+partner;}
function sendMsg(){const i=document.getElementById('msgInp');const tx=i.value.trim();if(!tx||!partner)return;i.value='';client.publish(topicBase+'/chat',JSON.stringify({from:myCode,to:partner,text:tx}));}
function addBubble(me,tx){const b=document.getElementById('chatBox');const d=document.createElement('div');d.className='b '+(me?'me':'them');d.innerText=tx;b.appendChild(d);b.scrollTop=b.scrollHeight;}
</script></body></html>"""
    }

    suspend fun generatePublicApkLink(): Result<String> = withContext(Dispatchers.IO) {
        val apkFile = File(context.applicationInfo.sourceDir)
        _state.value = _state.value.copy(publicUploadBusy = true, publicUploadError = null)
        val res = uploadFileToPublicRelay(apkFile, "PulseShare.apk", "application/vnd.android.package-archive")
        res.onSuccess { url ->
            _state.value = _state.value.copy(publicUrl = url, publicUploadBusy = false, publicUploadError = null)
        }.onFailure { err ->
            _state.value = _state.value.copy(publicUploadBusy = false, publicUploadError = err.message ?: "Upload failed")
        }
        res
    }

    suspend fun shareFileWithDualLinks(
        file: File,
        displayName: String,
        mimeType: String,
        includePublic: Boolean = true
    ): DualShareLinks = withContext(Dispatchers.IO) {
        if (server == null) {
            startSharing(generatePublicUrl = false)
        }
        val token = UUID.randomUUID().toString().replace("-", "").take(10)
        sharedFiles[token] = Triple(file, displayName, mimeType)

        val encodedName = URLEncoder.encode(displayName, "UTF-8").replace("+", "%20")
        val ips = lanEngine.getLocalIpv4Addresses()
        val orderedIps = (ips.filter { it.second }.map { it.first } + ips.filter { !it.second }.map { it.first }).distinct()
            .ifEmpty { listOf("192.168.43.1") }
        val localUrls = orderedIps.map { ip -> "http://$ip:$activeServerPort/share/$token/$encodedName" }

        var publicUrl: String? = null
        var publicErr: String? = null
        if (includePublic && file.exists()) {
            val res = uploadFileToPublicRelay(file, displayName, mimeType)
            publicUrl = res.getOrNull()
            publicErr = res.exceptionOrNull()?.message
        }
        DualShareLinks(
            fileName = displayName,
            localUrls = localUrls,
            primaryLocalUrl = localUrls.first(),
            publicUrl = publicUrl,
            publicError = publicErr
        )
    }

    private fun uploadFileToPublicRelay(
        file: File,
        uploadName: String,
        mimeType: String
    ): Result<String> = runCatching {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()

        val streamingBody = object : RequestBody() {
            override fun contentType() = mimeType.toMediaType()
            override fun contentLength() = file.length()
            override fun writeTo(sink: BufferedSink) {
                BufferedInputStream(FileInputStream(file), 64 * 1024).use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        sink.write(buf, 0, n)
                    }
                }
            }
        }

        // Primary public host: Gofile
        val gofileRes = runCatching {
            val srvReq = Request.Builder().url("https://api.gofile.io/servers").get().build()
            val srvName = client.newCall(srvReq).execute().use { r ->
                val obj = JSONObject(r.body?.string().orEmpty())
                obj.getJSONObject("data").getJSONArray("servers").getJSONObject(0).getString("name")
            }
            val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", uploadName, streamingBody)
                .build()
            val upReq = Request.Builder().url("https://$srvName.gofile.io/uploadFile").post(mp).build()
            client.newCall(upReq).execute().use { r ->
                val obj = JSONObject(r.body?.string().orEmpty())
                if (obj.optString("status") != "ok") error("Gofile upload failed")
                obj.getJSONObject("data").getString("downloadPage")
            }
        }
        if (gofileRes.isSuccess) return@runCatching gofileRes.getOrThrow()

        // Fallback 1: Tmpfiles.org
        val tmpRes = runCatching {
            val mp2 = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", uploadName, streamingBody)
                .build()
            val req2 = Request.Builder().url("https://tmpfiles.org/api/v1/upload").post(mp2).build()
            client.newCall(req2).execute().use { r ->
                val obj = JSONObject(r.body?.string().orEmpty())
                if (obj.optString("status") != "success") error("Tmpfiles upload failed")
                val rawUrl = obj.getJSONObject("data").getString("url")
                rawUrl.replace("https://tmpfiles.org/", "https://tmpfiles.org/dl/")
            }
        }
        if (tmpRes.isSuccess) return@runCatching tmpRes.getOrThrow()

        // Fallback 2: File.io (single-use or 1-day link)
        val fileIoRes = runCatching {
            val mp3 = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", uploadName, streamingBody)
                .build()
            val req3 = Request.Builder().url("https://file.io/?expires=1d").post(mp3).build()
            client.newCall(req3).execute().use { r ->
                val obj = JSONObject(r.body?.string().orEmpty())
                if (!obj.optBoolean("success", false)) error("File.io upload failed")
                obj.getString("link")
            }
        }
        if (fileIoRes.isSuccess) return@runCatching fileIoRes.getOrThrow()

        error("All public relay hosts unreachable.")
    }

    fun stopSharing() {
        runCatching { activeTunnelSession?.disconnect() }
        activeTunnelSession = null
        sseStreams.forEach { runCatching { it.close() } }
        sseStreams.clear()
        runCatching { server?.stop() }
        server = null
        sharedFiles.clear()
        _state.value = HotspotShareState(active = false)
    }

    fun refreshSecurityPin(): String {
        val newPin = String.format("%06d", (100000..999999).random())
        server?.authenticatedIps?.clear()
        _state.value = _state.value.copy(securityPin = newPin)
        return newPin
    }

    /**
     * Guest flow: accepts either the clean portal URL (e.g. "http://192.168.43.1:8080")
     * or direct APK URL, verifies SHA-256 and signing certificate via /metadata.json,
     * and returns Android's authorized ACTION_VIEW installer Intent via FileProvider.
     */
    suspend fun downloadAndVerifyGuestApk(
        inputUrl: String,
        expectedSha256: String? = null,
        expectedCertSha256: String? = null,
        onProgress: (Long, Long) -> Unit
    ): Result<Intent> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = inputUrl.trim().trimEnd('/')
            val isDirectApk = cleanBase.endsWith(".apk", ignoreCase = true)
            val apkUrl = if (isDirectApk) cleanBase else "$cleanBase/pulseshare.apk"
            val metaUrl = if (isDirectApk) "${cleanBase.substringBeforeLast('/')}/metadata.json" else "$cleanBase/metadata.json"

            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()

            var resolvedSha = expectedSha256
            var resolvedCert = expectedCertSha256
            if (resolvedSha.isNullOrBlank() || resolvedCert.isNullOrBlank()) {
                runCatching {
                    client.newCall(Request.Builder().url(metaUrl).get().build()).execute().use { mResp ->
                        if (mResp.isSuccessful) {
                            val json = JSONObject(mResp.body?.string().orEmpty())
                            if (resolvedSha.isNullOrBlank()) resolvedSha = json.optString("sha256")
                            if (resolvedCert.isNullOrBlank()) resolvedCert = json.optString("signingCertSha256")
                        }
                    }
                }
            }

            val dir = File(context.cacheDir, "apk_downloads").apply { mkdirs() }
            val partFile = File(dir, "pulseshare_guest.apk.part")
            val finalFile = File(dir, "pulseshare_guest.apk")
            val existingLen = if (partFile.exists()) partFile.length() else 0L

            val reqBuilder = Request.Builder().url(apkUrl)
            if (existingLen > 0) {
                reqBuilder.header("Range", "bytes=$existingLen-")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    error("HTTP ${resp.code} while downloading APK from $apkUrl")
                }
                val isPartial = resp.code == 206
                val body = resp.body ?: error("Empty APK response")
                val contentLength = body.contentLength()
                val total = if (isPartial) existingLen + contentLength else contentLength

                RandomAccessFile(partFile, "rw").use { raf ->
                    if (isPartial) raf.seek(existingLen) else raf.setLength(0L)
                    var written = if (isPartial) existingLen else 0L
                    val buf = ByteArray(64 * 1024)
                    BufferedInputStream(body.byteStream(), 64 * 1024).use { inp ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                            written += n
                            onProgress(written, total)
                        }
                    }
                }
            }

            val actualSha = CryptoManager.sha256Hex(partFile)
            if (!resolvedSha.isNullOrBlank() && !actualSha.equals(resolvedSha, ignoreCase = true)) {
                partFile.delete()
                error("APK SHA-256 checksum mismatch! Expected $resolvedSha, got $actualSha")
            }

            if (finalFile.exists()) finalFile.delete()
            partFile.renameTo(finalFile)

            val archiveCert = getApkArchiveSigningCertSha256(finalFile.absolutePath)
                ?: error("Could not verify APK signing certificate")
            if (!resolvedCert.isNullOrBlank() && !archiveCert.equals(resolvedCert, ignoreCase = true)) {
                finalFile.delete()
                error("APK signing certificate fingerprint mismatch!")
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                finalFile
            )
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    private fun getOwnSigningCertSha256(): String {
        return runCatching {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
            certBytes?.let { CryptoManager.sha256Hex(it) } ?: "UNKNOWN"
        }.getOrDefault("UNKNOWN")
    }

    private fun getApkArchiveSigningCertSha256(apkPath: String): String? {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
            } ?: return@runCatching null
            val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            bytes?.let { CryptoManager.sha256Hex(it) }
        }.getOrNull()
    }

    private val sharedWebRoomFiles = ConcurrentHashMap<String, Triple<File, String, Long>>()
    private val linkedWebSessions = ConcurrentHashMap<String, String>()
    private val webRoomMessages = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    private val pcRegisteredCodes = ConcurrentHashMap<String, String>() // code -> remoteIp
    private val pcRegisteredNames = ConcurrentHashMap<String, String>() // code -> displayName
    private val pcRegisteredLastSeen = ConcurrentHashMap<String, Long>() // code -> lastSeenMs
    private val pcPairLinks = ConcurrentHashMap<String, String>()       // code -> partnerCode
    private val pendingPhoneRequests = ConcurrentHashMap<String, String>() // clientKey -> phoneName
    private val sseStreams = java.util.concurrent.CopyOnWriteArrayList<java.io.OutputStream>()
    private val sseExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun pushSseEvent(event: String, dataJson: String = "{}") {
        if (sseStreams.isEmpty()) return
        val frame = "event: $event\ndata: $dataJson\n\n".toByteArray(Charsets.UTF_8)
        sseExecutor.execute {
            for (os in sseStreams) {
                try {
                    synchronized(os) {
                        os.write(frame)
                        os.flush()
                    }
                } catch (_: Throwable) {
                    sseStreams.remove(os)
                    runCatching { os.close() }
                }
            }
        }
    }

    fun queuePhoneFriendRequest(clientKey: String, phoneName: String) {
        val safeName = phoneName.ifBlank { "PulseShare Phone" }
        pendingPhoneRequests[clientKey] = safeName
        pushSseEvent("pair", JSONObject().put("phoneRequested", true).put("phoneName", safeName).toString())
    }
    private val pcPairMessages = ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArrayList<JSONObject>>() // pairId -> msgs
    private val pcPairFiles = ConcurrentHashMap<String, Pair<File, String>>() // token -> (file, name)

    private inner class ApkHttpServer(
        port: Int,
        private val apkFile: File,
        private val apkSha256: String,
        private val certSha256: String
    ) : NanoHTTPD(port) {

        init {
            val cacheTmp = File(context.cacheDir, "nano_tmp").apply { mkdirs() }
            System.setProperty("java.io.tmpdir", cacheTmp.absolutePath)
            setTempFileManagerFactory {
                object : NanoHTTPD.TempFileManager {
                    private val list = mutableListOf<NanoHTTPD.TempFile>()
                    override fun createTempFile(filename_hint: String?): NanoHTTPD.TempFile {
                        val f = File.createTempFile("nano_up_", ".bin", cacheTmp)
                        val tf = object : NanoHTTPD.TempFile {
                            override fun delete() { runCatching { f.delete() } }
                            override fun getName(): String = f.absolutePath
                            override fun open(): java.io.OutputStream = java.io.FileOutputStream(f)
                        }
                        list.add(tf)
                        return tf
                    }
                    override fun clear() {
                        list.forEach { runCatching { it.delete() } }
                        list.clear()
                    }
                }
            }
        }

        val authenticatedIps = ConcurrentHashMap.newKeySet<String>()

        private fun serveLockScreen(remoteIp: String, errorMsg: String?): Response {
            val errorHtml = if (!errorMsg.isNullOrBlank()) {
                """<div style="background: rgba(255, 42, 109, 0.15); border: 1px solid #ff2a6d; border-radius: 12px; padding: 12px; color: #ff2a6d; font-size: 13px; margin-bottom: 16px; font-weight: 600;">$errorMsg</div>"""
            } else ""

            val apkSizeMb = "%.1f".format(apkFile.length() / (1024.0 * 1024.0))

            val html = """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8"/>
                  <meta name="viewport" content="width=device-width,initial-scale=1"/>
                  <title>PulseShare Web & APK Portal</title>
                  <style>
                    * { box-sizing: border-box; margin: 0; padding: 0; }
                    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: radial-gradient(circle at top, #072b49 0%, #141036 35%, #050811 80%); color: #f8fafc; padding: 16px; line-height: 1.5; min-height: 100vh; display: flex; align-items: center; justify-content: center; }
                    .card { background: rgba(16, 23, 38, 0.88); backdrop-filter: blur(18px); border: 1px solid rgba(255, 255, 255, 0.16); border-radius: 24px; padding: 28px 22px; max-width: 460px; width: 100%; box-shadow: 0 20px 50px rgba(0,0,0,0.65); text-align: center; }
                    .apk-hero { background: linear-gradient(135deg, rgba(2, 132, 199, 0.28), rgba(0, 242, 254, 0.14)); border: 1.5px solid rgba(0, 242, 254, 0.5); border-radius: 18px; padding: 18px 16px; margin-bottom: 22px; text-align: center; }
                    .apk-hero-title { font-size: 12px; font-weight: 800; color: #38bdf8; text-transform: uppercase; letter-spacing: 1.2px; margin-bottom: 4px; }
                    .apk-hero-sub { font-size: 13px; color: #94a3b8; margin-bottom: 12px; }
                    .btn-download-apk { display: inline-flex; align-items: center; justify-content: center; gap: 8px; width: 100%; background: linear-gradient(135deg, #0284c7, #00f2fe); color: #050d1a; font-weight: 800; padding: 14px; border-radius: 12px; text-decoration: none; font-size: 15px; box-shadow: 0 4px 18px rgba(0,242,254,0.3); transition: transform 0.15s; }
                    .btn-download-apk:active { transform: scale(0.98); }
                    .nav-toggle { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; background: #070d19; padding: 5px; border-radius: 14px; border: 1px solid #1e293b; margin-bottom: 18px; }
                    .toggle-btn { background: transparent; border: none; color: #94a3b8; padding: 10px 6px; border-radius: 10px; font-size: 12px; font-weight: 700; cursor: pointer; text-align: center; transition: all 0.2s; }
                    .toggle-btn.active { background: #0284c7; color: #ffffff; box-shadow: 0 2px 8px rgba(2,132,199,0.4); }
                    .tab-panel { display: none; flex-direction: column; }
                    .tab-panel.active { display: flex; }
                    .pin-input { width: 100%; background: #060a14; border: 2px solid #1e293b; border-radius: 12px; padding: 14px; color: #00f2fe; font-size: 28px; font-weight: 800; text-align: center; letter-spacing: 8px; margin-bottom: 16px; outline: none; font-family: monospace; transition: border-color 0.2s; }
                    .pin-input:focus { border-color: #00f2fe; box-shadow: 0 0 12px rgba(0,242,254,0.25); }
                    .btn { width: 100%; background: #0284c7; color: white; font-weight: 700; padding: 14px; border-radius: 12px; border: none; cursor: pointer; font-size: 15px; transition: background 0.2s; }
                    .btn:hover { background: #0369a1; }
                    .code-display { font-family: monospace; font-size: 32px; font-weight: 900; letter-spacing: 8px; color: #00f2fe; background: #060a14; padding: 14px; border-radius: 14px; text-align: center; border: 1.5px solid rgba(0,242,254,0.4); margin: 12px 0; }
                    .status-msg { font-size: 13px; margin-top: 10px; color: #38bdf8; font-weight: 600; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <div style="font-size: 20px; font-weight: 800; color: #f8fafc; margin-bottom: 6px;">Connect PC to Phone</div>
                    <p style="color: #94a3b8; font-size: 13px; margin-bottom: 14px;">Enter the 6-digit Key shown on your phone to send a Friend Request:</p>

                    $errorHtml

                    <!-- Web -> Phone Friend Request Flow -->
                    <div style="margin-bottom: 18px;">
                      <input type="text" id="phoneKeyInput" maxlength="6" pattern="[0-9]{6}" inputmode="numeric" placeholder="••••••" class="pin-input" style="margin-bottom: 12px;" />
                      <button type="button" class="btn" style="font-size:15px;" onclick="sendPhoneFriendRequest()">🤝 Send Friend Request &amp; Connect</button>
                      <div id="phonePairStatus" class="status-msg" style="min-height: 18px;"></div>
                      <div id="incomingPhoneReqBox" style="display:none; margin-top:10px; background:rgba(16,185,129,0.14); border:1.5px solid #10b981; border-radius:12px; padding:12px; text-align:center;">
                        <div id="incomingPhoneReqText" style="font-size:13px; font-weight:700; color:#34d399; margin-bottom:8px;">📲 Connection Request from Phone</div>
                        <button type="button" class="btn" style="background:#059669; padding:10px; font-size:13px;" onclick="acceptPhoneRequest()">✓ Accept &amp; Connect</button>
                      </div>
                    </div>

                    <!-- PC-to-PC Direct 6-Digit Code Section RIGHT ON MAIN PORTAL -->
                    <div style="background: #081223; border: 1.5px solid rgba(16, 185, 129, 0.4); border-radius: 16px; padding: 16px; margin-bottom: 18px; text-align: left;">
                      <div style="font-size: 14px; font-weight: 800; color: #10b981; margin-bottom: 4px; text-align: center;">🌐 PC ⇆ PC Direct Communication</div>
                      <div id="lockPcNameGate" style="margin-top: 8px;">
                        <p style="font-size: 12px; color: #94a3b8; text-align: center; margin-bottom: 10px;">Set your Display Name first so other PCs &amp; Radar see your name instead of just a code:</p>
                        <div style="display: flex; gap: 6px;">
                          <input type="text" id="lockPcNameInput" maxlength="28" placeholder="Enter your Display Name (e.g. Alex PC)" style="flex:1; background:#060a14; border:1px solid #334155; border-radius:10px; padding:9px 10px; color:#fff; font-size:13px;"/>
                          <button type="button" class="btn" style="width:auto; padding:9px 14px; font-size:13px; background:#0284c7;" onclick="saveLockPcName()">Continue</button>
                        </div>
                      </div>
                      <div id="lockPcMain" style="display:none;">
                        <p style="font-size: 12px; color: #94a3b8; text-align: center; margin-bottom: 10px;">Signed in as <strong id="lockPcNameBadge" style="color:#38bdf8;">PC</strong> (<a href="javascript:void(0)" onclick="editLockPcName()" style="color:#10b981;font-size:11px;">Change</a>). Click an online PC or enter a 6-digit code:</p>
                        <div style="background: #060a14; border: 1px solid #1e293b; border-radius: 12px; padding: 10px; text-align: center; margin-bottom: 10px;">
                          <div style="font-size: 10px; color: #94a3b8; text-transform: uppercase; letter-spacing: 1px;">Your Browser 6-Digit Code</div>
                          <div id="lockMyPcCode" style="font-family: monospace; font-size: 26px; font-weight: 900; letter-spacing: 5px; color: #38bdf8;">------</div>
                        </div>
                        <div style="font-size: 11px; color: #94a3b8; margin-bottom: 6px; font-weight: 700;">Online PCs (Click to connect):</div>
                        <div id="lockLivePcList" style="display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 10px;">
                          <span style="font-size: 12px; color: #64748b;">Waiting for another PC / browser...</span>
                        </div>
                        <div style="display: flex; gap: 6px;">
                          <input type="text" id="lockTargetPcInput" maxlength="6" placeholder="Or enter 6-digit code" style="flex:1; background:#060a14; border:1px solid #334155; border-radius:10px; padding:9px 10px; color:#fff; font-family:monospace; font-size:14px;"/>
                          <button type="button" class="btn" style="width:auto; padding:9px 14px; font-size:13px; background:#059669;" onclick="pairLockPc()">Pair</button>
                        </div>
                        <div id="lockPcChatBox" style="display:none; margin-top: 12px; border-top: 1px solid #1e293b; padding-top: 10px;">
                          <div id="lockPcPartnerLbl" style="font-size: 12px; font-weight: 700; color: #10b981; margin-bottom: 6px;">🟢 Paired</div>
                          <div id="lockPcMsgs" style="height: 160px; overflow-y: auto; background: #060a14; border: 1px solid #1e293b; border-radius: 10px; padding: 8px; margin-bottom: 8px; font-size: 13px; display: flex; flex-direction: column; gap: 6px;"></div>
                          <div style="display: flex; gap: 6px; margin-bottom: 8px;">
                            <input type="text" id="lockPcMsgInp" placeholder="Message paired PC..." style="flex:1; background:#060a14; border:1px solid #334155; border-radius:10px; padding:8px 10px; color:#fff; font-size:13px;"/>
                            <button type="button" class="btn" style="width:auto; padding:8px 14px; font-size:13px;" onclick="sendLockPcMsg()">Send</button>
                          </div>
                          <div id="lockPcUploadProgressWrap" style="display:none; background:#060a14; border:1px solid #1e293b; border-radius:10px; padding:8px 10px; margin-bottom:8px;">
                            <div id="lockPcUploadProgressText" style="font-size:12px; font-weight:700; color:#38bdf8; margin-bottom:5px;">Preparing upload... 0%</div>
                            <div style="background:#1e293b; border-radius:999px; height:8px; width:100%; overflow:hidden;">
                              <div id="lockPcUploadProgressBar" style="background:linear-gradient(90deg,#0284c7,#10b981); width:0%; height:100%; transition:width 0.12s;"></div>
                            </div>
                          </div>
                          <label style="display:block; text-align:center; background:#0b172a; border:1px dashed #38bdf8; border-radius:10px; padding:8px; font-size:12px; color:#38bdf8; font-weight:700; cursor:pointer;">
                            📎 Send File to Paired PC
                            <input type="file" multiple style="display:none" onchange="uploadLockPcFiles(this)"/>
                          </label>
                        </div>
                      </div>
                    </div>

                    <!-- PROMINENT APK DOWNLOAD BUTTON DIRECTLY UNDERNEATH -->
                    <div class="apk-hero" style="margin-bottom: 0;">
                      <div class="apk-hero-title">Android App Download</div>
                      <div class="apk-hero-sub">Need PulseShare on your Android phone?</div>
                      <a href="/pulseshare.apk" class="btn-download-apk" download>
                        <span>📥</span> Download PulseShare APK ($apkSizeMb MB)
                      </a>
                    </div>
                  </div>

                  <script>
                    // Unique 6-digit code per browser tab/session + cookie isolation
                    let myPcCode = sessionStorage.getItem('pulse_pc_code');
                    if (!myPcCode) {
                      myPcCode = Math.floor(100000 + Math.random() * 900000).toString();
                      sessionStorage.setItem('pulse_pc_code', myPcCode);
                    }
                    document.cookie = 'pulse_web_id=' + encodeURIComponent(myPcCode) + '; path=/; max-age=86400';
                    let myPcName = (sessionStorage.getItem('pulse_pc_name') || localStorage.getItem('pulse_pc_name') || '').trim();
                    const codeEl = document.getElementById('lockMyPcCode');
                    if (codeEl) codeEl.innerText = myPcCode;
                    let lockPairId = '';

                    function syncLockPcNameUi() {
                      const gate = document.getElementById('lockPcNameGate');
                      const main = document.getElementById('lockPcMain');
                      const badge = document.getElementById('lockPcNameBadge');
                      if (myPcName) {
                        if (gate) gate.style.display = 'none';
                        if (main) main.style.display = 'block';
                        if (badge) badge.innerText = myPcName;
                        registerLockPc();
                      } else {
                        if (gate) gate.style.display = 'block';
                        if (main) main.style.display = 'none';
                      }
                    }

                    function saveLockPcName() {
                      const inp = document.getElementById('lockPcNameInput');
                      const val = (inp ? inp.value : '').trim();
                      if (!val) { alert('Please enter a display name first.'); return; }
                      myPcName = val.slice(0, 28);
                      sessionStorage.setItem('pulse_pc_name', myPcName);
                      localStorage.setItem('pulse_pc_name', myPcName);
                      syncLockPcNameUi();
                      pollLockAll();
                    }

                    function editLockPcName() {
                      const inp = document.getElementById('lockPcNameInput');
                      if (inp) inp.value = myPcName;
                      myPcName = '';
                      sessionStorage.removeItem('pulse_pc_name');
                      syncLockPcNameUi();
                    }

                    function registerLockPc() {
                      if (!myPcName) return;
                      const f = new FormData();
                      f.append('code', myPcCode);
                      f.append('name', myPcName);
                      fetch('/api/v1/pc_pair/register', { method: 'POST', body: f }).catch(() => {});
                    }

                    function sendPhoneFriendRequest() {
                      const key = (document.getElementById('phoneKeyInput').value || '').trim();
                      const st = document.getElementById('phonePairStatus');
                      if (key.length !== 6) { st.style.color = '#ff2a6d'; st.innerText = 'Please enter the 6-digit key.'; return; }
                      st.style.color = '#38bdf8';
                      st.innerText = 'Sending Friend Request to phone...';
                      const f = new FormData();
                      f.append('code', key);
                      f.append('browserCode', myPcCode);
                      if (myPcName) f.append('displayName', myPcName);
                      fetch('/api/v1/pair', { method: 'POST', body: f })
                        .then(r => r.json())
                        .then(d => {
                          if (d.success) {
                            st.style.color = '#f59e0b';
                            st.innerText = '⏳ Friend Request sent! Tap Accept on your mobile phone...';
                          } else {
                            st.style.color = '#ff2a6d';
                            st.innerText = d.message || d.error || 'Invalid 6-digit key.';
                          }
                        }).catch(() => { st.style.color = '#ff2a6d'; st.innerText = 'Connection error.'; });
                    }

                    function quickLockPair(c) {
                      document.getElementById('lockTargetPcInput').value = c;
                      pairLockPc();
                    }

                    function pairLockPc() {
                      if (!myPcName) { alert('Please set your Display Name first.'); return; }
                      const target = (document.getElementById('lockTargetPcInput').value || '').trim();
                      if (target.length !== 6) { alert('Enter a valid 6-digit PC code.'); return; }
                      const f = new FormData();
                      f.append('myCode', myPcCode);
                      f.append('myName', myPcName);
                      f.append('targetCode', target);
                      fetch('/api/v1/pc_pair/connect', { method: 'POST', body: f })
                        .then(r => r.json())
                        .then(d => { if (!d.success) alert(d.error || 'Pairing failed.'); else pollLockAll(); });
                    }

                    function sendLockPcMsg() {
                      if (!lockPairId) return;
                      const inp = document.getElementById('lockPcMsgInp');
                      const txt = (inp.value || '').trim();
                      if (!txt) return;
                      inp.value = '';
                      const f = new FormData();
                      f.append('pairId', lockPairId);
                      f.append('senderCode', myPcCode);
                      f.append('senderName', myPcName || myPcCode);
                      f.append('text', txt);
                      fetch('/api/v1/pc_pair/send', { method: 'POST', body: f }).then(() => fetchLockPcMsgs());
                    }

                    function uploadLockPcFiles(inp) {
                      if (!lockPairId || !inp.files || !inp.files.length) return;
                      const wrap = document.getElementById('lockPcUploadProgressWrap');
                      const txt = document.getElementById('lockPcUploadProgressText');
                      const bar = document.getElementById('lockPcUploadProgressBar');
                      const labelName = inp.files.length === 1 ? inp.files[0].name : (inp.files.length + ' files');
                      if (wrap) wrap.style.display = 'block';
                      if (txt) { txt.style.color = '#38bdf8'; txt.innerText = 'Uploading ' + labelName + '... 0%'; }
                      if (bar) bar.style.width = '0%';

                      const fd = new FormData();
                      fd.append('pairId', lockPairId);
                      fd.append('senderCode', myPcCode);
                      fd.append('senderName', myPcName || myPcCode);
                      for (let i = 0; i < inp.files.length; i++) fd.append('file_' + i, inp.files[i]);

                      const url = '/api/v1/pc_pair/upload?pairId=' + encodeURIComponent(lockPairId) +
                        '&senderCode=' + encodeURIComponent(myPcCode) +
                        '&senderName=' + encodeURIComponent(myPcName || myPcCode);
                      const xhr = new XMLHttpRequest();
                      xhr.open('POST', url, true);
                      xhr.upload.onprogress = function(e) {
                        if (e.lengthComputable) {
                          const pct = Math.min(99, Math.round((e.loaded / e.total) * 100));
                          if (txt) txt.innerText = 'Uploading ' + labelName + '... ' + pct + '%';
                          if (bar) bar.style.width = pct + '%';
                        }
                      };
                      xhr.onload = function() {
                        inp.value = '';
                        if (xhr.status >= 200 && xhr.status < 300) {
                          if (txt) { txt.style.color = '#10b981'; txt.innerText = '✓ 100% Sent ' + labelName + '!'; }
                          if (bar) bar.style.width = '100%';
                          fetchLockPcMsgs();
                          setTimeout(() => { if (wrap) wrap.style.display = 'none'; }, 1800);
                        } else {
                          if (txt) { txt.style.color = '#ef4444'; txt.innerText = 'Upload failed (' + xhr.status + ')'; }
                        }
                      };
                      xhr.onerror = function() {
                        inp.value = '';
                        if (txt) { txt.style.color = '#ef4444'; txt.innerText = 'Network error during upload.'; }
                      };
                      xhr.send(fd);
                    }

                    function escLockHtml(s) {
                      return (s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
                    }

                    function fetchLockPcMsgs() {
                      if (!lockPairId) return;
                      fetch('/api/v1/pc_pair/messages?pairId=' + encodeURIComponent(lockPairId))
                        .then(r => r.json())
                        .then(msgs => {
                          const box = document.getElementById('lockPcMsgs');
                          if (!box) return;
                          box.innerHTML = msgs.map(m => {
                            const me = m.senderCode === myPcCode;
                            const bg = me ? '#0284c7' : '#1e293b';
                            const align = me ? 'flex-end' : 'flex-start';
                            const who = escLockHtml(m.senderName || m.senderCode || 'PC');
                            const content = m.isFile
                              ? ('📎 ' + escLockHtml(m.fileName) + ' <a href="' + m.downloadUrl + '" download style="color:#a7f3d0;font-weight:700;">Download</a>')
                              : escLockHtml(m.text);
                            return '<div style="align-self:' + align + ';background:' + bg + ';padding:6px 10px;border-radius:10px;max-width:85%;"><div style="font-size:10px;opacity:0.8;margin-bottom:2px;">' + who + '</div>' + content + '</div>';
                          }).join('') || '<div style="color:#64748b;text-align:center;">Connected! Say hello or send a file.</div>';
                          box.scrollTop = box.scrollHeight;
                        }).catch(() => {});
                    }

                    function acceptPhoneRequest() {
                      const f = new FormData();
                      f.append('browserCode', myPcCode);
                      fetch('/api/v1/accept_phone_request', { method: 'POST', body: f })
                        .then(r => r.json())
                        .then(d => {
                          if (d.success) {
                            window.location.href = '/?tab=web_chat&browserCode=' + encodeURIComponent(myPcCode || '');
                          }
                        }).catch(() => {});
                    }

                    function pollLockAll() {
                      fetch('/api/v1/check_pair_status?browserCode=' + encodeURIComponent(myPcCode))
                        .then(r => r.json())
                        .then(d => {
                          const reqBox = document.getElementById('incomingPhoneReqBox');
                          const reqTxt = document.getElementById('incomingPhoneReqText');
                          if (d.phoneRequested && reqBox) {
                            reqBox.style.display = 'block';
                            if (reqTxt) reqTxt.innerText = '📲 ' + (d.phoneName || 'PulseShare Phone') + ' wants to connect with you!';
                          } else if (reqBox) {
                            reqBox.style.display = 'none';
                          }
                          if (d.status === 'approved' || d.isAuthed) {
                            const st = document.getElementById('phonePairStatus');
                            if (st) { st.style.color = '#10b981'; st.innerText = '🟢 Friend Request Accepted! Opening Portal...'; }
                            setTimeout(() => { window.location.href = '/?tab=web_chat&browserCode=' + encodeURIComponent(myPcCode || ''); }, 500);
                          }
                        }).catch(() => {});
                      if (!myPcName) return;
                      fetch('/api/v1/pc_pair/peers?myCode=' + encodeURIComponent(myPcCode))
                        .then(r => r.json())
                        .then(peers => {
                          const list = document.getElementById('lockLivePcList');
                          if (!list) return;
                          list.innerHTML = (peers && peers.length)
                            ? peers.map(p => {
                                const c = typeof p === 'string' ? p : p.code;
                                const n = typeof p === 'string' ? p : (p.name || p.code);
                                return '<button type="button" onclick="quickLockPair(\'' + c + '\')" style="background:#060a14;border:1px solid #38bdf8;color:#38bdf8;padding:6px 10px;border-radius:10px;font-size:12px;font-weight:800;cursor:pointer;">🖥️ ' + escLockHtml(n) + ' (' + c + ')</button>';
                              }).join('')
                            : '<span style="font-size:12px;color:#64748b;">Waiting for another PC / browser...</span>';
                        }).catch(() => {});
                      fetch('/api/v1/pc_pair/status?code=' + encodeURIComponent(myPcCode))
                        .then(r => r.json())
                        .then(d => {
                          const box = document.getElementById('lockPcChatBox');
                          if (d.paired && d.pairId) {
                            lockPairId = d.pairId;
                            const partnerLabel = d.partnerName ? (d.partnerName + ' (' + d.partnerCode + ')') : d.partnerCode;
                            document.getElementById('lockPcPartnerLbl').innerText = '🟢 Paired with: ' + partnerLabel;
                            if (box) box.style.display = 'block';
                            fetchLockPcMsgs();
                          } else {
                            lockPairId = '';
                            if (box) box.style.display = 'none';
                          }
                        }).catch(() => {});
                    }

                    syncLockPcNameUi();
                    pollLockAll();
                    setInterval(pollLockAll, 1800);
                  </script>
                </body>
                </html>
            """.trimIndent()
            return newFixedLengthResponse(Response.Status.OK, "text/html", html)
        }

        private fun getUploadDir(): File {
            val appExt = runCatching { context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) }.getOrNull()
            val primary = if (appExt != null) File(appExt, "PC_Uploads") else File(context.filesDir, "PC_Uploads")
            if (!primary.exists()) {
                primary.mkdirs()
            }
            if (primary.exists() && primary.canWrite()) {
                return primary
            }
            val fallback = File(context.filesDir, "PC_Uploads")
            if (!fallback.exists()) fallback.mkdirs()
            return fallback
        }

        private fun getWebRoomDir(): File {
            val appExt = runCatching { context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) }.getOrNull()
            val primary = if (appExt != null) File(appExt, "Web_Room") else File(context.filesDir, "Web_Room")
            if (!primary.exists()) {
                primary.mkdirs()
            }
            if (primary.exists() && primary.canWrite()) {
                return primary
            }
            val fallback = File(context.filesDir, "Web_Room")
            if (!fallback.exists()) fallback.mkdirs()
            return fallback
        }

        private fun effectiveClientKey(session: IHTTPSession, remoteIp: String, explicitBrowserCode: String = ""): String {
            val code = explicitBrowserCode.ifBlank {
                session.parameters["browserCode"]?.firstOrNull()?.trim()
                    ?: session.cookies.read("pulse_web_id")?.trim()
                    ?: ""
            }
            return if (code.isNotBlank()) "${remoteIp}_$code" else remoteIp
        }

        override fun serve(session: IHTTPSession): Response {
            val rawRemoteIp = session.remoteIpAddress ?: "unknown"
            val remoteIp = effectiveClientKey(session, rawRemoteIp)
            val currentPin = _state.value.securityPin
            val cookiePin = session.cookies.read("pulse_pin")
            val queryPin = session.parameters["pin"]?.firstOrNull()
            val isAuthed = currentPin.isBlank() || authenticatedIps.contains(remoteIp) ||
                cookiePin == currentPin || queryPin == currentPin

            if (session.uri == "/verify_pin" && session.method == Method.POST) {
                return runCatching {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val submittedPin = (session.parameters["pin"]?.firstOrNull() ?: files["pin"])?.trim().orEmpty()
                    if (submittedPin == currentPin && currentPin.isNotBlank()) {
                        authenticatedIps.add(remoteIp)
                        kotlinx.coroutines.runBlocking {
                            webPortalListener?.onWebPinUnlocked(remoteIp)
                        }
                        _state.value = _state.value.copy(
                            recentClients = (_state.value.recentClients + "Web PC unlocked via PIN ($remoteIp)").distinct().takeLast(8)
                        )
                        newFixedLengthResponse(Response.Status.REDIRECT, "text/html", "").apply {
                            addHeader("Location", "/?tab=web_chat")
                            addHeader("Set-Cookie", "pulse_pin=$currentPin; Path=/; Max-Age=86400")
                        }
                    } else {
                        serveLockScreen(remoteIp, "Incorrect 6-digit PIN. Please check the code shown on your phone.")
                    }
                }.getOrElse {
                    serveLockScreen(remoteIp, "Verification error: ${it.message}")
                }
            }

            // Captive portal detection URLs -> redirect to root portal so guests automatically see the download page
            val captiveUris = setOf(
                "/generate_204", "/gen_204", "/hotspot-detect.html", "/ncsi.txt",
                "/connecttest.txt", "/canonical.html", "/success.txt"
            )
            if (session.uri in captiveUris) {
                return newFixedLengthResponse(Response.Status.REDIRECT, "text/html", "").apply {
                    addHeader("Location", "/")
                }
            }

            // Always allow APK download & metadata so guests can install the Android app with 1-click
            if (session.uri == "/pulseshare.apk") {
                return serveFileWithRange(session, remoteIp, apkFile, "pulseshare.apk", "application/vnd.android.package-archive", countApkStats = true)
            }
            if (session.uri == "/metadata.json") {
                val json = JSONObject().apply {
                    put("appName", "PulseShare")
                    put("sizeBytes", apkFile.length())
                    put("sha256", apkSha256)
                    put("signingCertSha256", certSha256)
                }.toString()
                return newFixedLengthResponse(Response.Status.OK, "application/json", json)
            }

            // If PIN is enabled and client is not yet authenticated, show the landing & pairing portal with APK download
            if (!isAuthed && currentPin.isNotBlank() && session.uri in setOf("/", "")) {
                return serveLockScreen(remoteIp, null)
            }

            // Guard sensitive PC upload & private storage behind PIN
            if (!isAuthed && session.uri == "/upload") {
                return serveLockScreen(remoteIp, "Please enter the 6-digit PC Web Security PIN to upload files directly to phone storage.")
            }

            // 1. Handle PC/Browser File Upload to Phone Storage
            if (session.uri == "/upload" && session.method == Method.POST) {
                return runCatching {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val postParams = session.parameters
                    var count = 0
                    val uploadDir = getUploadDir()

                    for ((paramName, tempFilePath) in files) {
                        val originalName = postParams[paramName]?.firstOrNull() ?: File(tempFilePath).name
                        val safeName = originalName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { "pc_file_${System.currentTimeMillis()}" }
                        val destFile = File(uploadDir, safeName)
                        destFile.parentFile?.mkdirs()
                        val temp = File(tempFilePath)
                        if (temp.exists()) {
                            temp.copyTo(destFile, overwrite = true)
                            temp.delete()
                            count++
                            kotlinx.coroutines.runBlocking {
                                webPortalListener?.onWebFileUpload(destFile, safeName, "application/octet-stream", remoteIp)
                            }
                        }
                    }
                    _state.value = _state.value.copy(
                        recentClients = (_state.value.recentClients + "$remoteIp uploaded $count file(s)").distinct().takeLast(8)
                    )
                    newFixedLengthResponse(Response.Status.REDIRECT, "text/html", "")
                        .apply { addHeader("Location", "/?tab=web_chat&status=uploaded") }
                }.getOrElse { err ->
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Upload failed: ${err.message}")
                }
            }

            // 2. Handle PC-to-PC Web Room Upload
            if (session.uri == "/web_room/upload" && session.method == Method.POST) {
                return runCatching {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val postParams = session.parameters
                    val webRoomDir = getWebRoomDir()

                    for ((paramName, tempFilePath) in files) {
                        val originalName = postParams[paramName]?.firstOrNull() ?: File(tempFilePath).name
                        val safeName = originalName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { "web_room_${System.currentTimeMillis()}" }
                        val destFile = File(webRoomDir, safeName)
                        destFile.parentFile?.mkdirs()
                        val temp = File(tempFilePath)
                        if (temp.exists()) {
                            temp.copyTo(destFile, overwrite = true)
                            temp.delete()
                            val token = UUID.randomUUID().toString().take(8)
                            sharedWebRoomFiles[token] = Triple(destFile, safeName, destFile.length())
                            webRoomMessages.add(JSONObject().apply {
                                put("sender", "PC ($remoteIp)")
                                put("text", "Shared file: $safeName")
                                put("hasFile", true)
                                put("fileName", safeName)
                                put("fileSizeMb", "%.1f".format(destFile.length() / (1024.0 * 1024.0)))
                                put("downloadUrl", "/web_room/download/$token/$safeName")
                                put("timestamp", System.currentTimeMillis())
                            })
                            if (webRoomMessages.size > 50) webRoomMessages.removeAt(0)
                        }
                    }
                    pushSseEvent("room", """{"uploaded":true}""")
                    newFixedLengthResponse(Response.Status.REDIRECT, "text/html", "")
                        .apply { addHeader("Location", "/?tab=pc_pc&status=room_uploaded") }
                }.getOrElse { err ->
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Room upload failed: ${err.message}")
                }
            }

            // 3. Handle 6-Digit Device Pairing API (supports both /api/v1/pair and /api/v1/pair_code)
            if ((session.uri == "/api/v1/pair" || session.uri == "/api/v1/pair_code") && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    fun readParam(key: String): String {
                        val direct = session.parameters[key]?.firstOrNull()?.trim()
                        if (!direct.isNullOrBlank()) return direct
                        val bodyVal = postData[key]?.trim().orEmpty()
                        if (bodyVal.isNotBlank()) {
                            val maybeFile = File(bodyVal)
                            if (maybeFile.exists() && maybeFile.isFile && maybeFile.length() < 256L) {
                                return runCatching { maybeFile.readText().trim() }.getOrDefault(bodyVal)
                            }
                            return bodyVal
                        }
                        return ""
                    }
                    val code = readParam("code")
                    val browserCode = readParam("browserCode")
                    val displayName = readParam("displayName")
                    val pairClientKey = effectiveClientKey(session, rawRemoteIp, browserCode)

                    if (code.isNotBlank()) {
                        linkedWebSessions[pairClientKey] = browserCode.ifBlank { "WEB-$code" }
                        recordWebRadarClient(
                            clientId = "web_${pairClientKey.replace('.', '_').replace(':', '_')}",
                            displayName = displayName.ifBlank { "Web Browser ($rawRemoteIp)" },
                            ip = pairClientKey,
                            pcCode = browserCode.ifBlank { null }
                        )
                        val (ok, message) = kotlinx.coroutines.runBlocking {
                            webPortalListener?.onWebPairingRequest(pairClientKey, browserCode, code)
                                ?: Pair(true, "Linked with phone")
                        }
                        if (ok && webPortalListener == null) {
                            authenticatedIps.add(pairClientKey)
                        }
                        if (ok) {
                            _state.value = _state.value.copy(
                                recentClients = (_state.value.recentClients + "Web Request ($rawRemoteIp)").distinct().takeLast(8)
                            )
                        }
                        val resJson = JSONObject().apply {
                            put("success", ok)
                            put("status", if (ok) "pending" else "failed")
                            put("message", message)
                            put("deviceName", "PulseShare Phone")
                            put("ip", rawRemoteIp)
                        }.toString()
                        newFixedLengthResponse(Response.Status.OK, "application/json", resJson).apply {
                            if (browserCode.isNotBlank()) {
                                addHeader("Set-Cookie", "pulse_web_id=$browserCode; Path=/; Max-Age=86400")
                            }
                        }
                    } else {
                        newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Missing code"}""")
                    }
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false,"error":"${it.message}"}""")
                }
            }

            if (session.uri == "/api/v1/events" && session.method == Method.GET) {
                val pis = java.io.PipedInputStream(16 * 1024)
                val pos = java.io.PipedOutputStream(pis)
                sseStreams.add(pos)
                runCatching {
                    pos.write("event: connected\ndata: {\"ok\":true}\n\n".toByteArray(Charsets.UTF_8))
                    pos.flush()
                }
                return newChunkedResponse(Response.Status.OK, "text/event-stream", pis).apply {
                    addHeader("Cache-Control", "no-cache")
                    addHeader("Connection", "keep-alive")
                    addHeader("X-Accel-Buffering", "no")
                }
            }

            if (session.uri == "/api/v1/accept_phone_request" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val bCode = (session.parameters["browserCode"]?.firstOrNull() ?: postData["browserCode"])?.trim().orEmpty()
                    val key = effectiveClientKey(session, rawRemoteIp, bCode)
                    pendingPhoneRequests.remove(key)
                    authenticatedIps.add(key)
                    kotlinx.coroutines.runBlocking {
                        webPortalListener?.onWebPinUnlocked(key)
                    }
                    pushSseEvent("pair", """{"status":"approved"}""")
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true}""").apply {
                        if (bCode.isNotBlank()) addHeader("Set-Cookie", "pulse_web_id=$bCode; Path=/; Max-Age=86400")
                    }
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false}""")
                }
            }

            // 3b. Check Web Pair Status API
            if (session.uri == "/api/v1/check_pair_status" && session.method == Method.GET) {
                pruneAndEmitWebRadarClients()
                val status = kotlinx.coroutines.runBlocking {
                    webPortalListener?.checkWebPairStatus(remoteIp) ?: if (authenticatedIps.contains(remoteIp)) "approved" else "none"
                }
                val isAuthedNow = authenticatedIps.contains(remoteIp) || status == "approved"
                if (isAuthedNow) authenticatedIps.add(remoteIp)
                val phoneReqName = pendingPhoneRequests[remoteIp]
                val resJson = JSONObject().apply {
                    put("status", status)
                    put("isAuthed", isAuthedNow)
                    put("phoneRequested", phoneReqName != null)
                    put("phoneName", phoneReqName ?: "")
                }.toString()
                return newFixedLengthResponse(Response.Status.OK, "application/json", resJson)
            }

            // 3c. Send Web Chat Message to Phone
            if (session.uri == "/api/v1/web_chat/send" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val text = (session.parameters["text"]?.firstOrNull() ?: postData["text"])?.trim().orEmpty()
                    val sender = (session.parameters["sender"]?.firstOrNull() ?: postData["sender"])?.trim().orEmpty()
                    if (text.isNotBlank()) {
                        kotlinx.coroutines.runBlocking {
                            webPortalListener?.onWebChatMessage(remoteIp, sender.ifBlank { "Web Client" }, text)
                        }
                        newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true}""")
                    } else {
                        newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Empty message"}""")
                    }
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false,"error":"${it.message}"}""")
                }
            }

            // 3d. Retrieve Web Chat Messages with Phone
            if (session.uri == "/api/v1/web_chat/messages" && session.method == Method.GET) {
                val msgs = kotlinx.coroutines.runBlocking {
                    webPortalListener?.getWebChatMessages(remoteIp) ?: emptyList()
                }
                val arr = org.json.JSONArray()
                msgs.forEach { arr.put(it) }
                return newFixedLengthResponse(Response.Status.OK, "application/json", arr.toString())
            }

            // 3e. Send PC-to-PC Web Room Message
            if (session.uri == "/api/v1/web_room/send" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val text = (session.parameters["text"]?.firstOrNull() ?: postData["text"])?.trim().orEmpty()
                    val sender = (session.parameters["sender"]?.firstOrNull() ?: postData["sender"])?.trim().orEmpty()
                    if (text.isNotBlank()) {
                        val obj = JSONObject().apply {
                            put("sender", sender.ifBlank { "PC ($remoteIp)" })
                            put("text", text)
                            put("timestamp", System.currentTimeMillis())
                        }
                        webRoomMessages.add(obj)
                        if (webRoomMessages.size > 50) webRoomMessages.removeAt(0)
                        pushSseEvent("room", """{"message":true}""")
                        newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true}""")
                    } else {
                        newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Empty message"}""")
                    }
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false,"error":"${it.message}"}""")
                }
            }

            // 3f. Retrieve PC-to-PC Web Room Messages
            if (session.uri == "/api/v1/web_room/messages" && session.method == Method.GET) {
                val arr = org.json.JSONArray()
                webRoomMessages.takeLast(30).forEach { arr.put(it) }
                return newFixedLengthResponse(Response.Status.OK, "application/json", arr.toString())
            }

            // 3g. PC-to-PC Dual Pairing Code Endpoints
            if (session.uri == "/api/v1/pc_pair/register" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val code = (session.parameters["code"]?.firstOrNull() ?: postData["code"])?.trim().orEmpty()
                    val name = (session.parameters["name"]?.firstOrNull() ?: postData["name"])?.trim().orEmpty().take(28)
                    if (code.length == 6 && code.all { it.isDigit() }) {
                        pcRegisteredCodes[code] = remoteIp
                        pcRegisteredLastSeen[code] = System.currentTimeMillis()
                        if (name.isNotBlank()) pcRegisteredNames[code] = name
                        val effectiveName = pcRegisteredNames[code] ?: "PC ($code)"
                        recordWebRadarClient("pc_$code", effectiveName, remoteIp, code)
                        pushSseEvent("pair", JSONObject().put("registered", code).toString())
                        newFixedLengthResponse(Response.Status.OK, "application/json", JSONObject().apply {
                            put("success", true)
                            put("code", code)
                            put("name", effectiveName)
                        }.toString())
                    } else {
                        newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Invalid 6-digit code"}""")
                    }
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false}""")
                }
            }

            if (session.uri == "/api/v1/pc_pair/connect" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val myCode = (session.parameters["myCode"]?.firstOrNull() ?: postData["myCode"])?.trim().orEmpty()
                    val myName = (session.parameters["myName"]?.firstOrNull() ?: postData["myName"])?.trim().orEmpty().take(28)
                    val targetCode = (session.parameters["targetCode"]?.firstOrNull() ?: postData["targetCode"])?.trim().orEmpty()
                    if (myCode.length != 6 || targetCode.length != 6) {
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Both PC pairing codes must be 6 digits."}""")
                    }
                    if (myCode == targetCode) {
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Cannot pair a PC with its own code."}""")
                    }
                    if (!pcRegisteredCodes.containsKey(targetCode)) {
                        return newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json", """{"success":false,"error":"Target PC code $targetCode not found. Make sure the other PC has set its name and has the portal open."}""")
                    }
                    pcRegisteredCodes[myCode] = remoteIp
                    pcRegisteredLastSeen[myCode] = System.currentTimeMillis()
                    if (myName.isNotBlank()) pcRegisteredNames[myCode] = myName
                    recordWebRadarClient("pc_$myCode", pcRegisteredNames[myCode] ?: "PC ($myCode)", remoteIp, myCode)
                    pcPairLinks[myCode] = targetCode
                    pcPairLinks[targetCode] = myCode
                    val pairId = if (myCode < targetCode) "${myCode}_$targetCode" else "${targetCode}_$myCode"
                    pushSseEvent("pair", JSONObject().put("paired", pairId).toString())
                    newFixedLengthResponse(Response.Status.OK, "application/json", JSONObject().apply {
                        put("success", true)
                        put("pairId", pairId)
                        put("partnerCode", targetCode)
                        put("partnerName", pcRegisteredNames[targetCode] ?: targetCode)
                    }.toString())
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false,"error":"${it.message}"}""")
                }
            }

            if (session.uri == "/api/v1/pc_pair/status" && session.method == Method.GET) {
                val code = session.parameters["code"]?.firstOrNull()?.trim().orEmpty()
                if (code.isNotBlank()) {
                    pcRegisteredCodes[code] = remoteIp
                    pcRegisteredLastSeen[code] = System.currentTimeMillis()
                    recordWebRadarClient("pc_$code", pcRegisteredNames[code] ?: "PC ($code)", remoteIp, code)
                }
                val partner = pcPairLinks[code]
                val res = JSONObject().apply {
                    put("paired", partner != null)
                    put("partnerCode", partner ?: "")
                    put("partnerName", if (partner != null) (pcRegisteredNames[partner] ?: partner) else "")
                    put("pairId", if (partner != null) (if (code < partner) "${code}_$partner" else "${partner}_$code") else "")
                }
                return newFixedLengthResponse(Response.Status.OK, "application/json", res.toString())
            }

            if (session.uri == "/api/v1/pc_pair/disconnect" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val code = (session.parameters["code"]?.firstOrNull() ?: postData["code"])?.trim().orEmpty()
                    val partner = pcPairLinks.remove(code)
                    if (partner != null && pcPairLinks[partner] == code) {
                        pcPairLinks.remove(partner)
                    }
                    pushSseEvent("pair", JSONObject().put("disconnected", code).toString())
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true}""")
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true}""")
                }
            }

            if (session.uri == "/api/v1/pc_pair/send" && session.method == Method.POST) {
                return runCatching {
                    val postData = HashMap<String, String>()
                    session.parseBody(postData)
                    val pairId = (session.parameters["pairId"]?.firstOrNull() ?: postData["pairId"])?.trim().orEmpty()
                    val senderCode = (session.parameters["senderCode"]?.firstOrNull() ?: postData["senderCode"])?.trim().orEmpty()
                    val senderName = (session.parameters["senderName"]?.firstOrNull() ?: postData["senderName"] ?: pcRegisteredNames[senderCode])?.trim().orEmpty().ifBlank { senderCode }
                    val text = (session.parameters["text"]?.firstOrNull() ?: postData["text"])?.trim().orEmpty()
                    if (pairId.isNotBlank() && text.isNotBlank()) {
                        val list = pcPairMessages.computeIfAbsent(pairId) { java.util.concurrent.CopyOnWriteArrayList() }
                        list.add(JSONObject().apply {
                            put("senderCode", senderCode)
                            put("senderName", senderName)
                            put("text", text)
                            put("isFile", false)
                            put("timestamp", System.currentTimeMillis())
                        })
                        if (list.size > 60) list.removeAt(0)
                        pushSseEvent("pair", JSONObject().put("pairId", pairId).put("message", true).toString())
                        newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true}""")
                    } else {
                        newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false}""")
                    }
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false}""")
                }
            }

            if (session.uri == "/api/v1/pc_pair/messages" && session.method == Method.GET) {
                val pairId = session.parameters["pairId"]?.firstOrNull()?.trim().orEmpty()
                val list = pcPairMessages[pairId]
                val arr = org.json.JSONArray()
                list?.takeLast(50)?.forEach { arr.put(it) }
                return newFixedLengthResponse(Response.Status.OK, "application/json", arr.toString())
            }

            if (session.uri == "/api/v1/pc_pair/peers" && session.method == Method.GET) {
                pruneAndEmitWebRadarClients()
                val myCode = session.parameters["myCode"]?.firstOrNull()?.trim().orEmpty()
                val arr = org.json.JSONArray()
                pcRegisteredCodes.keys.filter { it != myCode }.sorted().forEach { code ->
                    arr.put(JSONObject().apply {
                        put("code", code)
                        put("name", pcRegisteredNames[code] ?: "PC ($code)")
                    })
                }
                return newFixedLengthResponse(Response.Status.OK, "application/json", arr.toString())
            }

            if (session.uri == "/api/v1/pc_pair/upload" && session.method == Method.POST) {
                return runCatching {
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val postParams = session.parameters
                    fun readUploadParam(key: String): String {
                        val direct = postParams[key]?.firstOrNull()?.trim()
                        if (!direct.isNullOrBlank()) return direct
                        val bodyVal = files[key]?.trim().orEmpty()
                        if (bodyVal.isNotBlank()) {
                            val maybeFile = File(bodyVal)
                            if (maybeFile.exists() && maybeFile.isFile && maybeFile.length() < 256L) {
                                return runCatching { maybeFile.readText().trim() }.getOrDefault(bodyVal)
                            }
                            return bodyVal
                        }
                        return ""
                    }
                    val pairId = readUploadParam("pairId")
                    val senderCode = readUploadParam("senderCode").ifBlank { "PC" }
                    val senderName = readUploadParam("senderName").ifBlank { pcRegisteredNames[senderCode] ?: senderCode }
                    if (pairId.isBlank()) {
                        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"success":false,"error":"Missing pairId"}""")
                    }
                    val webRoomDir = getWebRoomDir()
                    val list = pcPairMessages.computeIfAbsent(pairId) { java.util.concurrent.CopyOnWriteArrayList() }
                    var uploadedCount = 0
                    for ((paramName, tempFilePath) in files) {
                        if (paramName in setOf("pairId", "senderCode", "senderName")) continue
                        val originalName = postParams[paramName]?.firstOrNull() ?: File(tempFilePath).name
                        val safeName = originalName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { "pc_pair_${System.currentTimeMillis()}" }
                        val destFile = File(webRoomDir, "${System.currentTimeMillis()}_$safeName")
                        destFile.parentFile?.mkdirs()
                        val temp = File(tempFilePath)
                        if (temp.exists() && temp.isFile) {
                            temp.copyTo(destFile, overwrite = true)
                            temp.delete()
                            val token = UUID.randomUUID().toString().replace("-", "").take(10)
                            pcPairFiles[token] = Pair(destFile, safeName)
                            val sizeMb = "%.1f".format(destFile.length() / (1024.0 * 1024.0))
                            list.add(JSONObject().apply {
                                put("senderCode", senderCode)
                                put("senderName", senderName)
                                put("text", safeName)
                                put("isFile", true)
                                put("fileName", safeName)
                                put("fileSizeMb", sizeMb)
                                put("downloadUrl", "/api/v1/pc_pair/download/$token")
                                put("timestamp", System.currentTimeMillis())
                            })
                            if (list.size > 60) list.removeAt(0)
                            uploadedCount++
                        }
                    }
                    if (uploadedCount > 0) {
                        pushSseEvent("pair", JSONObject().put("pairId", pairId).put("uploaded", uploadedCount).toString())
                    }
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"success":true,"uploaded":$uploadedCount}""")
                }.getOrElse {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", """{"success":false,"error":"${it.message}"}""")
                }
            }

            if (session.uri.startsWith("/api/v1/pc_pair/download/")) {
                val token = session.uri.removePrefix("/api/v1/pc_pair/download/").substringBefore("/")
                val entry = pcPairFiles[token]
                    ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Paired PC file not found")
                return serveFileWithRange(session, remoteIp, entry.first, entry.second, "application/octet-stream", countApkStats = false)
            }

            // 4. Download from Web Room
            if (session.uri.startsWith("/web_room/download/")) {
                val token = session.uri.removePrefix("/web_room/download/").substringBefore("/")
                val entry = sharedWebRoomFiles[token]
                    ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Room file not found")
                return serveFileWithRange(session, remoteIp, entry.first, entry.second, "application/octet-stream", countApkStats = false)
            }

            // 4b. Download Chat File directly from phone storage
            if (session.uri.startsWith("/api/v1/chat_file/")) {
                val pathAfter = session.uri.removePrefix("/api/v1/chat_file/")
                val msgId = pathAfter.substringBefore("/")
                val fileTriple = kotlinx.coroutines.runBlocking {
                    webPortalListener?.getChatFile(msgId)
                }
                if (fileTriple != null && fileTriple.first.exists()) {
                    return serveFileWithRange(
                        session,
                        remoteIp,
                        fileTriple.first,
                        fileTriple.second,
                        fileTriple.third,
                        countApkStats = false
                    )
                }
                return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Chat file not found or expired")
            }

            // 5. Download Shared Files from Phone Chat
            if (session.uri.startsWith("/share/")) {
                val token = session.uri.removePrefix("/share/").substringBefore("/")
                val entry = sharedFiles[token]
                    ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Shared file expired or not found")
                return serveFileWithRange(session, remoteIp, entry.first, entry.second, entry.third, countApkStats = false)
            }

            return when (session.uri) {
                "/metadata.json" -> {
                    val json = JSONObject().apply {
                        put("appName", "PulseShare")
                        put("sizeBytes", apkFile.length())
                        put("sha256", apkSha256)
                        put("signingCertSha256", certSha256)
                    }.toString()
                    newFixedLengthResponse(Response.Status.OK, "application/json", json)
                }

                "/pulseshare.apk" -> serveFileWithRange(
                    session, remoteIp, apkFile, "pulseshare.apk", "application/vnd.android.package-archive", countApkStats = true
                )

                "/", "" -> {
                    val sizeMb = "%.1f".format(apkFile.length() / (1024.0 * 1024.0))
                    val isLinked = linkedWebSessions.containsKey(remoteIp)
                    val linkedLabel = if (isLinked) "🟢 Linked to Phone (PulseShare)" else "⚪ Unlinked Web Client"
                    val publicApk = _state.value.publicUrl

                    val sharedItemsHtml = if (sharedFiles.isEmpty()) {
                        """<li style="color:#64748b;font-size:13px;padding:8px 0;text-align:center">No individual files currently shared from chat.</li>"""
                    } else {
                        sharedFiles.entries.joinToString("\n") { (token, triple) ->
                            val (f, name, _) = triple
                            val mb = "%.1f".format(f.length() / (1024.0 * 1024.0))
                            """
                              <li class="file-item">
                                <div class="file-info">
                                  <span class="file-name">$name</span>
                                  <span class="file-meta">$mb MB • Ready for download</span>
                                </div>
                                <a class="btn btn-emerald" href="/share/$token/$name" download>Download</a>
                              </li>
                            """.trimIndent()
                        }
                    }

                    val webRoomItemsHtml = if (sharedWebRoomFiles.isEmpty()) {
                        """<li style="color:#64748b;font-size:13px;padding:8px 0;text-align:center">Web room is empty. Drag or upload files below to share with other PCs on this Wi-Fi!</li>"""
                    } else {
                        sharedWebRoomFiles.entries.joinToString("\n") { (token, triple) ->
                            val (_, name, bytes) = triple
                            val mb = "%.1f".format(bytes / (1024.0 * 1024.0))
                            """
                              <li class="file-item">
                                <div class="file-info">
                                  <span class="file-name">💻 $name</span>
                                  <span class="file-meta">$mb MB • PC-to-PC Shared</span>
                                </div>
                                <a class="btn btn-primary" href="/web_room/download/$token/$name" download>Download to PC</a>
                              </li>
                            """.trimIndent()
                        }
                    }

                    val html = """
                        <!doctype html>
                        <html lang="en">
                        <head>
                          <meta charset="utf-8"/>
                          <meta name="viewport" content="width=device-width,initial-scale=1"/>
                          <title>PulseShare Multi-Device Web Portal</title>
                          <style>
                            * { box-sizing: border-box; margin: 0; padding: 0; }
                            body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: radial-gradient(circle at top, #072b49 0%, #141036 35%, #050811 80%); min-height: 100vh; color: #f8fafc; padding: 16px; line-height: 1.5; }
                            .container { max-width: 720px; margin: 0 auto; display: flex; flex-direction: column; gap: 16px; }
                            .header { text-align: center; padding: 10px 0; }
                            .header h1 { font-size: 26px; background: linear-gradient(90deg, #00f2fe, #a855f7); -webkit-background-clip: text; -webkit-text-fill-color: transparent; font-weight: 800; letter-spacing: -0.5px; }
                            .header p { color: #94a3b8; font-size: 13px; margin-top: 4px; }
                            .status-pill { display: inline-flex; align-items: center; gap: 6px; padding: 5px 14px; border-radius: 999px; background: rgba(16, 23, 38, 0.78); backdrop-filter: blur(14px); border: 1px solid rgba(255,255,255,0.16); font-size: 12px; color: #00f2fe; margin-top: 8px; font-weight: 600; }
                            .nav-tabs { display: grid; grid-template-columns: repeat(2, 1fr); gap: 8px; background: rgba(16, 23, 38, 0.78); backdrop-filter: blur(16px); padding: 6px; border-radius: 16px; border: 1px solid rgba(255,255,255,0.14); }
                            .tab-btn { background: transparent; border: none; color: #94a3b8; padding: 10px 4px; border-radius: 11px; font-size: 12px; font-weight: 700; cursor: pointer; text-align: center; transition: all 0.2s; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
                            .tab-btn.active { background: linear-gradient(135deg, #00d2ff, #6366f1); color: #ffffff; box-shadow: 0 4px 14px rgba(0,210,255,0.3); }
                            .tab-content { display: none; flex-direction: column; gap: 16px; }
                            .tab-content.active { display: flex; }
                            .card { background: rgba(16, 23, 38, 0.88); backdrop-filter: blur(18px); border: 1px solid rgba(255,255,255,0.14); border-radius: 20px; padding: 20px; box-shadow: 0 12px 32px rgba(0,0,0,0.45); }
                            .card h2 { font-size: 17px; margin-bottom: 8px; color: #f1f5f9; display: flex; align-items: center; gap: 8px; }
                            .btn { display: inline-block; background: linear-gradient(135deg, #00d2ff, #6366f1); color: white; font-weight: 700; padding: 10px 18px; border-radius: 12px; text-decoration: none; border: none; cursor: pointer; text-align: center; font-size: 13px; transition: opacity 0.2s; }
                            .btn:hover { opacity: 0.92; }
                            .btn-emerald { background: linear-gradient(135deg, #10b981, #059669); }
                            .btn-emerald:hover { opacity: 0.92; }
                            .btn-purple { background: linear-gradient(135deg, #a855f7, #6366f1); }
                            .dropzone { border: 2px dashed rgba(0,242,254,0.35); border-radius: 16px; padding: 20px; text-align: center; cursor: pointer; background: rgba(7,13,25,0.65); transition: all 0.2s; }
                            .dropzone:hover, .dropzone.drag-over { border-color: #00f2fe; background: rgba(0,242,254,0.14); transform: scale(1.01); }
                            .file-list { list-style: none; display: flex; flex-direction: column; gap: 10px; margin-top: 10px; }
                            .file-item { display: flex; align-items: center; justify-content: space-between; background: rgba(23,35,61,0.72); padding: 12px 14px; border-radius: 14px; border: 1px solid rgba(255,255,255,0.1); }
                            .file-info { display: flex; flex-direction: column; }
                            .file-name { font-weight: 600; color: #f8fafc; font-size: 14px; word-break: break-all; }
                            .file-meta { font-size: 12px; color: #94a3b8; }
                            .code-box { font-family: monospace; font-size: 28px; font-weight: 800; letter-spacing: 6px; color: #00f2fe; background: rgba(7,13,25,0.85); padding: 14px; border-radius: 14px; text-align: center; border: 1px solid rgba(0,242,254,0.28); }
                            .input-group { display: flex; gap: 8px; margin-top: 12px; }
                            .input-text { flex: 1; background: rgba(7,13,25,0.85); border: 1px solid rgba(255,255,255,0.16); border-radius: 12px; padding: 10px 14px; color: white; font-size: 15px; font-weight: 600; outline: none; }
                            .chat-box { display: flex; flex-direction: column; height: 360px; background: rgba(8,14,27,0.85); border: 1px solid rgba(255,255,255,0.12); border-radius: 16px; overflow: hidden; }
                            .chat-messages { flex: 1; overflow-y: auto; padding: 14px; display: flex; flex-direction: column; gap: 10px; }
                            .chat-bubble { max-width: 80%; padding: 10px 14px; border-radius: 16px; font-size: 14px; line-height: 1.4; word-break: break-word; }
                            .chat-bubble.phone { align-self: flex-start; background: rgba(20,28,43,0.92); border: 1px solid rgba(255,255,255,0.1); color: #e2e8f0; }
                            .chat-bubble.web { align-self: flex-end; background: linear-gradient(135deg, #00d2ff, #6366f1); border: 1px solid rgba(255,255,255,0.25); color: #ffffff; }
                            .chat-meta { font-size: 11px; color: #cbd5e1; margin-bottom: 2px; font-weight: 700; }
                            .chat-input-bar { display: flex; gap: 8px; padding: 10px; background: rgba(15,27,47,0.88); border-top: 1px solid rgba(255,255,255,0.1); align-items: center; }
                          </style>
                        </head>
                        <body>
                          <div class="container">
                            <div class="header">
                              <h1>⚡ PulseShare Multi-Device Portal</h1>
                              <p>Direct Gigabit Wi-Fi & Hotspot File Exchange</p>
                              <div id="statusPill" class="status-pill">$linkedLabel • IP: $remoteIp</div>
                            </div>

                            <!-- Unified 2-Mode Clean Nav Tabs -->
                            <div class="nav-tabs">
                              <button class="tab-btn active" onclick="switchTab('web_chat')">💬 Web &amp; Mobile Hub</button>
                              <button class="tab-btn" onclick="switchTab('pc_pc')">🌐 Multi-User PC Room</button>
                            </div>

                            <!-- TAB 1: Unified Web Chat + PC ⇆ Mobile File Exchange -->
                            <div id="tab_web_chat" class="tab-content active">
                              <div class="card">
                                <h2>💬 Live Chat &amp; Media with Mobile</h2>
                                <p style="color:#94a3b8;font-size:13px;margin-bottom:10px">Unified Web &amp; Mobile communication—send messages and drag-and-drop files directly between this PC and your phone!</p>
                                <div class="chat-box">
                                  <div id="chatMessages" class="chat-messages">
                                    <div style="text-align:center;color:#64748b;font-size:13px;padding:20px;">Connecting to PulseShare live channel...</div>
                                  </div>
                                  <form class="chat-input-bar" onsubmit="event.preventDefault(); sendWebChat();">
                                    <input type="text" id="webChatInput" class="input-text" placeholder="Type a message to phone..." autocomplete="off"/>
                                    <button type="submit" class="btn">Send</button>
                                  </form>
                                </div>
                              </div>

                              <div class="card">
                                <h2>📤 Drag &amp; Drop Files to Phone / Chat</h2>
                                <form action="/upload" method="post" enctype="multipart/form-data">
                                  <div class="dropzone" data-upload-url="/upload" onclick="document.getElementById('chatFileInput').click()">
                                    <p style="font-size:14px;font-weight:700;color:#38bdf8">Drop files here or click to browse</p>
                                    <p style="font-size:12px;color:#64748b;margin-top:2px">Instantly appears in phone chat &amp; Download/PulseShare</p>
                                    <input type="file" id="chatFileInput" name="file" multiple style="display:none" onchange="uploadWithProgress(this, '/upload')"/>
                                  </div>
                                </form>
                              </div>

                              <div class="card">
                                <h2>📥 Download Files from Phone</h2>
                                <p style="color:#94a3b8;font-size:13px;margin-bottom:10px">Files sent from your phone's PulseShare app appear here automatically:</p>
                                <ul id="phoneChatFilesList" class="file-list">$sharedItemsHtml</ul>
                              </div>

                              <div class="card">
                                <h2>📱 Get PulseShare Android APK</h2>
                                <p style="color:#94a3b8;font-size:13px;margin-bottom:10px">Signed release package ($sizeMb MB) for offline installation on Android devices.</p>
                                <a class="btn" style="width:100%" href="/pulseshare.apk">Download PulseShare APK</a>
                              </div>

                              <div class="card" style="border: 1px solid rgba(14, 165, 233, 0.4); background: rgba(14, 165, 233, 0.08);">
                                <h2>🌐 Public Internet Web Link</h2>
                                <p style="color:#94a3b8;font-size:13px;margin-bottom:10px">Access or download PulseShare outside local Wi-Fi via secure public cloud mirror:</p>
                                ${if (publicApk.isNotBlank()) """
                                  <a class="btn btn-emerald" style="width:100%;margin-bottom:8px;" href="$publicApk" target="_blank">Open Public Download Mirror ↗</a>
                                  <div style="font-family:monospace;font-size:12px;color:#38bdf8;background:#060a14;padding:8px 12px;border-radius:8px;word-break:break-all;">$publicApk</div>
                                """ else """
                                  <p style="color:#64748b;font-size:12px;">Public link generates automatically when connected to internet or via app's PC Web screen.</p>
                                """}
                              </div>
                            </div>

                            <!-- TAB 3: PC to PC Direct Pairing + Web Room -->
                            <div id="tab_pc_pc" class="tab-content">
                              <div class="card" style="border: 1px solid rgba(56, 189, 248, 0.35);">
                                <h2>🔗 Pair Two PCs Directly (2 Pairing Codes)</h2>
                                <div id="pcNameGate" style="background:#090f1d;border:1px solid #1e293b;border-radius:14px;padding:16px;margin-bottom:12px;">
                                  <p style="color:#94a3b8;font-size:13px;margin-bottom:10px;">Set your Display Name first so other PCs &amp; Radar see your name before pairing:</p>
                                  <div style="display:flex;gap:8px;">
                                    <input type="text" id="pcNameInput" class="input-text" maxlength="28" placeholder="Enter your Display Name (e.g. Alex PC)" style="flex:1;"/>
                                    <button type="button" class="btn" onclick="savePcName()">Continue</button>
                                  </div>
                                </div>
                                <div id="pcPairWorkspace" style="display:none;">
                                  <p style="color:#94a3b8;font-size:13px;margin-bottom:12px">Signed in as <strong id="pcNameBadge" style="color:#38bdf8;">PC</strong> (<a href="javascript:void(0)" onclick="editPcName()" style="color:#10b981;">Change Name</a>). Share your 6-digit PC Code or click an online PC below:</p>
                                  <div style="display:flex;gap:12px;flex-wrap:wrap;align-items:stretch;margin-bottom:12px;">
                                    <div style="flex:1;min-width:180px;background:#090f1d;border:1px solid #1e293b;border-radius:14px;padding:12px;text-align:center;">
                                      <div style="font-size:11px;color:#94a3b8;text-transform:uppercase;letter-spacing:1px;margin-bottom:4px;">Your PC Pairing Code</div>
                                      <div id="myPcPairCode" style="font-family:monospace;font-size:28px;font-weight:800;letter-spacing:5px;color:#38bdf8;">------</div>
                                    </div>
                                    <div style="flex:1.5;min-width:220px;background:#090f1d;border:1px solid #1e293b;border-radius:14px;padding:12px;display:flex;flex-direction:column;justify-content:center;gap:8px;">
                                      <div style="font-size:11px;color:#94a3b8;text-transform:uppercase;letter-spacing:1px;">Connect to Other PC's Code</div>
                                      <div style="display:flex;gap:8px;">
                                        <input type="text" id="targetPcCodeInput" class="input-text" maxlength="6" placeholder="Enter 6-digit PC code" style="font-family:monospace;letter-spacing:3px;font-weight:700;"/>
                                        <button type="button" class="btn" onclick="connectToPc()">Pair</button>
                                      </div>
                                    </div>
                                  </div>
                                  <div id="pcPairStatusBanner" style="font-size:13px;font-weight:600;color:#94a3b8;">⚪ Not paired with another PC yet.</div>
                                  <div style="margin-top:10px;">
                                    <div style="font-size:11px;color:#94a3b8;text-transform:uppercase;letter-spacing:1px;margin-bottom:6px;">Online PCs (Click to connect)</div>
                                    <div id="livePcPeersList" style="display:flex;flex-wrap:wrap;gap:8px;"><span style="color:#64748b;font-size:12px;">Waiting for other PCs to open this portal...</span></div>
                                  </div>
                                  <div id="pcPairChannelBox" style="display:none;margin-top:14px;">
                                    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
                                      <span id="pcPairPartnerLabel" style="font-size:13px;font-weight:700;color:#10b981;">🟢 Paired PC Channel</span>
                                      <button type="button" class="btn" style="background:#ef4444;padding:6px 12px;font-size:12px;" onclick="disconnectPcPair()">Disconnect</button>
                                    </div>
                                    <div class="chat-box" style="height:240px;margin-bottom:12px;">
                                      <div id="pcPairMessages" class="chat-messages">
                                        <div style="text-align:center;color:#64748b;font-size:13px;padding:20px;">Connected! Send a message or drop files below.</div>
                                      </div>
                                      <form class="chat-input-bar" onsubmit="event.preventDefault(); sendPcPairMsg();">
                                        <input type="text" id="pcPairChatInput" class="input-text" placeholder="Message paired PC directly..." autocomplete="off"/>
                                        <button type="submit" class="btn btn-emerald">Send</button>
                                      </form>
                                    </div>
                                    <div id="pcPairUploadProgressWrap" style="display:none;background:#090f1d;border:1px solid #1e293b;border-radius:12px;padding:10px 14px;margin-bottom:10px;">
                                      <div id="pcPairUploadProgressText" style="font-size:13px;font-weight:700;color:#38bdf8;margin-bottom:6px;">Preparing upload... 0%</div>
                                      <div style="background:#1e293b;border-radius:999px;height:10px;width:100%;overflow:hidden;">
                                        <div id="pcPairUploadProgressBar" style="background:linear-gradient(90deg,#0284c7,#10b981);width:0%;height:100%;transition:width 0.12s;"></div>
                                      </div>
                                    </div>
                                    <div class="dropzone" data-pc-pair="1" onclick="document.getElementById('pcPairFileInput').click()">
                                      <p style="font-size:14px;font-weight:700;color:#38bdf8">📎 Send Files Directly to Paired PC</p>
                                      <p style="font-size:12px;color:#64748b;margin-top:2px">Instant high-speed transfer between both paired PCs</p>
                                      <input type="file" id="pcPairFileInput" name="file" multiple style="display:none" onchange="uploadPcPairFiles(this)"/>
                                    </div>
                                  </div>
                                </div>
                              </div>

                              <div class="card">
                                <h2>💻 Shared Web Room (All PCs)</h2>
                                <p style="color:#94a3b8;font-size:13px;margin-bottom:12px">Drop files here to share with any computer or laptop connected to the same Wi-Fi network!</p>
                                <div class="chat-box" style="height:220px;margin-bottom:12px">
                                  <div id="roomMessages" class="chat-messages">
                                    <div style="text-align:center;color:#64748b;font-size:13px;padding:20px;">No room messages yet. Chat with other PCs below!</div>
                                  </div>
                                  <form class="chat-input-bar" onsubmit="event.preventDefault(); sendRoomMsg();">
                                    <input type="text" id="roomInput" class="input-text" placeholder="Message other computers in room..." autocomplete="off"/>
                                    <button type="submit" class="btn btn-emerald">Post</button>
                                  </form>
                                </div>
                                <form action="/web_room/upload" method="post" enctype="multipart/form-data">
                                  <div class="dropzone" data-upload-url="/web_room/upload" onclick="document.getElementById('roomFileInput').click()">
                                    <p style="font-size:15px;font-weight:700;color:#10b981">Share File to Web Room</p>
                                    <p style="font-size:12px;color:#64748b;margin-top:4px">Instantly available to all PCs on this local network</p>
                                    <input type="file" id="roomFileInput" name="file" multiple style="display:none" onchange="uploadWithProgress(this, '/web_room/upload')"/>
                                  </div>
                                </form>
                              </div>

                              <div class="card">
                                <h2>📂 Web Room Available Downloads</h2>
                                <ul class="file-list" id="webRoomFilesList">$webRoomItemsHtml</ul>
                              </div>
                            </div>
                          </div>

                          <script>
                            function switchTab(tabId) {
                              document.querySelectorAll('.tab-content').forEach(el => el.classList.remove('active'));
                              document.querySelectorAll('.tab-btn').forEach(el => el.classList.remove('active'));
                              const target = document.getElementById('tab_' + tabId);
                              if (target) target.classList.add('active');
                              const btns = Array.from(document.querySelectorAll('.tab-btn'));
                              const matchBtn = btns.find(b => b.getAttribute('onclick') && b.getAttribute('onclick').includes(tabId));
                              if (matchBtn) matchBtn.classList.add('active');
                            }

                            // Generate random session code for this browser
                            const bCode = Math.floor(100000 + Math.random() * 900000);
                            const bCodeEl = document.getElementById('browserSessionCode');
                            if (bCodeEl) bCodeEl.innerText = bCode;

                            let pairPollTimer = null;
                            function submitPairCode() {
                              const input = document.getElementById('phoneCodeInput');
                              const msg = document.getElementById('pairStatusMsg');
                              const val = input.value.trim();
                              if (val.length < 4) {
                                alert("Please enter the code shown on your phone.");
                                return;
                              }
                              msg.style.display = 'block';
                              msg.style.color = '#38bdf8';
                              msg.innerText = "Connecting... A pairing request has been sent to your phone!";
                              const form = new FormData();
                              form.append("code", val);
                              form.append("browserCode", bCode);
                              fetch('/api/v1/pair_code', { method: 'POST', body: form })
                                .then(r => r.json())
                                .then(d => {
                                  if (d.success) {
                                    msg.style.color = '#10b981';
                                    msg.innerText = "🟢 " + (d.message || "Pairing request sent! Tap Accept on your phone.");
                                    startCheckingPairStatus();
                                  } else {
                                    msg.style.color = '#ef4444';
                                    msg.innerText = "Failed: " + (d.error || "Incorrect code");
                                  }
                                })
                                .catch(e => {
                                  msg.style.color = '#ef4444';
                                  msg.innerText = "Network error connecting to phone.";
                                });
                            }

                            function startCheckingPairStatus() {
                              if (pairPollTimer) clearInterval(pairPollTimer);
                              pairPollTimer = setInterval(() => {
                                fetch('/api/v1/check_pair_status?browserCode=' + encodeURIComponent(myPcCode || ''))
                                  .then(r => r.json())
                                  .then(d => {
                                    if (d.status === 'approved' || d.isAuthed) {
                                      clearInterval(pairPollTimer);
                                      const msg = document.getElementById('pairStatusMsg');
                                      if (msg) {
                                        msg.style.color = '#10b981';
                                        msg.innerText = "🟢 Approved & Connected! Opening Web Chat...";
                                      }
                                      const pill = document.getElementById('statusPill');
                                      if (pill) pill.innerText = "🟢 Linked to Phone (PulseShare)";
                                      setTimeout(() => switchTab('web_chat'), 800);
                                    }
                                  }).catch(() => {});
                              }, 2000);
                            }

                            function fetchWebChat() {
                              fetch('/api/v1/web_chat/messages?browserCode=' + encodeURIComponent(myPcCode || ''))
                                .then(r => r.json())
                                .then(msgs => {
                                  const box = document.getElementById('chatMessages');
                                  if (!box) return;
                                  if (!msgs || msgs.length === 0) {
                                    box.innerHTML = '<div style="text-align:center;color:#64748b;font-size:13px;padding:20px;">No messages yet. Send a message to start chatting!</div>';
                                    return;
                                  }
                                  let html = '';
                                  msgs.forEach(m => {
                                    const isFromPhone = !m.isIncoming; // from phone's perspective, outgoing means phone
                                    const cls = isFromPhone ? 'phone' : 'web';
                                    const senderLabel = isFromPhone ? '📱 Phone' : '💻 You';
                                    const timeStr = m.timestamp ? new Date(m.timestamp).toLocaleTimeString([], {hour: '2-digit', minute:'2-digit'}) : '';
                                    
                                    let bodyHtml = '';
                                    const text = m.text || '';
                                    
                                    // 1. Check if message is location data
                                    const isLoc = m.type === 'LOCATION' || (text.startsWith('{') && (text.includes('"lat"') || text.includes('"active"') || text.includes('"messageId"')));
                                    if (isLoc) {
                                      try {
                                        const loc = JSON.parse(text);
                                        if (loc.lat !== undefined && loc.lon !== undefined && (loc.lat !== 0 || loc.lon !== 0)) {
                                          bodyHtml = '<div style="background:rgba(2,132,199,0.18);border:1px solid #0284c7;border-radius:12px;padding:12px;margin-top:4px;">' +
                                                     '<div style="font-weight:700;color:#38bdf8;font-size:13px;margin-bottom:4px;">📍 Shared Location</div>' +
                                                     '<div style="font-size:12px;color:#cbd5e1;margin-bottom:8px;">Lat: ' + Number(loc.lat).toFixed(5) + ', Lon: ' + Number(loc.lon).toFixed(5) + '</div>' +
                                                     '<a href="https://www.google.com/maps/search/?api=1&query=' + loc.lat + ',' + loc.lon + '" target="_blank" class="btn btn-emerald" style="display:inline-flex;align-items:center;gap:6px;font-size:12px;padding:6px 14px;text-decoration:none;font-weight:700;">🗺️ Open in Google Maps ↗</a>' +
                                                     '</div>';
                                        } else if (loc.active) {
                                          bodyHtml = '<div style="background:rgba(2,132,199,0.18);border:1px solid #0284c7;border-radius:12px;padding:10px;margin-top:4px;font-size:13px;color:#38bdf8;font-weight:600;">' +
                                                     '📍 Live Location Active (tracking GPS coordinates...)</div>';
                                        } else {
                                          bodyHtml = '<div style="background:rgba(100,116,139,0.15);border:1px solid #475569;border-radius:12px;padding:10px;margin-top:4px;font-size:13px;color:#94a3b8;font-weight:600;">' +
                                                     '📍 Location sharing ended</div>';
                                        }
                                      } catch(e) {
                                        bodyHtml = '<div style="color:#38bdf8;font-size:13px;font-weight:600;">📍 Location message</div>';
                                      }
                                    } else {
                                      // Clean any legacy HTML tags (like <br/> or <small>) from raw stored messages
                                      let cleanText = text.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
                                      cleanText = cleanText.replace(/📎?\s*File attached/gi, '').trim();
                                      if (m.hasFile && (cleanText === (m.fileName || '') || cleanText === 'download')) {
                                        cleanText = '';
                                      }
                                      if (cleanText) {
                                        bodyHtml = '<div>' + escapeHtml(cleanText) + '</div>';
                                      }
                                    }
                                    
                                    // 2. Check if message has an attached file / media
                                    const hasFile = m.hasFile || m.downloadUrl || m.mediaPath || (m.type === 'FILE' || m.type === 'IMAGE' || m.type === 'VIDEO' || m.type === 'AUDIO');
                                    if (hasFile) {
                                      const fName = m.fileName || (m.mediaPath ? m.mediaPath.split('/').pop().split('\\\\').pop() : 'downloaded_file');
                                      const fSize = m.fileSizeMb ? ' (' + m.fileSizeMb + ' MB)' : '';
                                      const dlUrl = m.downloadUrl || ('/api/v1/chat_file/' + m.id);
                                      bodyHtml += '<div style="background:rgba(5,150,105,0.15);border:1px solid rgba(5,150,105,0.5);border-radius:12px;padding:12px;margin-top:8px;">' +
                                                  '<div style="font-weight:700;color:#34d399;font-size:13px;margin-bottom:4px;word-break:break-all;">📎 ' + escapeHtml(fName) + fSize + '</div>' +
                                                  '<a href="' + dlUrl + '" download class="btn btn-emerald" style="display:inline-flex;align-items:center;gap:6px;font-size:12px;padding:7px 16px;text-decoration:none;font-weight:700;margin-top:6px;">📥 Download to PC</a>' +
                                                  '</div>';
                                    }
                                    
                                    html += '<div class="chat-bubble ' + cls + '">' +
                                            '<div class="chat-meta">' + senderLabel + ' • ' + timeStr + '</div>' +
                                            bodyHtml +
                                            '</div>';
                                  });
                                  box.innerHTML = html;
                                  box.scrollTop = box.scrollHeight;
                                  const roomFilesList = document.getElementById('webRoomFilesList');
                                  if (roomFilesList) {
                                    const fileMsgs = msgs.filter(m => m.hasFile);
                                    if (fileMsgs.length > 0) {
                                      roomFilesList.innerHTML = fileMsgs.map(m => {
                                        const fName = m.fileName || 'file';
                                        const fSize = m.fileSizeMb ? ' (' + m.fileSizeMb + ' MB)' : '';
                                        const dlUrl = m.downloadUrl || '#';
                                        return '<li class="file-item"><div class="file-info"><span class="file-name">💻 ' + escapeHtml(fName) + '</span><span class="file-meta">' + escapeHtml(fSize) + ' • PC-to-PC Shared</span></div><a class="btn btn-primary" href="' + dlUrl + '" download>Download to PC</a></li>';
                                      }).join('');
                                    }
                                  }
                                }).catch(() => {});
                            }

                            function sendWebChat() {
                              const inp = document.getElementById('webChatInput');
                              const text = inp.value.trim();
                              if (!text) return;
                              inp.value = '';
                              const form = new FormData();
                              form.append('text', text);
                              form.append('sender', 'Web PC (' + bCode + ')');
                              fetch('/api/v1/web_chat/send', { method: 'POST', body: form })
                                .then(r => r.json())
                                .then(() => fetchWebChat())
                                .catch(() => alert('Failed to deliver message to phone.'));
                            }

                            function fetchWebRoom() {
                              fetch('/api/v1/web_room/messages')
                                .then(r => r.json())
                                .then(msgs => {
                                  const box = document.getElementById('roomMessages');
                                  if (!box) return;
                                  if (!msgs || msgs.length === 0) {
                                    box.innerHTML = '<div style="text-align:center;color:#64748b;font-size:13px;padding:20px;">No room messages yet. Chat with other PCs below!</div>';
                                    return;
                                  }
                                  let html = '';
                                  msgs.forEach(m => {
                                    const timeStr = m.timestamp ? new Date(m.timestamp).toLocaleTimeString([], {hour: '2-digit', minute:'2-digit'}) : '';
                                    let cleanText = (m.text || '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
                                    html += '<div class="chat-bubble phone" style="max-width:90%">' +
                                            '<div class="chat-meta">' + escapeHtml(m.sender) + ' • ' + timeStr + '</div>' +
                                            '<div>' + escapeHtml(cleanText) + '</div>' +
                                            '</div>';
                                  });
                                  box.innerHTML = html;
                                  box.scrollTop = box.scrollHeight;
                                  const roomFilesList = document.getElementById('webRoomFilesList');
                                  if (roomFilesList) {
                                    const fileMsgs = msgs.filter(m => m.hasFile);
                                    if (fileMsgs.length > 0) {
                                      roomFilesList.innerHTML = fileMsgs.map(m => {
                                        const fName = m.fileName || 'file';
                                        const fSize = m.fileSizeMb ? ' (' + m.fileSizeMb + ' MB)' : '';
                                        const dlUrl = m.downloadUrl || '#';
                                        return '<li class="file-item"><div class="file-info"><span class="file-name">💻 ' + escapeHtml(fName) + '</span><span class="file-meta">' + escapeHtml(fSize) + ' • PC-to-PC Shared</span></div><a class="btn btn-primary" href="' + dlUrl + '" download>Download to PC</a></li>';
                                      }).join('');
                                    }
                                  }
                                }).catch(() => {});
                            }

                            function sendRoomMsg() {
                              const inp = document.getElementById('roomInput');
                              const text = inp.value.trim();
                              if (!text) return;
                              inp.value = '';
                              const form = new FormData();
                              form.append('text', text);
                              form.append('sender', 'PC Client (' + bCode + ')');
                              fetch('/api/v1/web_room/send', { method: 'POST', body: form })
                                .then(r => r.json())
                                .then(() => fetchWebRoom())
                                .catch(() => alert('Failed to send room message.'));
                            }

                            function uploadWithProgress(inputOrFiles, url, customDropzone) {
                              const files = (inputOrFiles && inputOrFiles.files) ? inputOrFiles.files : inputOrFiles;
                              if (!files || files.length === 0) return;
                              const formData = new FormData();
                              for (let i = 0; i < files.length; i++) {
                                formData.append('file_' + i, files[i]);
                              }
                              const dropzone = customDropzone || (inputOrFiles && inputOrFiles.closest ? inputOrFiles.closest('.dropzone') : null);
                              const oldHtml = dropzone ? dropzone.innerHTML : null;
                              if (dropzone) {
                                dropzone.innerHTML = '<div style="font-size:14px;font-weight:700;color:#38bdf8;">Uploading... <span id="upProg">0%</span></div><div style="background:#1e293b;border-radius:999px;height:8px;width:100%;margin-top:10px;overflow:hidden;"><div id="upProgBar" style="background:linear-gradient(90deg,#0284c7,#00f2fe);width:0%;height:100%;transition:width 0.15s;"></div></div>';
                              }
                              const xhr = new XMLHttpRequest();
                              xhr.open('POST', url, true);
                              xhr.upload.onprogress = function(e) {
                                if (e.lengthComputable) {
                                  const pct = Math.round((e.loaded / e.total) * 100);
                                  const pText = document.getElementById('upProg');
                                  const pBar = document.getElementById('upProgBar');
                                  if (pText) pText.innerText = pct + '%';
                                  if (pBar) pBar.style.width = pct + '%';
                                }
                              };
                              xhr.onload = function() {
                                if (dropzone) {
                                  dropzone.innerHTML = '<div style="font-size:15px;font-weight:700;color:#10b981;">✓ 100% Upload Complete & Received!</div>';
                                  setTimeout(() => { if (oldHtml) dropzone.innerHTML = oldHtml; window.location.reload(); }, 1000);
                                } else {
                                  window.location.reload();
                                }
                              };
                              xhr.onerror = function() {
                                alert('Upload failed. Please check your Wi-Fi connection.');
                                if (dropzone && oldHtml) dropzone.innerHTML = oldHtml;
                              };
                              xhr.send(formData);
                            }

                            function escapeHtml(str) {
                              if (!str) return '';
                              return str.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
                            }

                            // PC-to-PC Dual Pairing Code Logic
                            let myPcCode = sessionStorage.getItem('pulse_pc_code');
                            if (!myPcCode) {
                              myPcCode = Math.floor(100000 + Math.random() * 900000).toString();
                              sessionStorage.setItem('pulse_pc_code', myPcCode);
                            }
                            let myPcName = (sessionStorage.getItem('pulse_pc_name') || localStorage.getItem('pulse_pc_name') || '').trim();
                            let activePcPairId = '';
                            const myPcCodeEl = document.getElementById('myPcPairCode');
                            if (myPcCodeEl) myPcCodeEl.innerText = myPcCode;

                            function syncPcNameUi() {
                              const gate = document.getElementById('pcNameGate');
                              const ws = document.getElementById('pcPairWorkspace');
                              const badge = document.getElementById('pcNameBadge');
                              if (myPcName) {
                                if (gate) gate.style.display = 'none';
                                if (ws) ws.style.display = 'block';
                                if (badge) badge.innerText = myPcName;
                                registerPcCode();
                              } else {
                                if (gate) gate.style.display = 'block';
                                if (ws) ws.style.display = 'none';
                              }
                            }

                            function savePcName() {
                              const inp = document.getElementById('pcNameInput');
                              const val = (inp ? inp.value : '').trim();
                              if (!val) { alert('Please enter your Display Name first.'); return; }
                              myPcName = val.slice(0, 28);
                              sessionStorage.setItem('pulse_pc_name', myPcName);
                              localStorage.setItem('pulse_pc_name', myPcName);
                              window.addEventListener('dragover', e => e.preventDefault());
                            window.addEventListener('drop', e => e.preventDefault());
                            document.querySelectorAll('.dropzone').forEach(dz => {
                              dz.addEventListener('dragover', e => { e.preventDefault(); e.stopPropagation(); dz.classList.add('drag-over'); });
                              dz.addEventListener('dragleave', e => { e.preventDefault(); e.stopPropagation(); dz.classList.remove('drag-over'); });
                              dz.addEventListener('drop', e => {
                                e.preventDefault();
                                e.stopPropagation();
                                dz.classList.remove('drag-over');
                                const dtFiles = e.dataTransfer && e.dataTransfer.files;
                                if (!dtFiles || dtFiles.length === 0) return;
                                if (dz.getAttribute('data-pc-pair') === '1') {
                                  uploadPcPairFiles(dtFiles);
                                } else {
                                  const url = dz.getAttribute('data-upload-url') || '/upload';
                                  uploadWithProgress(dtFiles, url, dz);
                                }
                              });
                            });
                            syncPcNameUi();
                              pollPcPairStatus();
                            }

                            function editPcName() {
                              const inp = document.getElementById('pcNameInput');
                              if (inp) inp.value = myPcName;
                              myPcName = '';
                              sessionStorage.removeItem('pulse_pc_name');
                              window.addEventListener('dragover', e => e.preventDefault());
                            window.addEventListener('drop', e => e.preventDefault());
                            document.querySelectorAll('.dropzone').forEach(dz => {
                              dz.addEventListener('dragover', e => { e.preventDefault(); e.stopPropagation(); dz.classList.add('drag-over'); });
                              dz.addEventListener('dragleave', e => { e.preventDefault(); e.stopPropagation(); dz.classList.remove('drag-over'); });
                              dz.addEventListener('drop', e => {
                                e.preventDefault();
                                e.stopPropagation();
                                dz.classList.remove('drag-over');
                                const dtFiles = e.dataTransfer && e.dataTransfer.files;
                                if (!dtFiles || dtFiles.length === 0) return;
                                if (dz.getAttribute('data-pc-pair') === '1') {
                                  uploadPcPairFiles(dtFiles);
                                } else {
                                  const url = dz.getAttribute('data-upload-url') || '/upload';
                                  uploadWithProgress(dtFiles, url, dz);
                                }
                              });
                            });
                            syncPcNameUi();
                            }

                            function registerPcCode() {
                              if (!myPcName) return;
                              const f = new FormData();
                              f.append('code', myPcCode);
                              f.append('name', myPcName);
                              fetch('/api/v1/pc_pair/register', { method: 'POST', body: f }).catch(() => {});
                            }

                            function quickPairPc(targetCode) {
                              const inp = document.getElementById('targetPcCodeInput');
                              if (inp) inp.value = targetCode;
                              connectToPc();
                            }

                            function connectToPc() {
                              if (!myPcName) { alert('Please set your Display Name first.'); return; }
                              const inp = document.getElementById('targetPcCodeInput');
                              const target = (inp ? inp.value : '').trim();
                              if (target.length !== 6) {
                                alert('Please enter a valid 6-digit PC Pairing Code.');
                                return;
                              }
                              const f = new FormData();
                              f.append('myCode', myPcCode);
                              f.append('myName', myPcName);
                              f.append('targetCode', target);
                              fetch('/api/v1/pc_pair/connect', { method: 'POST', body: f })
                                .then(r => r.json())
                                .then(d => {
                                  if (!d.success) {
                                    alert(d.error || 'Could not pair with target PC.');
                                  } else {
                                    pollPcPairStatus();
                                  }
                                }).catch(() => alert('Network error while pairing PCs.'));
                            }

                            function disconnectPcPair() {
                              const f = new FormData();
                              f.append('code', myPcCode);
                              fetch('/api/v1/pc_pair/disconnect', { method: 'POST', body: f })
                                .then(() => { activePcPairId = ''; pollPcPairStatus(); }).catch(() => {});
                            }

                            function pollPcPairStatus() {
                              if (!myPcName) return;
                              fetch('/api/v1/pc_pair/peers?myCode=' + encodeURIComponent(myPcCode))
                                .then(r => r.json())
                                .then(peers => {
                                  const box = document.getElementById('livePcPeersList');
                                  if (!box) return;
                                  if (!peers || peers.length === 0) {
                                    box.innerHTML = '<span style="color:#64748b;font-size:12px;">Waiting for other PCs to open this portal...</span>';
                                  } else {
                                    box.innerHTML = peers.map(p => {
                                      const c = typeof p === 'string' ? p : p.code;
                                      const n = typeof p === 'string' ? p : (p.name || p.code);
                                      return '<button type="button" onclick="quickPairPc(\'' + c + '\')" style="background:#091326;border:1px solid #38bdf8;color:#38bdf8;padding:8px 14px;border-radius:12px;font-size:14px;font-weight:800;cursor:pointer;">🖥️ ' + escapeHtml(n) + ' (' + c + ')</button>';
                                    }).join('');
                                  }
                                }).catch(() => {});
                              fetch('/api/v1/pc_pair/status?code=' + encodeURIComponent(myPcCode))
                                .then(r => r.json())
                                .then(d => {
                                  const banner = document.getElementById('pcPairStatusBanner');
                                  const box = document.getElementById('pcPairChannelBox');
                                  const label = document.getElementById('pcPairPartnerLabel');
                                  if (d.paired && d.pairId) {
                                    activePcPairId = d.pairId;
                                    const partnerLabel = d.partnerName ? (d.partnerName + ' (' + d.partnerCode + ')') : d.partnerCode;
                                    if (banner) { banner.style.color = '#10b981'; banner.innerText = '🟢 Connected directly with ' + partnerLabel; }
                                    if (label) label.innerText = '🟢 Paired with: ' + partnerLabel;
                                    if (box) box.style.display = 'block';
                                    fetchPcPairMessages();
                                  } else {
                                    activePcPairId = '';
                                    if (banner) { banner.style.color = '#94a3b8'; banner.innerText = '⚪ Not paired with another PC yet.'; }
                                    if (box) box.style.display = 'none';
                                  }
                                }).catch(() => {});
                            }

                            function fetchPcPairMessages() {
                              if (!activePcPairId) return;
                              fetch('/api/v1/pc_pair/messages?pairId=' + encodeURIComponent(activePcPairId))
                                .then(r => r.json())
                                .then(msgs => {
                                  const box = document.getElementById('pcPairMessages');
                                  if (!box) return;
                                  if (!msgs || msgs.length === 0) {
                                    box.innerHTML = '<div style="text-align:center;color:#64748b;font-size:13px;padding:20px;">Connected! Send a message or drop files below.</div>';
                                    return;
                                  }
                                  let html = '';
                                  msgs.forEach(m => {
                                    const isMe = m.senderCode === myPcCode;
                                    const cls = isMe ? 'web' : 'phone';
                                    const who = isMe ? ('💻 ' + escapeHtml(myPcName || 'You') + ' (' + myPcCode + ')') : ('🖥️ ' + escapeHtml(m.senderName || m.senderCode) + ' (' + escapeHtml(m.senderCode) + ')');
                                    const timeStr = m.timestamp ? new Date(m.timestamp).toLocaleTimeString([], {hour: '2-digit', minute:'2-digit'}) : '';
                                    let body = '';
                                    if (m.isFile) {
                                      const sz = m.fileSizeMb ? ' (' + m.fileSizeMb + ' MB)' : '';
                                      body = '<div style="background:rgba(5,150,105,0.15);border:1px solid rgba(5,150,105,0.5);border-radius:10px;padding:10px;margin-top:4px;">' +
                                             '<div style="font-weight:700;color:#34d399;font-size:13px;margin-bottom:4px;">📎 ' + escapeHtml(m.fileName) + sz + '</div>' +
                                             '<a href="' + m.downloadUrl + '" download class="btn btn-emerald" style="display:inline-flex;font-size:12px;padding:6px 12px;text-decoration:none;">📥 Download</a></div>';
                                    } else {
                                      body = '<div>' + escapeHtml(m.text) + '</div>';
                                    }
                                    html += '<div class="chat-bubble ' + cls + '"><div class="chat-meta">' + who + ' • ' + timeStr + '</div>' + body + '</div>';
                                  });
                                  box.innerHTML = html;
                                  box.scrollTop = box.scrollHeight;
                                }).catch(() => {});
                            }

                            function sendPcPairMsg() {
                              if (!activePcPairId) return;
                              const inp = document.getElementById('pcPairChatInput');
                              const text = (inp ? inp.value : '').trim();
                              if (!text) return;
                              inp.value = '';
                              const f = new FormData();
                              f.append('pairId', activePcPairId);
                              f.append('senderCode', myPcCode);
                              f.append('senderName', myPcName || myPcCode);
                              f.append('text', text);
                              fetch('/api/v1/pc_pair/send', { method: 'POST', body: f })
                                .then(() => fetchPcPairMessages()).catch(() => {});
                            }

                            function uploadPcPairFiles(inputOrFiles) {
                              const files = (inputOrFiles && inputOrFiles.files) ? inputOrFiles.files : inputOrFiles;
                              if (!activePcPairId || !files || files.length === 0) return;
                              const wrap = document.getElementById('pcPairUploadProgressWrap');
                              const txt = document.getElementById('pcPairUploadProgressText');
                              const bar = document.getElementById('pcPairUploadProgressBar');
                              const labelName = files.length === 1 ? files[0].name : (files.length + ' files');
                              if (wrap) wrap.style.display = 'block';
                              if (txt) { txt.style.color = '#38bdf8'; txt.innerText = 'Uploading ' + labelName + '... 0%'; }
                              if (bar) bar.style.width = '0%';

                              const fd = new FormData();
                              fd.append('pairId', activePcPairId);
                              fd.append('senderCode', myPcCode);
                              fd.append('senderName', myPcName || myPcCode);
                              for (let i = 0; i < files.length; i++) fd.append('file_' + i, files[i]);

                              const url = '/api/v1/pc_pair/upload?pairId=' + encodeURIComponent(activePcPairId) +
                                '&senderCode=' + encodeURIComponent(myPcCode) +
                                '&senderName=' + encodeURIComponent(myPcName || myPcCode);
                              const xhr = new XMLHttpRequest();
                              xhr.open('POST', url, true);
                              xhr.upload.onprogress = function(e) {
                                if (e.lengthComputable) {
                                  const pct = Math.min(99, Math.round((e.loaded / e.total) * 100));
                                  if (txt) txt.innerText = 'Uploading ' + labelName + '... ' + pct + '%';
                                  if (bar) bar.style.width = pct + '%';
                                }
                              };
                              xhr.onload = function() {
                                if (inputOrFiles && inputOrFiles.tagName === 'INPUT') inputOrFiles.value = '';
                                if (xhr.status >= 200 && xhr.status < 300) {
                                  if (txt) { txt.style.color = '#10b981'; txt.innerText = '✓ 100% Sent ' + labelName + '!'; }
                                  if (bar) bar.style.width = '100%';
                                  fetchPcPairMessages();
                                  setTimeout(() => { if (wrap) wrap.style.display = 'none'; }, 1800);
                                } else {
                                  if (txt) { txt.style.color = '#ef4444'; txt.innerText = 'Upload failed (' + xhr.status + ')'; }
                                }
                              };
                              xhr.onerror = function() {
                                if (inputOrFiles && inputOrFiles.tagName === 'INPUT') inputOrFiles.value = '';
                                if (txt) { txt.style.color = '#ef4444'; txt.innerText = 'Network error during upload.'; }
                              };
                              xhr.send(fd);
                            }

                            // Start polling
                            window.addEventListener('dragover', e => e.preventDefault());
                            window.addEventListener('drop', e => e.preventDefault());
                            document.querySelectorAll('.dropzone').forEach(dz => {
                              dz.addEventListener('dragover', e => { e.preventDefault(); e.stopPropagation(); dz.classList.add('drag-over'); });
                              dz.addEventListener('dragleave', e => { e.preventDefault(); e.stopPropagation(); dz.classList.remove('drag-over'); });
                              dz.addEventListener('drop', e => {
                                e.preventDefault();
                                e.stopPropagation();
                                dz.classList.remove('drag-over');
                                const dtFiles = e.dataTransfer && e.dataTransfer.files;
                                if (!dtFiles || dtFiles.length === 0) return;
                                if (dz.getAttribute('data-pc-pair') === '1') {
                                  uploadPcPairFiles(dtFiles);
                                } else {
                                  const url = dz.getAttribute('data-upload-url') || '/upload';
                                  uploadWithProgress(dtFiles, url, dz);
                                }
                              });
                            });
                            syncPcNameUi();
                            pollPcPairStatus();
                            fetchWebChat();
                            fetchWebRoom();
                            let sseOk = false;
                            if (window.EventSource) {
                              try {
                                const es = new EventSource('/api/v1/events?browserCode=' + encodeURIComponent(myPcCode || ''));
                                es.onopen = () => { sseOk = true; };
                                es.onerror = () => { sseOk = false; };
                                es.addEventListener('chat', () => fetchWebChat());
                                es.addEventListener('room', () => fetchWebRoom());
                                es.addEventListener('pair', () => { pollPcPairStatus(); fetchWebChat(); if (typeof pollPcPairMessages === 'function') pollPcPairMessages(); if (typeof pollPcPeers === 'function') pollPcPeers(); });
                              } catch(e) {}
                            }
                            setInterval(() => { fetchWebChat(); }, 3500);
                            setInterval(() => { if (!sseOk) fetchWebRoom(); }, 6000);
                            setInterval(() => { if (!sseOk) pollPcPairStatus(); }, 5000);
                          </script>
                        </body>
                        </html>
                    """.trimIndent()
                    newFixedLengthResponse(Response.Status.OK, "text/html", html)
                }

                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
            }
        }

        private fun serveFileWithRange(
            session: IHTTPSession,
            remoteIp: String,
            targetFile: File,
            downloadName: String,
            mimeType: String,
            countApkStats: Boolean
        ): Response {
            val total = targetFile.length()
            val rangeHeader = session.headers["range"]
            var start = 0L
            var end = total - 1
            var isPartial = false

            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val range = rangeHeader.removePrefix("bytes=").split("-")
                start = range[0].toLongOrNull() ?: 0L
                if (range.size > 1 && range[1].isNotBlank()) {
                    end = minOf(total - 1, range[1].toLongOrNull() ?: (total - 1))
                }
                isPartial = true
            }

            val length = (end - start + 1).coerceAtLeast(0L)
            val fis = FileInputStream(targetFile)
            if (start > 0) {
                fis.channel.position(start)
            }
            val bounded = object : java.io.InputStream() {
                private val delegate = BufferedInputStream(fis, 256 * 1024)
                private var remaining = length

                override fun read(): Int {
                    if (remaining <= 0) return -1
                    val b = delegate.read()
                    if (b != -1) remaining--
                    return b
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0) return -1
                    val toRead = minOf(len.toLong(), remaining).toInt()
                    val r = delegate.read(b, off, toRead)
                    if (r != -1) remaining -= r
                    return r
                }

                override fun available(): Int = minOf(delegate.available().toLong(), remaining).toInt()

                override fun close() {
                    delegate.close()
                }
            }

            if (countApkStats) {
                _state.value = _state.value.copy(
                    activeDownloads = _state.value.activeDownloads + 1,
                    recentClients = (_state.value.recentClients + "$remoteIp (downloading)").distinct().takeLast(8)
                )
            }

            val status = if (isPartial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
            val resp = newFixedLengthResponse(
                status,
                mimeType,
                bounded,
                length
            )
            resp.addHeader("Accept-Ranges", "bytes")
            resp.addHeader("Content-Disposition", "attachment; filename=\"$downloadName\"")
            resp.addHeader("Connection", "keep-alive")
            resp.addHeader("Cache-Control", "no-cache")
            if (isPartial) {
                resp.addHeader("Content-Range", "bytes $start-$end/$total")
            }
            if (countApkStats && start == 0L) {
                _state.value = _state.value.copy(
                    completedDownloads = _state.value.completedDownloads + 1
                )
            }
            return resp
        }
    }
}
