package com.sharyar.pulseshare.data.local;

import androidx.annotation.NonNull;
import androidx.room.DatabaseConfiguration;
import androidx.room.InvalidationTracker;
import androidx.room.RoomDatabase;
import androidx.room.RoomOpenHelper;
import androidx.room.migration.AutoMigrationSpec;
import androidx.room.migration.Migration;
import androidx.room.util.DBUtil;
import androidx.room.util.TableInfo;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.sqlite.db.SupportSQLiteOpenHelper;
import java.lang.Class;
import java.lang.Override;
import java.lang.String;
import java.lang.SuppressWarnings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.Generated;

@Generated("androidx.room.RoomProcessor")
@SuppressWarnings({"unchecked", "deprecation"})
public final class PulseDatabase_Impl extends PulseDatabase {
  private volatile ContactDao _contactDao;

  private volatile MessageDao _messageDao;

  private volatile GroupDao _groupDao;

  private volatile FileTransferDao _fileTransferDao;

  private volatile ReceivedFileDao _receivedFileDao;

  private volatile NetworkTransitionDao _networkTransitionDao;

  private volatile CallLogDao _callLogDao;

  private volatile OfflineOutboxDao _offlineOutboxDao;

  private volatile BackupDao _backupDao;

  @Override
  @NonNull
  protected SupportSQLiteOpenHelper createOpenHelper(@NonNull final DatabaseConfiguration config) {
    final SupportSQLiteOpenHelper.Callback _openCallback = new RoomOpenHelper(config, new RoomOpenHelper.Delegate(1) {
      @Override
      public void createAllTables(@NonNull final SupportSQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `contacts` (`peerId` TEXT NOT NULL, `username` TEXT NOT NULL, `displayName` TEXT NOT NULL, `ed25519PublicKey` TEXT NOT NULL, `x25519PublicKey` TEXT NOT NULL, `pairingStatus` TEXT NOT NULL, `verifiedFingerprint` TEXT NOT NULL, `connectionType` TEXT NOT NULL, `activeRouteDetail` TEXT NOT NULL, `latencyMs` INTEGER, `qualityScore` INTEGER NOT NULL, `lanEndpointsJson` TEXT NOT NULL, `lastSeenMs` INTEGER NOT NULL, `lastTransitionMessage` TEXT, `lastTransitionAtMs` INTEGER, `isPinned` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `isMuted` INTEGER NOT NULL, PRIMARY KEY(`peerId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `messages` (`messageId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `senderPeerId` TEXT NOT NULL, `senderName` TEXT NOT NULL, `msgType` TEXT NOT NULL, `body` TEXT NOT NULL, `mediaPath` TEXT, `mediaMime` TEXT, `mediaSizeBytes` INTEGER NOT NULL, `replyToId` TEXT, `replyPreview` TEXT, `reactionsJson` TEXT NOT NULL, `status` TEXT NOT NULL, `isIncoming` INTEGER NOT NULL, `isEdited` INTEGER NOT NULL, `isDeleted` INTEGER NOT NULL, `isPinned` INTEGER NOT NULL, `timestampMs` INTEGER NOT NULL, PRIMARY KEY(`messageId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `groups` (`groupId` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `creatorPeerId` TEXT NOT NULL, `myRole` TEXT NOT NULL, `memberPeerIdsJson` TEXT NOT NULL, `isMuted` INTEGER NOT NULL, `isPinned` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`groupId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `file_transfers` (`transferId` TEXT NOT NULL, `peerId` TEXT NOT NULL, `peerName` TEXT NOT NULL, `fileName` TEXT NOT NULL, `filePath` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `totalBytes` INTEGER NOT NULL, `transferredBytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, `direction` TEXT NOT NULL, `status` TEXT NOT NULL, `transportRoute` TEXT NOT NULL, `speedBytesPerSec` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`transferId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `received_files` (`fileId` TEXT NOT NULL, `fileName` TEXT NOT NULL, `filePath` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `extension` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `senderPeerId` TEXT NOT NULL, `senderName` TEXT NOT NULL, `category` TEXT NOT NULL, `sha256` TEXT NOT NULL, `receivedAtMs` INTEGER NOT NULL, PRIMARY KEY(`fileId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `network_transitions` (`eventId` TEXT NOT NULL, `peerId` TEXT NOT NULL, `peerName` TEXT NOT NULL, `fromRoute` TEXT NOT NULL, `toRoute` TEXT NOT NULL, `summary` TEXT NOT NULL, `latencyMs` INTEGER, `routeDetail` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, PRIMARY KEY(`eventId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `call_logs` (`callId` TEXT NOT NULL, `peerId` TEXT NOT NULL, `peerName` TEXT NOT NULL, `callType` TEXT NOT NULL, `isOutgoing` INTEGER NOT NULL, `durationSec` INTEGER NOT NULL, `iceRoute` TEXT NOT NULL, `status` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, PRIMARY KEY(`callId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `offline_outbox` (`messageId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `recipientPeerId` TEXT, `groupId` TEXT, `msgType` TEXT NOT NULL, `plaintextBody` TEXT NOT NULL, `replyToId` TEXT, `retryCount` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`messageId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS `backup_history` (`backupId` TEXT NOT NULL, `googleEmail` TEXT NOT NULL, `driveFileId` TEXT NOT NULL, `checksumSha256` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `isIncremental` INTEGER NOT NULL, `includesMedia` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`backupId`))");
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)");
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '7ed4561dbbe3cb06deecd0bb5940c340')");
      }

      @Override
      public void dropAllTables(@NonNull final SupportSQLiteDatabase db) {
        db.execSQL("DROP TABLE IF EXISTS `contacts`");
        db.execSQL("DROP TABLE IF EXISTS `messages`");
        db.execSQL("DROP TABLE IF EXISTS `groups`");
        db.execSQL("DROP TABLE IF EXISTS `file_transfers`");
        db.execSQL("DROP TABLE IF EXISTS `received_files`");
        db.execSQL("DROP TABLE IF EXISTS `network_transitions`");
        db.execSQL("DROP TABLE IF EXISTS `call_logs`");
        db.execSQL("DROP TABLE IF EXISTS `offline_outbox`");
        db.execSQL("DROP TABLE IF EXISTS `backup_history`");
        final List<? extends RoomDatabase.Callback> _callbacks = mCallbacks;
        if (_callbacks != null) {
          for (RoomDatabase.Callback _callback : _callbacks) {
            _callback.onDestructiveMigration(db);
          }
        }
      }

      @Override
      public void onCreate(@NonNull final SupportSQLiteDatabase db) {
        final List<? extends RoomDatabase.Callback> _callbacks = mCallbacks;
        if (_callbacks != null) {
          for (RoomDatabase.Callback _callback : _callbacks) {
            _callback.onCreate(db);
          }
        }
      }

      @Override
      public void onOpen(@NonNull final SupportSQLiteDatabase db) {
        mDatabase = db;
        internalInitInvalidationTracker(db);
        final List<? extends RoomDatabase.Callback> _callbacks = mCallbacks;
        if (_callbacks != null) {
          for (RoomDatabase.Callback _callback : _callbacks) {
            _callback.onOpen(db);
          }
        }
      }

      @Override
      public void onPreMigrate(@NonNull final SupportSQLiteDatabase db) {
        DBUtil.dropFtsSyncTriggers(db);
      }

      @Override
      public void onPostMigrate(@NonNull final SupportSQLiteDatabase db) {
      }

      @Override
      @NonNull
      public RoomOpenHelper.ValidationResult onValidateSchema(
          @NonNull final SupportSQLiteDatabase db) {
        final HashMap<String, TableInfo.Column> _columnsContacts = new HashMap<String, TableInfo.Column>(18);
        _columnsContacts.put("peerId", new TableInfo.Column("peerId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("username", new TableInfo.Column("username", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("displayName", new TableInfo.Column("displayName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("ed25519PublicKey", new TableInfo.Column("ed25519PublicKey", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("x25519PublicKey", new TableInfo.Column("x25519PublicKey", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("pairingStatus", new TableInfo.Column("pairingStatus", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("verifiedFingerprint", new TableInfo.Column("verifiedFingerprint", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("connectionType", new TableInfo.Column("connectionType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("activeRouteDetail", new TableInfo.Column("activeRouteDetail", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("latencyMs", new TableInfo.Column("latencyMs", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("qualityScore", new TableInfo.Column("qualityScore", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("lanEndpointsJson", new TableInfo.Column("lanEndpointsJson", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("lastSeenMs", new TableInfo.Column("lastSeenMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("lastTransitionMessage", new TableInfo.Column("lastTransitionMessage", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("lastTransitionAtMs", new TableInfo.Column("lastTransitionAtMs", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("isPinned", new TableInfo.Column("isPinned", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("isArchived", new TableInfo.Column("isArchived", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsContacts.put("isMuted", new TableInfo.Column("isMuted", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysContacts = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesContacts = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoContacts = new TableInfo("contacts", _columnsContacts, _foreignKeysContacts, _indicesContacts);
        final TableInfo _existingContacts = TableInfo.read(db, "contacts");
        if (!_infoContacts.equals(_existingContacts)) {
          return new RoomOpenHelper.ValidationResult(false, "contacts(com.sharyar.pulseshare.data.local.ContactEntity).\n"
                  + " Expected:\n" + _infoContacts + "\n"
                  + " Found:\n" + _existingContacts);
        }
        final HashMap<String, TableInfo.Column> _columnsMessages = new HashMap<String, TableInfo.Column>(18);
        _columnsMessages.put("messageId", new TableInfo.Column("messageId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("conversationId", new TableInfo.Column("conversationId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("senderPeerId", new TableInfo.Column("senderPeerId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("senderName", new TableInfo.Column("senderName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("msgType", new TableInfo.Column("msgType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("body", new TableInfo.Column("body", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("mediaPath", new TableInfo.Column("mediaPath", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("mediaMime", new TableInfo.Column("mediaMime", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("mediaSizeBytes", new TableInfo.Column("mediaSizeBytes", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("replyToId", new TableInfo.Column("replyToId", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("replyPreview", new TableInfo.Column("replyPreview", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("reactionsJson", new TableInfo.Column("reactionsJson", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("status", new TableInfo.Column("status", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("isIncoming", new TableInfo.Column("isIncoming", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("isEdited", new TableInfo.Column("isEdited", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("isDeleted", new TableInfo.Column("isDeleted", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("isPinned", new TableInfo.Column("isPinned", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsMessages.put("timestampMs", new TableInfo.Column("timestampMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysMessages = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesMessages = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoMessages = new TableInfo("messages", _columnsMessages, _foreignKeysMessages, _indicesMessages);
        final TableInfo _existingMessages = TableInfo.read(db, "messages");
        if (!_infoMessages.equals(_existingMessages)) {
          return new RoomOpenHelper.ValidationResult(false, "messages(com.sharyar.pulseshare.data.local.MessageEntity).\n"
                  + " Expected:\n" + _infoMessages + "\n"
                  + " Found:\n" + _existingMessages);
        }
        final HashMap<String, TableInfo.Column> _columnsGroups = new HashMap<String, TableInfo.Column>(10);
        _columnsGroups.put("groupId", new TableInfo.Column("groupId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("name", new TableInfo.Column("name", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("description", new TableInfo.Column("description", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("creatorPeerId", new TableInfo.Column("creatorPeerId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("myRole", new TableInfo.Column("myRole", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("memberPeerIdsJson", new TableInfo.Column("memberPeerIdsJson", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("isMuted", new TableInfo.Column("isMuted", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("isPinned", new TableInfo.Column("isPinned", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("isArchived", new TableInfo.Column("isArchived", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsGroups.put("updatedAtMs", new TableInfo.Column("updatedAtMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysGroups = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesGroups = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoGroups = new TableInfo("groups", _columnsGroups, _foreignKeysGroups, _indicesGroups);
        final TableInfo _existingGroups = TableInfo.read(db, "groups");
        if (!_infoGroups.equals(_existingGroups)) {
          return new RoomOpenHelper.ValidationResult(false, "groups(com.sharyar.pulseshare.data.local.GroupEntity).\n"
                  + " Expected:\n" + _infoGroups + "\n"
                  + " Found:\n" + _existingGroups);
        }
        final HashMap<String, TableInfo.Column> _columnsFileTransfers = new HashMap<String, TableInfo.Column>(14);
        _columnsFileTransfers.put("transferId", new TableInfo.Column("transferId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("peerId", new TableInfo.Column("peerId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("peerName", new TableInfo.Column("peerName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("fileName", new TableInfo.Column("fileName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("filePath", new TableInfo.Column("filePath", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("mimeType", new TableInfo.Column("mimeType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("totalBytes", new TableInfo.Column("totalBytes", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("transferredBytes", new TableInfo.Column("transferredBytes", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("sha256", new TableInfo.Column("sha256", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("direction", new TableInfo.Column("direction", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("status", new TableInfo.Column("status", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("transportRoute", new TableInfo.Column("transportRoute", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("speedBytesPerSec", new TableInfo.Column("speedBytesPerSec", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsFileTransfers.put("updatedAtMs", new TableInfo.Column("updatedAtMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysFileTransfers = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesFileTransfers = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoFileTransfers = new TableInfo("file_transfers", _columnsFileTransfers, _foreignKeysFileTransfers, _indicesFileTransfers);
        final TableInfo _existingFileTransfers = TableInfo.read(db, "file_transfers");
        if (!_infoFileTransfers.equals(_existingFileTransfers)) {
          return new RoomOpenHelper.ValidationResult(false, "file_transfers(com.sharyar.pulseshare.data.local.FileTransferEntity).\n"
                  + " Expected:\n" + _infoFileTransfers + "\n"
                  + " Found:\n" + _existingFileTransfers);
        }
        final HashMap<String, TableInfo.Column> _columnsReceivedFiles = new HashMap<String, TableInfo.Column>(11);
        _columnsReceivedFiles.put("fileId", new TableInfo.Column("fileId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("fileName", new TableInfo.Column("fileName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("filePath", new TableInfo.Column("filePath", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("mimeType", new TableInfo.Column("mimeType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("extension", new TableInfo.Column("extension", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("sizeBytes", new TableInfo.Column("sizeBytes", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("senderPeerId", new TableInfo.Column("senderPeerId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("senderName", new TableInfo.Column("senderName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("category", new TableInfo.Column("category", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("sha256", new TableInfo.Column("sha256", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsReceivedFiles.put("receivedAtMs", new TableInfo.Column("receivedAtMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysReceivedFiles = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesReceivedFiles = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoReceivedFiles = new TableInfo("received_files", _columnsReceivedFiles, _foreignKeysReceivedFiles, _indicesReceivedFiles);
        final TableInfo _existingReceivedFiles = TableInfo.read(db, "received_files");
        if (!_infoReceivedFiles.equals(_existingReceivedFiles)) {
          return new RoomOpenHelper.ValidationResult(false, "received_files(com.sharyar.pulseshare.data.local.ReceivedFileEntity).\n"
                  + " Expected:\n" + _infoReceivedFiles + "\n"
                  + " Found:\n" + _existingReceivedFiles);
        }
        final HashMap<String, TableInfo.Column> _columnsNetworkTransitions = new HashMap<String, TableInfo.Column>(9);
        _columnsNetworkTransitions.put("eventId", new TableInfo.Column("eventId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("peerId", new TableInfo.Column("peerId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("peerName", new TableInfo.Column("peerName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("fromRoute", new TableInfo.Column("fromRoute", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("toRoute", new TableInfo.Column("toRoute", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("summary", new TableInfo.Column("summary", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("latencyMs", new TableInfo.Column("latencyMs", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("routeDetail", new TableInfo.Column("routeDetail", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsNetworkTransitions.put("timestampMs", new TableInfo.Column("timestampMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysNetworkTransitions = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesNetworkTransitions = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoNetworkTransitions = new TableInfo("network_transitions", _columnsNetworkTransitions, _foreignKeysNetworkTransitions, _indicesNetworkTransitions);
        final TableInfo _existingNetworkTransitions = TableInfo.read(db, "network_transitions");
        if (!_infoNetworkTransitions.equals(_existingNetworkTransitions)) {
          return new RoomOpenHelper.ValidationResult(false, "network_transitions(com.sharyar.pulseshare.data.local.NetworkTransitionEntity).\n"
                  + " Expected:\n" + _infoNetworkTransitions + "\n"
                  + " Found:\n" + _existingNetworkTransitions);
        }
        final HashMap<String, TableInfo.Column> _columnsCallLogs = new HashMap<String, TableInfo.Column>(9);
        _columnsCallLogs.put("callId", new TableInfo.Column("callId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("peerId", new TableInfo.Column("peerId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("peerName", new TableInfo.Column("peerName", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("callType", new TableInfo.Column("callType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("isOutgoing", new TableInfo.Column("isOutgoing", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("durationSec", new TableInfo.Column("durationSec", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("iceRoute", new TableInfo.Column("iceRoute", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("status", new TableInfo.Column("status", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsCallLogs.put("timestampMs", new TableInfo.Column("timestampMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysCallLogs = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesCallLogs = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoCallLogs = new TableInfo("call_logs", _columnsCallLogs, _foreignKeysCallLogs, _indicesCallLogs);
        final TableInfo _existingCallLogs = TableInfo.read(db, "call_logs");
        if (!_infoCallLogs.equals(_existingCallLogs)) {
          return new RoomOpenHelper.ValidationResult(false, "call_logs(com.sharyar.pulseshare.data.local.CallLogEntity).\n"
                  + " Expected:\n" + _infoCallLogs + "\n"
                  + " Found:\n" + _existingCallLogs);
        }
        final HashMap<String, TableInfo.Column> _columnsOfflineOutbox = new HashMap<String, TableInfo.Column>(9);
        _columnsOfflineOutbox.put("messageId", new TableInfo.Column("messageId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("conversationId", new TableInfo.Column("conversationId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("recipientPeerId", new TableInfo.Column("recipientPeerId", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("groupId", new TableInfo.Column("groupId", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("msgType", new TableInfo.Column("msgType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("plaintextBody", new TableInfo.Column("plaintextBody", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("replyToId", new TableInfo.Column("replyToId", "TEXT", false, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("retryCount", new TableInfo.Column("retryCount", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsOfflineOutbox.put("createdAtMs", new TableInfo.Column("createdAtMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysOfflineOutbox = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesOfflineOutbox = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoOfflineOutbox = new TableInfo("offline_outbox", _columnsOfflineOutbox, _foreignKeysOfflineOutbox, _indicesOfflineOutbox);
        final TableInfo _existingOfflineOutbox = TableInfo.read(db, "offline_outbox");
        if (!_infoOfflineOutbox.equals(_existingOfflineOutbox)) {
          return new RoomOpenHelper.ValidationResult(false, "offline_outbox(com.sharyar.pulseshare.data.local.OfflineOutboxEntity).\n"
                  + " Expected:\n" + _infoOfflineOutbox + "\n"
                  + " Found:\n" + _existingOfflineOutbox);
        }
        final HashMap<String, TableInfo.Column> _columnsBackupHistory = new HashMap<String, TableInfo.Column>(8);
        _columnsBackupHistory.put("backupId", new TableInfo.Column("backupId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("googleEmail", new TableInfo.Column("googleEmail", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("driveFileId", new TableInfo.Column("driveFileId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("checksumSha256", new TableInfo.Column("checksumSha256", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("sizeBytes", new TableInfo.Column("sizeBytes", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("isIncremental", new TableInfo.Column("isIncremental", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("includesMedia", new TableInfo.Column("includesMedia", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        _columnsBackupHistory.put("createdAtMs", new TableInfo.Column("createdAtMs", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY));
        final HashSet<TableInfo.ForeignKey> _foreignKeysBackupHistory = new HashSet<TableInfo.ForeignKey>(0);
        final HashSet<TableInfo.Index> _indicesBackupHistory = new HashSet<TableInfo.Index>(0);
        final TableInfo _infoBackupHistory = new TableInfo("backup_history", _columnsBackupHistory, _foreignKeysBackupHistory, _indicesBackupHistory);
        final TableInfo _existingBackupHistory = TableInfo.read(db, "backup_history");
        if (!_infoBackupHistory.equals(_existingBackupHistory)) {
          return new RoomOpenHelper.ValidationResult(false, "backup_history(com.sharyar.pulseshare.data.local.BackupEntity).\n"
                  + " Expected:\n" + _infoBackupHistory + "\n"
                  + " Found:\n" + _existingBackupHistory);
        }
        return new RoomOpenHelper.ValidationResult(true, null);
      }
    }, "7ed4561dbbe3cb06deecd0bb5940c340", "a36b4a2156b6f527dd8c93a59192cfcd");
    final SupportSQLiteOpenHelper.Configuration _sqliteConfig = SupportSQLiteOpenHelper.Configuration.builder(config.context).name(config.name).callback(_openCallback).build();
    final SupportSQLiteOpenHelper _helper = config.sqliteOpenHelperFactory.create(_sqliteConfig);
    return _helper;
  }

  @Override
  @NonNull
  protected InvalidationTracker createInvalidationTracker() {
    final HashMap<String, String> _shadowTablesMap = new HashMap<String, String>(0);
    final HashMap<String, Set<String>> _viewTables = new HashMap<String, Set<String>>(0);
    return new InvalidationTracker(this, _shadowTablesMap, _viewTables, "contacts","messages","groups","file_transfers","received_files","network_transitions","call_logs","offline_outbox","backup_history");
  }

  @Override
  public void clearAllTables() {
    super.assertNotMainThread();
    final SupportSQLiteDatabase _db = super.getOpenHelper().getWritableDatabase();
    try {
      super.beginTransaction();
      _db.execSQL("DELETE FROM `contacts`");
      _db.execSQL("DELETE FROM `messages`");
      _db.execSQL("DELETE FROM `groups`");
      _db.execSQL("DELETE FROM `file_transfers`");
      _db.execSQL("DELETE FROM `received_files`");
      _db.execSQL("DELETE FROM `network_transitions`");
      _db.execSQL("DELETE FROM `call_logs`");
      _db.execSQL("DELETE FROM `offline_outbox`");
      _db.execSQL("DELETE FROM `backup_history`");
      super.setTransactionSuccessful();
    } finally {
      super.endTransaction();
      _db.query("PRAGMA wal_checkpoint(FULL)").close();
      if (!_db.inTransaction()) {
        _db.execSQL("VACUUM");
      }
    }
  }

  @Override
  @NonNull
  protected Map<Class<?>, List<Class<?>>> getRequiredTypeConverters() {
    final HashMap<Class<?>, List<Class<?>>> _typeConvertersMap = new HashMap<Class<?>, List<Class<?>>>();
    _typeConvertersMap.put(ContactDao.class, ContactDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(MessageDao.class, MessageDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(GroupDao.class, GroupDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(FileTransferDao.class, FileTransferDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(ReceivedFileDao.class, ReceivedFileDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(NetworkTransitionDao.class, NetworkTransitionDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(CallLogDao.class, CallLogDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(OfflineOutboxDao.class, OfflineOutboxDao_Impl.getRequiredConverters());
    _typeConvertersMap.put(BackupDao.class, BackupDao_Impl.getRequiredConverters());
    return _typeConvertersMap;
  }

  @Override
  @NonNull
  public Set<Class<? extends AutoMigrationSpec>> getRequiredAutoMigrationSpecs() {
    final HashSet<Class<? extends AutoMigrationSpec>> _autoMigrationSpecsSet = new HashSet<Class<? extends AutoMigrationSpec>>();
    return _autoMigrationSpecsSet;
  }

  @Override
  @NonNull
  public List<Migration> getAutoMigrations(
      @NonNull final Map<Class<? extends AutoMigrationSpec>, AutoMigrationSpec> autoMigrationSpecs) {
    final List<Migration> _autoMigrations = new ArrayList<Migration>();
    return _autoMigrations;
  }

  @Override
  public ContactDao contactDao() {
    if (_contactDao != null) {
      return _contactDao;
    } else {
      synchronized(this) {
        if(_contactDao == null) {
          _contactDao = new ContactDao_Impl(this);
        }
        return _contactDao;
      }
    }
  }

  @Override
  public MessageDao messageDao() {
    if (_messageDao != null) {
      return _messageDao;
    } else {
      synchronized(this) {
        if(_messageDao == null) {
          _messageDao = new MessageDao_Impl(this);
        }
        return _messageDao;
      }
    }
  }

  @Override
  public GroupDao groupDao() {
    if (_groupDao != null) {
      return _groupDao;
    } else {
      synchronized(this) {
        if(_groupDao == null) {
          _groupDao = new GroupDao_Impl(this);
        }
        return _groupDao;
      }
    }
  }

  @Override
  public FileTransferDao fileTransferDao() {
    if (_fileTransferDao != null) {
      return _fileTransferDao;
    } else {
      synchronized(this) {
        if(_fileTransferDao == null) {
          _fileTransferDao = new FileTransferDao_Impl(this);
        }
        return _fileTransferDao;
      }
    }
  }

  @Override
  public ReceivedFileDao receivedFileDao() {
    if (_receivedFileDao != null) {
      return _receivedFileDao;
    } else {
      synchronized(this) {
        if(_receivedFileDao == null) {
          _receivedFileDao = new ReceivedFileDao_Impl(this);
        }
        return _receivedFileDao;
      }
    }
  }

  @Override
  public NetworkTransitionDao networkTransitionDao() {
    if (_networkTransitionDao != null) {
      return _networkTransitionDao;
    } else {
      synchronized(this) {
        if(_networkTransitionDao == null) {
          _networkTransitionDao = new NetworkTransitionDao_Impl(this);
        }
        return _networkTransitionDao;
      }
    }
  }

  @Override
  public CallLogDao callLogDao() {
    if (_callLogDao != null) {
      return _callLogDao;
    } else {
      synchronized(this) {
        if(_callLogDao == null) {
          _callLogDao = new CallLogDao_Impl(this);
        }
        return _callLogDao;
      }
    }
  }

  @Override
  public OfflineOutboxDao offlineOutboxDao() {
    if (_offlineOutboxDao != null) {
      return _offlineOutboxDao;
    } else {
      synchronized(this) {
        if(_offlineOutboxDao == null) {
          _offlineOutboxDao = new OfflineOutboxDao_Impl(this);
        }
        return _offlineOutboxDao;
      }
    }
  }

  @Override
  public BackupDao backupDao() {
    if (_backupDao != null) {
      return _backupDao;
    } else {
      synchronized(this) {
        if(_backupDao == null) {
          _backupDao = new BackupDao_Impl(this);
        }
        return _backupDao;
      }
    }
  }
}
