package com.sharyar.pulseshare.tempvideo

import android.content.Context
import android.net.Uri
import com.sharyar.pulseshare.data.remote.SignalingSocketClient
import com.sharyar.pulseshare.domain.model.TempVideoSession
import com.sharyar.pulseshare.network.LanTransportEngine
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Temporary Video Sharing Channel:
 * - Over LAN/Hotspot: streams selected video over local HTTP Range server without gallery import.
 * - Over WAN: automatically uploads temporary copy over HTTPS so remote peers on different networks
 *   stream cleanly with full duration & seeking instead of hitting unreachable local IPs.
 */
class TempVideoChannelManager(
    private val context: Context,
    private val lanEngine: LanTransportEngine,
    private val signaling: SignalingSocketClient
) {
    private var streamServer: TempVideoHttpServer? = null
    private val _sessions = MutableStateFlow<List<TempVideoSession>>(emptyList())
    val sessions: StateFlow<List<TempVideoSession>> = _sessions

    fun createHostedSession(
        recipientPeerId: String,
        videoUri: Uri,
        title: String,
        durationMinutes: Int,
        myPeerId: String
    ): Result<TempVideoSession> = runCatching {
        val sessionId = UUID.randomUUID().toString()
        val accessToken = UUID.randomUUID().toString().replace("-", "")
        val expiresAtMs = if (durationMinutes <= 0) {
            System.currentTimeMillis() + 86_400_000L // Until revoked or view once
        } else {
            System.currentTimeMillis() + durationMinutes * 60_000L
        }

        val tempDir = File(context.filesDir, "temp_video").apply { mkdirs() }
        val stagedFile = File(tempDir, "$sessionId.mp4")
        context.contentResolver.openInputStream(videoUri)?.use { inp ->
            FileOutputStream(stagedFile).use { out -> inp.copyTo(out) }
        } ?: error("Cannot read selected video")

        streamServer?.stop()
        val port = 8899
        val srv = TempVideoHttpServer(port, stagedFile, accessToken, expiresAtMs)
        runCatching { srv.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false) }
        streamServer = srv

        val localPeer = lanEngine.discoveredPeers.value[recipientPeerId]
        val ips = lanEngine.getLocalIpv4Addresses()
        val bestLanIp = if (localPeer != null) {
            ips.firstOrNull { it.second == localPeer.isHotspotSubnet }?.first ?: ips.firstOrNull()?.first
        } else {
            ips.firstOrNull()?.first
        } ?: "127.0.0.1"
        val lanStreamUrl = "http://$bestLanIp:$port/stream?token=$accessToken"

        // If peer is not on LAN/Hotspot (or WAN fallback needed), host temporary HTTPS stream so ExoPlayer loads cleanly over WAN
        val resolvedStreamUrl = if (localPeer == null) {
            uploadTemporaryWanStream(stagedFile).getOrNull() ?: lanStreamUrl
        } else {
            lanStreamUrl
        }

        val session = TempVideoSession(
            sessionId = sessionId,
            ownerPeerId = myPeerId,
            recipientPeerId = recipientPeerId,
            title = title,
            localVideoPath = stagedFile.absolutePath,
            streamUrl = resolvedStreamUrl,
            accessToken = accessToken,
            expiresAtMs = expiresAtMs,
            revoked = false,
            isHost = true
        )
        _sessions.value = listOf(session) + _sessions.value

        val invitePayload = JSONObject()
            .put("sessionId", sessionId)
            .put("title", title)
            .put("streamUrl", resolvedStreamUrl)
            .put("accessToken", accessToken)
            .put("expiresAtMs", expiresAtMs)

        localPeer?.let { lp ->
            lanEngine.sendFrameToLocalPeer(
                lp,
                JSONObject().put("type", "temp_video_invite").put("payload", invitePayload)
            )
        }
        signaling.sendSignal(
            type = "temp_video_invite",
            targetPeerId = recipientPeerId,
            payload = invitePayload
        )
        session
    }

    private fun uploadTemporaryWanStream(file: File): Result<String> = runCatching {
        val http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()

        var directUrl: String? = null

        // 1. Primary: Litterbox (direct streaming link, expires cleanly in 1 hour)
        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("reqtype", "fileupload")
                .addFormDataPart("time", "1h")
                .addFormDataPart("fileToUpload", file.name, file.asRequestBody("video/mp4".toMediaType()))
                .build()
            http.newCall(Request.Builder().url("https://litterbox.catbox.moe/resources/internals/api.php").post(body).build()).execute().use { r ->
                val respText = r.body?.string().orEmpty().trim()
                if (respText.startsWith("http")) directUrl = respText
            }
        }

        // 2. Secondary: tmpfiles.org
        if (directUrl.isNullOrBlank()) {
            runCatching {
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", file.name, file.asRequestBody("video/mp4".toMediaType()))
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
        }

        // 3. Tertiary: file.io (expires after 1 download or 1 day)
        if (directUrl.isNullOrBlank()) {
            runCatching {
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", file.name, file.asRequestBody("video/mp4".toMediaType()))
                    .build()
                http.newCall(Request.Builder().url("https://file.io/?expires=1d").post(body).build()).execute().use { r ->
                    val obj = JSONObject(r.body?.string().orEmpty())
                    if (obj.optBoolean("success", false)) {
                        directUrl = obj.optString("link")
                    }
                }
            }
        }

        directUrl ?: error("All WAN stream upload fallbacks failed")
    }

    fun onIncomingTempVideoInvite(
        fromPeerId: String,
        myPeerId: String,
        payload: JSONObject
    ) {
        val session = TempVideoSession(
            sessionId = payload.getString("sessionId"),
            ownerPeerId = fromPeerId,
            recipientPeerId = myPeerId,
            title = payload.optString("title", "Video Stream"),
            localVideoPath = null,
            streamUrl = payload.optString("streamUrl"),
            accessToken = payload.optString("accessToken"),
            expiresAtMs = payload.optLong("expiresAtMs"),
            revoked = false,
            isHost = false
        )
        _sessions.value = listOf(session) + _sessions.value.filterNot { it.sessionId == session.sessionId }
    }

    fun revokeSession(sessionId: String) {
        val target = _sessions.value.firstOrNull { it.sessionId == sessionId } ?: return
        if (target.isHost) {
            streamServer?.revoke()
            streamServer?.stop()
            streamServer = null
            target.localVideoPath?.let { File(it).delete() }
            val revokePayload = JSONObject().put("sessionId", sessionId)
            lanEngine.discoveredPeers.value[target.recipientPeerId]?.let { lp ->
                lanEngine.sendFrameToLocalPeer(
                    lp,
                    JSONObject().put("type", "temp_video_revoke").put("payload", revokePayload)
                )
            }
            signaling.sendSignal(
                type = "temp_video_revoke",
                targetPeerId = target.recipientPeerId,
                payload = revokePayload
            )
        }
        _sessions.value = _sessions.value.map {
            if (it.sessionId == sessionId) it.copy(revoked = true, streamUrl = null) else it
        }
        cleanupTempCache()
    }

    fun onRemoteRevoked(sessionId: String) {
        _sessions.value = _sessions.value.map {
            if (it.sessionId == sessionId) it.copy(revoked = true, streamUrl = null) else it
        }
        cleanupTempCache()
    }

    fun cleanupTempCache() {
        val tempDir = File(context.filesDir, "temp_video")
        if (!tempDir.exists()) return
        val activeFiles = _sessions.value
            .filter { !it.revoked && it.expiresAtMs > System.currentTimeMillis() }
            .mapNotNull { it.localVideoPath }
            .toSet()
        tempDir.listFiles()?.forEach { file ->
            if (file.absolutePath !in activeFiles) {
                file.delete()
            }
        }
    }

    private class TempVideoHttpServer(
        port: Int,
        private val videoFile: File,
        private val token: String,
        private val expiresAtMs: Long
    ) : NanoHTTPD(port) {
        @Volatile
        private var revoked = false

        fun revoke() {
            revoked = true
        }

        override fun serve(session: IHTTPSession): Response {
            if (revoked || System.currentTimeMillis() > expiresAtMs) {
                return newFixedLengthResponse(
                    Response.Status.GONE,
                    "text/plain",
                    "Video Stream session expired or revoked by sender."
                )
            }
            if (session.parms["token"] != token) {
                return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Unauthorized")
            }

            val total = videoFile.length()
            val range = session.headers["range"]
            var start = 0L
            var end = total - 1
            var partial = false
            if (range != null && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").split("-")
                start = parts[0].toLongOrNull() ?: 0L
                if (parts.size > 1 && parts[1].isNotBlank()) {
                    end = minOf(total - 1, parts[1].toLongOrNull() ?: (total - 1))
                }
                partial = true
            }
            val len = (end - start + 1).coerceAtLeast(0L)
            val fis = FileInputStream(videoFile).apply { if (start > 0) skip(start) }
            val resp = newFixedLengthResponse(
                if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                "video/mp4",
                fis,
                len
            )
            resp.addHeader("Accept-Ranges", "bytes")
            resp.addHeader("Cache-Control", "no-store")
            if (partial) resp.addHeader("Content-Range", "bytes $start-$end/$total")
            return resp
        }
    }
}
