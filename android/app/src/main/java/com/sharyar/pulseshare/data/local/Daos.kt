package com.sharyar.pulseshare.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY isPinned DESC, lastSeenMs DESC")
    fun observeAll(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts")
    suspend fun getAllOnce(): List<ContactEntity>

    @Query("SELECT * FROM contacts WHERE peerId = :peerId LIMIT 1")
    suspend fun getById(peerId: String): ContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: ContactEntity)

    @Query("DELETE FROM contacts WHERE peerId = :peerId")
    suspend fun deleteById(peerId: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestampMs ASC")
    fun observeConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages WHERE isIncoming = 1 AND status != 'READ' AND isDeleted = 0")
    fun observeUnreadIncomingCount(): Flow<Int>

    @Query("SELECT * FROM messages ORDER BY timestampMs ASC")
    suspend fun getAllOnce(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentByConversation(conversationId: String, limit: Int = 50): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND body LIKE '%' || :query || '%' AND isDeleted = 0 ORDER BY timestampMs DESC")
    suspend fun searchInConversation(conversationId: String, query: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE messageId = :messageId LIMIT 1")
    suspend fun getById(messageId: String): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET status = :status WHERE messageId = :messageId AND status != 'READ'")
    suspend fun updateStatus(messageId: String, status: String)

    @Query("UPDATE messages SET status = 'READ' WHERE conversationId = :conversationId AND isIncoming = 1 AND status != 'READ'")
    suspend fun markIncomingAsRead(conversationId: String)

    @Query("SELECT messageId FROM messages WHERE conversationId = :conversationId AND isIncoming = 1 AND status != 'READ'")
    suspend fun getUnreadIncomingIds(conversationId: String): List<String>

    @Query("UPDATE messages SET body = :newBody, isEdited = 1 WHERE messageId = :messageId")
    suspend fun editMessage(messageId: String, newBody: String)

    @Query("UPDATE messages SET body = '[Message deleted]', isDeleted = 1 WHERE messageId = :messageId")
    suspend fun softDelete(messageId: String)

    @Query("DELETE FROM messages WHERE messageId = :messageId")
    suspend fun deleteById(messageId: String)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId")
    suspend fun getAllForConversationOnce(conversationId: String): List<MessageEntity>

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("UPDATE messages SET isPinned = :pinned WHERE messageId = :messageId")
    suspend fun setPinned(messageId: String, pinned: Boolean)

    @Query("UPDATE messages SET reactionsJson = :reactionsJson WHERE messageId = :messageId")
    suspend fun updateReactions(messageId: String, reactionsJson: String)
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM groups ORDER BY isPinned DESC, updatedAtMs DESC")
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups")
    suspend fun getAllOnce(): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE groupId = :groupId LIMIT 1")
    suspend fun getById(groupId: String): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: GroupEntity)

    @Query("DELETE FROM groups WHERE groupId = :groupId")
    suspend fun deleteById(groupId: String)
}

@Dao
interface FileTransferDao {
    @Query("SELECT * FROM file_transfers ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<FileTransferEntity>>

    @Query("SELECT * FROM file_transfers ORDER BY updatedAtMs ASC")
    suspend fun getAll(): List<FileTransferEntity>

    @Query("SELECT * FROM file_transfers WHERE peerId = :peerId AND direction = 'OUTGOING' AND (status = 'PENDING' OR status = 'TRANSFERRING') ORDER BY updatedAtMs ASC")
    suspend fun getPendingForPeer(peerId: String): List<FileTransferEntity>

    @Query("SELECT DISTINCT peerId FROM file_transfers WHERE direction = 'OUTGOING' AND (status = 'PENDING' OR status = 'TRANSFERRING')")
    suspend fun getPendingPeerIds(): List<String>

    @Query("SELECT * FROM file_transfers WHERE transferId = :id LIMIT 1")
    suspend fun getById(id: String): FileTransferEntity?

    @Query("UPDATE file_transfers SET transferredBytes = :transferred, speedBytesPerSec = :speed, updatedAtMs = :now WHERE transferId = :id")
    suspend fun updateProgress(id: String, transferred: Long, speed: Long, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: FileTransferEntity)
}

@Dao
interface ReceivedFileDao {
    @Query("SELECT * FROM received_files ORDER BY receivedAtMs DESC")
    fun observeAll(): Flow<List<ReceivedFileEntity>>

    @Query("SELECT * FROM received_files WHERE fileId = :id LIMIT 1")
    suspend fun getById(id: String): ReceivedFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ReceivedFileEntity)

    @Query("SELECT * FROM received_files")
    suspend fun getAll(): List<ReceivedFileEntity>

    @Query("DELETE FROM received_files WHERE fileId = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM received_files")
    suspend fun deleteAll()
}

@Dao
interface NetworkTransitionDao {
    @Query("SELECT * FROM network_transitions ORDER BY timestampMs DESC LIMIT 100")
    fun observeRecent(): Flow<List<NetworkTransitionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: NetworkTransitionEntity)

    @Query("DELETE FROM network_transitions WHERE summary LIKE '%Direct P2P to WAN%' OR summary LIKE '%WAN to Direct P2P%' OR fromRoute = toRoute")
    suspend fun pruneWanFlaps()
}

@Dao
interface CallLogDao {
    @Query("SELECT * FROM call_logs ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<CallLogEntity>>

    @Query("SELECT * FROM call_logs ORDER BY timestampMs DESC")
    suspend fun getAllOnce(): List<CallLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: CallLogEntity)
}

@Dao
interface OfflineOutboxDao {
    @Query("SELECT * FROM offline_outbox ORDER BY createdAtMs ASC")
    suspend fun getAllPending(): List<OfflineOutboxEntity>

    @Query("SELECT COUNT(*) FROM offline_outbox")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: OfflineOutboxEntity)

    @Query("DELETE FROM offline_outbox WHERE messageId = :messageId")
    suspend fun remove(messageId: String)
}

@Dao
interface BackupDao {
    @Query("SELECT * FROM backup_history ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<BackupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BackupEntity)
}
