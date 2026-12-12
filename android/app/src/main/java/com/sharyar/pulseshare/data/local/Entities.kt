package com.sharyar.pulseshare.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val peerId: String,
    val username: String,
    val displayName: String,
    val ed25519PublicKey: String,
    val x25519PublicKey: String,
    val pairingStatus: String,
    val verifiedFingerprint: String,
    val connectionType: String,
    val activeRouteDetail: String,
    val latencyMs: Int?,
    val qualityScore: Int,
    val lanEndpointsJson: String,
    val lastSeenMs: Long,
    val lastTransitionMessage: String?,
    val lastTransitionAtMs: Long?,
    val isPinned: Boolean,
    val isArchived: Boolean,
    val isMuted: Boolean
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    val senderPeerId: String,
    val senderName: String,
    val msgType: String,
    val body: String,
    val mediaPath: String?,
    val mediaMime: String?,
    val mediaSizeBytes: Long,
    val replyToId: String?,
    val replyPreview: String?,
    val reactionsJson: String,
    val status: String,
    val isIncoming: Boolean,
    val isEdited: Boolean,
    val isDeleted: Boolean,
    val isPinned: Boolean,
    val timestampMs: Long
)

@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val groupId: String,
    val name: String,
    val description: String,
    val creatorPeerId: String,
    val myRole: String,
    val memberPeerIdsJson: String,
    val isMuted: Boolean,
    val isPinned: Boolean,
    val isArchived: Boolean,
    val updatedAtMs: Long
)

@Entity(tableName = "file_transfers")
data class FileTransferEntity(
    @PrimaryKey val transferId: String,
    val peerId: String,
    val peerName: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val sha256: String,
    val direction: String,
    val status: String,
    val transportRoute: String,
    val speedBytesPerSec: Long,
    val updatedAtMs: Long
)

@Entity(tableName = "received_files")
data class ReceivedFileEntity(
    @PrimaryKey val fileId: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String,
    val extension: String,
    val sizeBytes: Long,
    val senderPeerId: String,
    val senderName: String,
    val category: String,
    val sha256: String,
    val receivedAtMs: Long
)

@Entity(tableName = "network_transitions")
data class NetworkTransitionEntity(
    @PrimaryKey val eventId: String,
    val peerId: String,
    val peerName: String,
    val fromRoute: String,
    val toRoute: String,
    val summary: String,
    val latencyMs: Int?,
    val routeDetail: String,
    val timestampMs: Long
)

@Entity(tableName = "call_logs")
data class CallLogEntity(
    @PrimaryKey val callId: String,
    val peerId: String,
    val peerName: String,
    val callType: String,
    val isOutgoing: Boolean,
    val durationSec: Int,
    val iceRoute: String,
    val status: String,
    val timestampMs: Long
)

@Entity(tableName = "offline_outbox")
data class OfflineOutboxEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    val recipientPeerId: String?,
    val groupId: String?,
    val msgType: String,
    val plaintextBody: String,
    val replyToId: String?,
    val retryCount: Int,
    val createdAtMs: Long
)

@Entity(tableName = "backup_history")
data class BackupEntity(
    @PrimaryKey val backupId: String,
    val googleEmail: String,
    val driveFileId: String,
    val checksumSha256: String,
    val sizeBytes: Long,
    val isIncremental: Boolean,
    val includesMedia: Boolean,
    val createdAtMs: Long
)
