package com.sharyar.pulseshare.data.remote

import com.sharyar.pulseshare.crypto.CryptoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

@Serializable
data class IceServerConfig(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null
)

data class InviteCreationResult(
    val inviteId: String,
    val manualCode: String,
    val inviteToken: String,
    val inviteLink: String,
    val qrPayload: String,
    val expiresAt: String
)

data class RemotePeerInfo(
    val peerId: String,
    val username: String,
    val displayName: String,
    val ed25519PublicKey: String,
    val x25519PublicKey: String,
    val online: Boolean,
    val networkType: String,
    val lanEndpoints: List<String>
)

class BackendApiClient(
    private val crypto: CryptoManager,
    private val baseUrlProvider: suspend () -> String
) {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val jsonParser = Json { ignoreUnknownKeys = true }

    private fun validateEndpointSecurity(baseUrl: String) {
        if (baseUrl.isBlank()) throw IllegalStateException("No custom signaling server configured")
        val uri = URI(baseUrl)
        val host = uri.host ?: throw IllegalArgumentException("Invalid signaling URL")
        val isLocal = host == "localhost" ||
            host == "127.0.0.1" ||
            host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            host.startsWith("172.")
        if (!isLocal && uri.scheme != "https") {
            throw SecurityException("Public signaling servers must use HTTPS/TLS")
        }
    }

    suspend fun healthCheck(): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrlProvider()
            validateEndpointSecurity(base)
            val req = Request.Builder().url("$base/health").get().build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        }
    }

    suspend fun registerIdentity(username: String, displayName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = baseUrlProvider()
                validateEndpointSecurity(base)
                val id = crypto.getOrCreateIdentity()
                val sig = crypto.signUtf8("REGISTER:${id.peerId}:$username")
                val body = JSONObject().apply {
                    put("username", username)
                    put("displayName", displayName)
                    put("ed25519PublicKey", id.ed25519PublicKeyB64)
                    put("x25519PublicKey", id.x25519PublicKeyB64)
                    put("deviceId", "android-primary")
                    put("signatureB64", sig)
                }
                val req = Request.Builder()
                    .url("$base/api/v1/auth/register")
                    .post(body.toString().toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("Register failed (${resp.code}): $raw")
                    val obj = JSONObject(raw)
                    val token = obj.getString("token")
                    crypto.saveAuthToken(token)
                    token
                }
            }
        }

    suspend fun authenticateWithChallenge(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrlProvider()
            validateEndpointSecurity(base)
            val id = crypto.getOrCreateIdentity()
            val chReq = Request.Builder()
                .url("$base/api/v1/auth/challenge")
                .post(JSONObject().put("peerId", id.peerId).toString().toRequestBody(jsonMedia))
                .build()
            val (challengeId, nonceB64) = httpClient.newCall(chReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Challenge failed (${resp.code}): $raw")
                val obj = JSONObject(raw)
                obj.getString("challengeId") to obj.getString("nonceB64")
            }

            val sig = crypto.signUtf8("AUTH:$challengeId:$nonceB64")
            val verReq = Request.Builder()
                .url("$base/api/v1/auth/verify")
                .post(
                    JSONObject()
                        .put("challengeId", challengeId)
                        .put("peerId", id.peerId)
                        .put("deviceId", "android-primary")
                        .put("signatureB64", sig)
                        .toString()
                        .toRequestBody(jsonMedia)
                )
                .build()
            httpClient.newCall(verReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Verify failed (${resp.code}): $raw")
                val token = JSONObject(raw).getString("token")
                crypto.saveAuthToken(token)
                token
            }
        }
    }

    private suspend fun authorizedRequest(
        path: String,
        method: String = "GET",
        jsonBody: JSONObject? = null
    ): JSONObject {
        val base = baseUrlProvider()
        validateEndpointSecurity(base)
        var token = crypto.getAuthToken() ?: authenticateWithChallenge().getOrThrow()

        fun buildReq(t: String): Request {
            val b = Request.Builder()
                .url("$base$path")
                .header("Authorization", "Bearer $t")
            when (method) {
                "GET" -> b.get()
                "POST" -> b.post((jsonBody?.toString() ?: "{}").toRequestBody(jsonMedia))
                "PATCH" -> b.patch((jsonBody?.toString() ?: "{}").toRequestBody(jsonMedia))
                "PUT" -> b.put((jsonBody?.toString() ?: "{}").toRequestBody(jsonMedia))
                "DELETE" -> b.delete()
            }
            return b.build()
        }

        httpClient.newCall(buildReq(token)).execute().use { resp ->
            if (resp.code == 401) {
                token = authenticateWithChallenge().getOrThrow()
                httpClient.newCall(buildReq(token)).execute().use { retryResp ->
                    val raw = retryResp.body?.string().orEmpty()
                    if (!retryResp.isSuccessful) error("API $path failed (${retryResp.code}): $raw")
                    return if (raw.isBlank()) JSONObject() else JSONObject(raw)
                }
            }
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("API $path failed (${resp.code}): $raw")
            return if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    suspend fun getIceServers(): Result<List<IceServerConfig>> = withContext(Dispatchers.IO) {
        if (baseUrlProvider().isBlank()) return@withContext Result.success(emptyList())
        runCatching {
            val obj = authorizedRequest("/api/v1/peers/ice-servers")
            val arr = obj.getJSONArray("iceServers")
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val urlsArr = item.getJSONArray("urls")
                    val urls = (0 until urlsArr.length()).map { urlsArr.getString(it) }
                    add(
                        IceServerConfig(
                            urls = urls,
                            username = item.optString("username").takeIf { it.isNotBlank() },
                            credential = item.optString("credential").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }
    }

    suspend fun discoverPeer(query: String): Result<RemotePeerInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val obj = authorizedRequest("/api/v1/peers/${query.trim()}")
            val presence = obj.optJSONObject("presence")
            val eps = mutableListOf<String>()
            val epArr = presence?.optJSONArray("lanEndpoints")
            if (epArr != null) {
                for (i in 0 until epArr.length()) eps.add(epArr.getString(i))
            }
            RemotePeerInfo(
                peerId = obj.getString("peer_id"),
                username = obj.getString("username"),
                displayName = obj.getString("display_name"),
                ed25519PublicKey = obj.getString("ed25519_public_key"),
                x25519PublicKey = obj.getString("x25519_public_key"),
                online = presence?.optBoolean("online") ?: false,
                networkType = presence?.optString("networkType") ?: "OFFLINE",
                lanEndpoints = eps
            )
        }
    }

    suspend fun createPairingInvite(expiresInMinutes: Int = 60, maxUses: Int = 5): Result<InviteCreationResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val obj = authorizedRequest(
                    "/api/v1/pairings/invites",
                    "POST",
                    JSONObject().put("expiresInMinutes", expiresInMinutes).put("maxUses", maxUses)
                )
                InviteCreationResult(
                    inviteId = obj.getString("inviteId"),
                    manualCode = obj.getString("manualCode"),
                    inviteToken = obj.getString("inviteToken"),
                    inviteLink = obj.getString("inviteLink"),
                    qrPayload = obj.getString("qrPayload"),
                    expiresAt = obj.getString("expiresAt")
                )
            }
        }

    suspend fun acceptPairing(
        targetPeerId: String? = null,
        inviteToken: String? = null,
        manualCode: String? = null
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                targetPeerId?.let { put("targetPeerId", it) }
                inviteToken?.let { put("inviteToken", it) }
                manualCode?.let { put("manualCode", it) }
            }
            authorizedRequest("/api/v1/pairings/accept", "POST", body)
        }
    }

    suspend fun approvePairing(targetPeerId: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/pairings/$targetPeerId/approve", "POST") }
    }

    suspend fun revokePairing(targetPeerId: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/pairings/$targetPeerId/revoke", "POST") }
    }

    suspend fun blockPairing(targetPeerId: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/pairings/$targetPeerId/block", "POST") }
    }

    suspend fun fetchPairings(): Result<JSONArray> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/pairings").getJSONArray("pairings") }
    }

    suspend fun sendMessageEnvelope(
        messageId: String,
        conversationId: String,
        recipientPeerId: String?,
        groupId: String?,
        msgType: String,
        ciphertextB64: String,
        nonceB64: String,
        replyToId: String? = null
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("messageId", messageId)
                put("conversationId", conversationId)
                recipientPeerId?.let { put("recipientPeerId", it) }
                groupId?.let { put("groupId", it) }
                put("msgType", msgType)
                put("ciphertextB64", ciphertextB64)
                put("nonceB64", nonceB64)
                replyToId?.let { put("replyToId", it) }
            }
            authorizedRequest("/api/v1/messages/send", "POST", body)
        }
    }

    suspend fun fetchPendingMessages(): Result<JSONArray> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/messages/pending").getJSONArray("messages") }
    }

    suspend fun ackMessages(messageIds: List<String>, ackType: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                authorizedRequest(
                    "/api/v1/messages/ack",
                    "POST",
                    JSONObject().put("messageIds", JSONArray(messageIds)).put("ackType", ackType)
                )
                Unit
            }
        }

    suspend fun createGroup(name: String, description: String, memberIds: List<String>): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                authorizedRequest(
                    "/api/v1/groups",
                    "POST",
                    JSONObject()
                        .put("name", name)
                        .put("description", description)
                        .put("memberPeerIds", JSONArray(memberIds))
                )
            }
        }

    suspend fun fetchGroups(): Result<JSONArray> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/groups").getJSONArray("groups") }
    }

    suspend fun reportNetworkTransition(
        fromRoute: String,
        toRoute: String,
        latencyMs: Int?,
        qualityScore: Int,
        endpointHint: String?,
        lanEndpoints: List<String>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().apply {
                put("fromRoute", fromRoute)
                put("toRoute", toRoute)
                latencyMs?.let { put("latencyMs", it) }
                put("qualityScore", qualityScore)
                endpointHint?.let { put("endpointHint", it) }
                put("lanEndpoints", JSONArray(lanEndpoints))
            }
            authorizedRequest("/api/v1/network/transition", "POST", body)
            Unit
        }
    }

    suspend fun registerBackupMetadata(
        googleAccountSub: String,
        driveFileId: String,
        checksumSha256: String,
        sizeBytes: Long,
        isIncremental: Boolean,
        manifest: JSONObject
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val res = authorizedRequest(
                "/api/v1/backups",
                "POST",
                JSONObject()
                    .put("googleAccountSub", googleAccountSub)
                    .put("driveFileId", driveFileId)
                    .put("checksumSha256", checksumSha256)
                    .put("sizeBytes", sizeBytes)
                    .put("isIncremental", isIncremental)
                    .put("manifest", manifest)
            )
            res.getString("backupId")
        }
    }

    suspend fun fetchBackupHistory(): Result<JSONArray> = withContext(Dispatchers.IO) {
        runCatching { authorizedRequest("/api/v1/backups").getJSONArray("backups") }
    }
}
