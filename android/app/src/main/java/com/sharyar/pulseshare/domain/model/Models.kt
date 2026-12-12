package com.sharyar.pulseshare.domain.model

import kotlinx.serialization.Serializable

enum class NetworkMode(
    val label: String,
    val shortLabel: String,
    val speedRating: String,
    val technicalSummary: String,
    val supportedFeatures: List<String>,
    val physicalRestrictions: List<String>
) {
    AUTO(
        label = "Auto (Smart Multi-Transport)",
        shortLabel = "AUTO",
        speedRating = "Adaptive (50–300 Mbps Wi-Fi / ~250 KB/s BT)",
        technicalSummary = "Intelligent priority failover: Hotspot (Ultra-Fast) → Wi-Fi LAN → WebRTC Direct P2P → Bluetooth RFCOMM (Zero-Data) → Global WAN Relay. Never disconnects.",
        supportedFeatures = listOf(
            "Automatic zero-config network routing",
            "Seamless handover between Wi-Fi and Bluetooth",
            "Auto internet reconnection via encrypted TLS relay",
            "Adaptive speed selection"
        ),
        physicalRestrictions = listOf(
            "Fails over to lower-bandwidth channels if Wi-Fi signal drops"
        )
    ),
    HOTSPOT(
        label = "Mobile Hotspot (Direct Wi-Fi AP)",
        shortLabel = "HOTSPOT",
        speedRating = "100–450 Mbps (Gigabit Wi-Fi 5/6)",
        technicalSummary = "Direct phone-to-phone local Wi-Fi access point without needing an external router or mobile data.",
        supportedFeatures = listOf(
            "Ultra high-speed file transfer (GBs in seconds)",
            "HD 1080p 60fps video calls & low-latency audio",
            "Realtime 60fps screen sharing",
            "Zero cellular data / Zero internet cost"
        ),
        physicalRestrictions = listOf(
            "Requires peer to connect to sender's Wi-Fi Hotspot SSID",
            "Operating range: ~50–100 meters"
        )
    ),
    LAN(
        label = "Wi-Fi LAN (Local Router)",
        shortLabel = "LAN",
        speedRating = "50–300 Mbps",
        technicalSummary = "Peer-to-peer over shared home, office, or campus Wi-Fi network without passing through external servers.",
        supportedFeatures = listOf(
            "High-speed local media & file transfers",
            "HD audio & video calling",
            "Sub-5ms local network ping",
            "Zero cloud data leaks (E2EE direct socket)"
        ),
        physicalRestrictions = listOf(
            "Both devices must be on the same Wi-Fi router / subnet",
            "Some guest Wi-Fi networks block client-to-client traffic (client isolation)"
        )
    ),
    BLUETOOTH(
        label = "Bluetooth Direct (Zero-Infrastructure RF)",
        shortLabel = "BLUETOOTH",
        speedRating = "~150–350 KB/s (Bluetooth BR/EDR RFCOMM)",
        technicalSummary = "Completely independent hardware radio channel that operates with NO Wi-Fi, NO mobile data, and NO internet towers.",
        supportedFeatures = listOf(
            "100% Offline end-to-end encrypted text messages",
            "Live GPS location coordinates & proximity tracking",
            "Voice notes (compressed Opus / AAC)",
            "Document, contact, and photo transfers (chunked streaming)",
            "Auto Wi-Fi Hotspot Handshake to upgrade to 300 Mbps"
        ),
        physicalRestrictions = listOf(
            "Physical radio bandwidth limit: ~2 Mbps raw (cannot stream uncompressed HD video calls directly over RFCOMM; use Wi-Fi Handshake for video)",
            "Physical range: ~10–30 meters (Class 2 Bluetooth)"
        )
    ),
    WAN(
        label = "WAN / Cellular Internet (Global)",
        shortLabel = "WAN",
        speedRating = "5–100 Mbps (depends on 4G/5G/Broadband)",
        technicalSummary = "Worldwide connectivity via multi-broker MQTT TLS relay, zero-config port-443 tunnel, and WebRTC STUN/TURN hole punching.",
        supportedFeatures = listOf(
            "Worldwide communication across any distance",
            "Background push notifications & lock-screen delivery",
            "Direct P2P WebRTC data channels",
            "Works across different cellular carriers (Jazz, Telenor, Zong, Jio, Airtel, Verizon)"
        ),
        physicalRestrictions = listOf(
            "Requires active cellular data or internet connection",
            "Carrier symmetric CGNAT may require TURN relay for media"
        )
    )
}

enum class ConnectionType(val label: String, val priority: Int) {
    HOTSPOT("Hotspot", 1),
    LAN("LAN", 2),
    DIRECT_P2P("Direct P2P", 3),
    WAN("WAN", 4),
    RELAY("Relay", 5),
    BLUETOOTH("Bluetooth", 6),
    CONNECTING("Connecting", 7),
    RECONNECTING("Reconnecting", 8),
    FAILED("Failed", 9),
    OFFLINE("Offline", 10)
}

enum class PairingStatus {
    PENDING, PENDING_INCOMING, PENDING_OUTBOUND, APPROVED, REVOKED, BLOCKED
}

enum class MessageType {
    TEXT, IMAGE, VIDEO, DOCUMENT, AUDIO, VOICE, STICKER, GIF, LOCATION, TEMP_VIDEO, SCREEN_SHARE
}

enum class MessageStatus {
    SENDING, QUEUED, SENT, DELIVERED, READ, FAILED
}

enum class TransferDirection {
    INCOMING, OUTGOING
}

enum class TransferStatus {
    PENDING, TRANSFERRING, PAUSED, COMPLETED, FAILED, CANCELLED
}

enum class FileCategory(val displayName: String) {
    IMAGES("Images"),
    VIDEOS("Videos"),
    DOCUMENTS("Documents"),
    AUDIO("Audio"),
    ARCHIVES("Archives"),
    APPLICATIONS("Apps (APK)"),
    OTHER("Other")
}

enum class CallType {
    AUDIO, VIDEO, SCREEN_SHARE
}

enum class CallState {
    IDLE, OUTGOING_CALLING, OUTGOING_RINGING, INCOMING_RINGING, CONNECTING, CONNECTED, RECONNECTING, ENDED
}

@Serializable
data class UserProfile(
    val peerId: String,
    val username: String,
    val displayName: String,
    val bio: String = "",
    val ed25519PublicKey: String,
    val x25519PublicKey: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class Contact(
    val peerId: String,
    val username: String,
    val displayName: String,
    val ed25519PublicKey: String,
    val x25519PublicKey: String,
    val pairingStatus: PairingStatus,
    val verifiedFingerprint: String,
    val connectionType: ConnectionType = ConnectionType.OFFLINE,
    val activeRouteDetail: String = "No active route",
    val latencyMs: Int? = null,
    val qualityScore: Int = 0,
    val lanEndpoints: List<String> = emptyList(),
    val lastSeenMs: Long = System.currentTimeMillis(),
    val lastTransitionMessage: String? = null,
    val lastTransitionAtMs: Long? = null,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false
)

data class ChatMessage(
    val messageId: String,
    val conversationId: String,
    val senderPeerId: String,
    val senderName: String,
    val msgType: MessageType,
    val body: String,
    val mediaPath: String? = null,
    val mediaMime: String? = null,
    val mediaSizeBytes: Long = 0,
    val replyToId: String? = null,
    val replyPreview: String? = null,
    val reactionsJson: String = "{}",
    val status: MessageStatus = MessageStatus.SENT,
    val isIncoming: Boolean = false,
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false,
    val isPinned: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class GroupInfo(
    val groupId: String,
    val name: String,
    val description: String,
    val creatorPeerId: String,
    val myRole: String,
    val memberPeerIds: List<String>,
    val isMuted: Boolean = false,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class FileTransferItem(
    val transferId: String,
    val peerId: String,
    val peerName: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val sha256: String,
    val direction: TransferDirection,
    val status: TransferStatus,
    val transportRoute: ConnectionType,
    val speedBytesPerSec: Long = 0,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class ReceivedFileItem(
    val fileId: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String,
    val extension: String,
    val sizeBytes: Long,
    val senderPeerId: String,
    val senderName: String,
    val category: FileCategory,
    val sha256: String,
    val receivedAtMs: Long = System.currentTimeMillis()
)

data class NetworkTransitionRecord(
    val eventId: String,
    val peerId: String,
    val peerName: String,
    val fromRoute: ConnectionType,
    val toRoute: ConnectionType,
    val summary: String,
    val latencyMs: Int?,
    val routeDetail: String,
    val timestampMs: Long
)

data class CallLogEntry(
    val callId: String,
    val peerId: String,
    val peerName: String,
    val callType: CallType,
    val isOutgoing: Boolean,
    val durationSec: Int,
    val iceRoute: String,
    val status: String,
    val timestampMs: Long
)

data class LiveLocationUpdate(
    val peerId: String,
    val peerName: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val expiresAtMs: Long,
    val updatedAtMs: Long,
    val active: Boolean
)

data class TempVideoSession(
    val sessionId: String,
    val ownerPeerId: String,
    val recipientPeerId: String,
    val title: String,
    val localVideoPath: String?,
    val streamUrl: String?,
    val accessToken: String,
    val expiresAtMs: Long,
    val revoked: Boolean = false,
    val isHost: Boolean = true
)

data class HotspotShareState(
    val active: Boolean = false,
    val serverUrl: String = "",
    val lanUrls: List<String> = emptyList(),
    val hotspotUrl: String = "",
    val publicUrl: String = "",
    val publicUploadBusy: Boolean = false,
    val publicUploadError: String? = null,
    val publicCommUrl: String = "",
    val publicCommBusy: Boolean = false,
    val qrPayload: String = "",
    val apkSha256: String = "",
    val signingCertSha256: String = "",
    val apkSizeBytes: Long = 0L,
    val activeDownloads: Int = 0,
    val completedDownloads: Int = 0,
    val recentClients: List<String> = emptyList(),
    val securityPin: String = ""
)

data class DualShareLinks(
    val fileName: String,
    val localUrls: List<String>,
    val primaryLocalUrl: String,
    val publicUrl: String?,
    val publicError: String? = null
)

data class BackupEntry(
    val backupId: String,
    val googleEmail: String,
    val driveFileId: String,
    val checksumSha256: String,
    val sizeBytes: Long,
    val isIncremental: Boolean,
    val includesMedia: Boolean,
    val createdAtMs: Long
)
