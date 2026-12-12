package com.sharyar.pulseshare.data.local;

import android.database.Cursor;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.CoroutinesRoom;
import androidx.room.EntityInsertionAdapter;
import androidx.room.RoomDatabase;
import androidx.room.RoomSQLiteQuery;
import androidx.room.SharedSQLiteStatement;
import androidx.room.util.CursorUtil;
import androidx.room.util.DBUtil;
import androidx.sqlite.db.SupportSQLiteStatement;
import java.lang.Class;
import java.lang.Exception;
import java.lang.Integer;
import java.lang.Object;
import java.lang.Override;
import java.lang.String;
import java.lang.SuppressWarnings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import javax.annotation.processing.Generated;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.flow.Flow;

@Generated("androidx.room.RoomProcessor")
@SuppressWarnings({"unchecked", "deprecation"})
public final class MessageDao_Impl implements MessageDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<MessageEntity> __insertionAdapterOfMessageEntity;

  private final SharedSQLiteStatement __preparedStmtOfUpdateStatus;

  private final SharedSQLiteStatement __preparedStmtOfMarkIncomingAsRead;

  private final SharedSQLiteStatement __preparedStmtOfEditMessage;

  private final SharedSQLiteStatement __preparedStmtOfSoftDelete;

  private final SharedSQLiteStatement __preparedStmtOfDeleteById;

  private final SharedSQLiteStatement __preparedStmtOfDeleteConversation;

  private final SharedSQLiteStatement __preparedStmtOfSetPinned;

  private final SharedSQLiteStatement __preparedStmtOfUpdateReactions;

  public MessageDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfMessageEntity = new EntityInsertionAdapter<MessageEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR REPLACE INTO `messages` (`messageId`,`conversationId`,`senderPeerId`,`senderName`,`msgType`,`body`,`mediaPath`,`mediaMime`,`mediaSizeBytes`,`replyToId`,`replyPreview`,`reactionsJson`,`status`,`isIncoming`,`isEdited`,`isDeleted`,`isPinned`,`timestampMs`) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final MessageEntity entity) {
        statement.bindString(1, entity.getMessageId());
        statement.bindString(2, entity.getConversationId());
        statement.bindString(3, entity.getSenderPeerId());
        statement.bindString(4, entity.getSenderName());
        statement.bindString(5, entity.getMsgType());
        statement.bindString(6, entity.getBody());
        if (entity.getMediaPath() == null) {
          statement.bindNull(7);
        } else {
          statement.bindString(7, entity.getMediaPath());
        }
        if (entity.getMediaMime() == null) {
          statement.bindNull(8);
        } else {
          statement.bindString(8, entity.getMediaMime());
        }
        statement.bindLong(9, entity.getMediaSizeBytes());
        if (entity.getReplyToId() == null) {
          statement.bindNull(10);
        } else {
          statement.bindString(10, entity.getReplyToId());
        }
        if (entity.getReplyPreview() == null) {
          statement.bindNull(11);
        } else {
          statement.bindString(11, entity.getReplyPreview());
        }
        statement.bindString(12, entity.getReactionsJson());
        statement.bindString(13, entity.getStatus());
        final int _tmp = entity.isIncoming() ? 1 : 0;
        statement.bindLong(14, _tmp);
        final int _tmp_1 = entity.isEdited() ? 1 : 0;
        statement.bindLong(15, _tmp_1);
        final int _tmp_2 = entity.isDeleted() ? 1 : 0;
        statement.bindLong(16, _tmp_2);
        final int _tmp_3 = entity.isPinned() ? 1 : 0;
        statement.bindLong(17, _tmp_3);
        statement.bindLong(18, entity.getTimestampMs());
      }
    };
    this.__preparedStmtOfUpdateStatus = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE messages SET status = ? WHERE messageId = ? AND status != 'READ'";
        return _query;
      }
    };
    this.__preparedStmtOfMarkIncomingAsRead = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE messages SET status = 'READ' WHERE conversationId = ? AND isIncoming = 1 AND status != 'READ'";
        return _query;
      }
    };
    this.__preparedStmtOfEditMessage = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE messages SET body = ?, isEdited = 1 WHERE messageId = ?";
        return _query;
      }
    };
    this.__preparedStmtOfSoftDelete = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE messages SET body = '[Message deleted]', isDeleted = 1 WHERE messageId = ?";
        return _query;
      }
    };
    this.__preparedStmtOfDeleteById = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM messages WHERE messageId = ?";
        return _query;
      }
    };
    this.__preparedStmtOfDeleteConversation = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM messages WHERE conversationId = ?";
        return _query;
      }
    };
    this.__preparedStmtOfSetPinned = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE messages SET isPinned = ? WHERE messageId = ?";
        return _query;
      }
    };
    this.__preparedStmtOfUpdateReactions = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE messages SET reactionsJson = ? WHERE messageId = ?";
        return _query;
      }
    };
  }

  @Override
  public Object upsert(final MessageEntity message, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfMessageEntity.insert(message);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object updateStatus(final String messageId, final String status,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfUpdateStatus.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, status);
        _argIndex = 2;
        _stmt.bindString(_argIndex, messageId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfUpdateStatus.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object markIncomingAsRead(final String conversationId,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfMarkIncomingAsRead.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, conversationId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfMarkIncomingAsRead.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object editMessage(final String messageId, final String newBody,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfEditMessage.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, newBody);
        _argIndex = 2;
        _stmt.bindString(_argIndex, messageId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfEditMessage.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object softDelete(final String messageId, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfSoftDelete.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, messageId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfSoftDelete.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object deleteById(final String messageId, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfDeleteById.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, messageId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfDeleteById.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object deleteConversation(final String conversationId,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfDeleteConversation.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, conversationId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfDeleteConversation.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object setPinned(final String messageId, final boolean pinned,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfSetPinned.acquire();
        int _argIndex = 1;
        final int _tmp = pinned ? 1 : 0;
        _stmt.bindLong(_argIndex, _tmp);
        _argIndex = 2;
        _stmt.bindString(_argIndex, messageId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfSetPinned.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Object updateReactions(final String messageId, final String reactionsJson,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfUpdateReactions.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, reactionsJson);
        _argIndex = 2;
        _stmt.bindString(_argIndex, messageId);
        try {
          __db.beginTransaction();
          try {
            _stmt.executeUpdateDelete();
            __db.setTransactionSuccessful();
            return Unit.INSTANCE;
          } finally {
            __db.endTransaction();
          }
        } finally {
          __preparedStmtOfUpdateReactions.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<MessageEntity>> observeConversation(final String conversationId) {
    final String _sql = "SELECT * FROM messages WHERE conversationId = ? ORDER BY timestampMs ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, conversationId);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"messages"}, new Callable<List<MessageEntity>>() {
      @Override
      @NonNull
      public List<MessageEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<MessageEntity> _result = new ArrayList<MessageEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final MessageEntity _item;
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Flow<List<MessageEntity>> observeAll() {
    final String _sql = "SELECT * FROM messages ORDER BY timestampMs DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"messages"}, new Callable<List<MessageEntity>>() {
      @Override
      @NonNull
      public List<MessageEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<MessageEntity> _result = new ArrayList<MessageEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final MessageEntity _item;
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Flow<Integer> observeUnreadIncomingCount() {
    final String _sql = "SELECT COUNT(*) FROM messages WHERE isIncoming = 1 AND status != 'READ' AND isDeleted = 0";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"messages"}, new Callable<Integer>() {
      @Override
      @NonNull
      public Integer call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final Integer _result;
          if (_cursor.moveToFirst()) {
            final int _tmp;
            _tmp = _cursor.getInt(0);
            _result = _tmp;
          } else {
            _result = 0;
          }
          return _result;
        } finally {
          _cursor.close();
        }
      }

      @Override
      protected void finalize() {
        _statement.release();
      }
    });
  }

  @Override
  public Object getAllOnce(final Continuation<? super List<MessageEntity>> $completion) {
    final String _sql = "SELECT * FROM messages ORDER BY timestampMs ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<MessageEntity>>() {
      @Override
      @NonNull
      public List<MessageEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<MessageEntity> _result = new ArrayList<MessageEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final MessageEntity _item;
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @Override
  public Object getRecentByConversation(final String conversationId, final int limit,
      final Continuation<? super List<MessageEntity>> $completion) {
    final String _sql = "SELECT * FROM messages WHERE conversationId = ? ORDER BY timestampMs DESC LIMIT ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 2);
    int _argIndex = 1;
    _statement.bindString(_argIndex, conversationId);
    _argIndex = 2;
    _statement.bindLong(_argIndex, limit);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<MessageEntity>>() {
      @Override
      @NonNull
      public List<MessageEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<MessageEntity> _result = new ArrayList<MessageEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final MessageEntity _item;
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @Override
  public Object searchInConversation(final String conversationId, final String query,
      final Continuation<? super List<MessageEntity>> $completion) {
    final String _sql = "SELECT * FROM messages WHERE conversationId = ? AND body LIKE '%' || ? || '%' AND isDeleted = 0 ORDER BY timestampMs DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 2);
    int _argIndex = 1;
    _statement.bindString(_argIndex, conversationId);
    _argIndex = 2;
    _statement.bindString(_argIndex, query);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<MessageEntity>>() {
      @Override
      @NonNull
      public List<MessageEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<MessageEntity> _result = new ArrayList<MessageEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final MessageEntity _item;
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @Override
  public Object getById(final String messageId,
      final Continuation<? super MessageEntity> $completion) {
    final String _sql = "SELECT * FROM messages WHERE messageId = ? LIMIT 1";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, messageId);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<MessageEntity>() {
      @Override
      @Nullable
      public MessageEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final MessageEntity _result;
          if (_cursor.moveToFirst()) {
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _result = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
          } else {
            _result = null;
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @Override
  public Object getUnreadIncomingIds(final String conversationId,
      final Continuation<? super List<String>> $completion) {
    final String _sql = "SELECT messageId FROM messages WHERE conversationId = ? AND isIncoming = 1 AND status != 'READ'";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, conversationId);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<String>>() {
      @Override
      @NonNull
      public List<String> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final List<String> _result = new ArrayList<String>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final String _item;
            _item = _cursor.getString(0);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @Override
  public Object getAllForConversationOnce(final String conversationId,
      final Continuation<? super List<MessageEntity>> $completion) {
    final String _sql = "SELECT * FROM messages WHERE conversationId = ?";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, conversationId);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<MessageEntity>>() {
      @Override
      @NonNull
      public List<MessageEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfMessageId = CursorUtil.getColumnIndexOrThrow(_cursor, "messageId");
          final int _cursorIndexOfConversationId = CursorUtil.getColumnIndexOrThrow(_cursor, "conversationId");
          final int _cursorIndexOfSenderPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "senderPeerId");
          final int _cursorIndexOfSenderName = CursorUtil.getColumnIndexOrThrow(_cursor, "senderName");
          final int _cursorIndexOfMsgType = CursorUtil.getColumnIndexOrThrow(_cursor, "msgType");
          final int _cursorIndexOfBody = CursorUtil.getColumnIndexOrThrow(_cursor, "body");
          final int _cursorIndexOfMediaPath = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaPath");
          final int _cursorIndexOfMediaMime = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaMime");
          final int _cursorIndexOfMediaSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "mediaSizeBytes");
          final int _cursorIndexOfReplyToId = CursorUtil.getColumnIndexOrThrow(_cursor, "replyToId");
          final int _cursorIndexOfReplyPreview = CursorUtil.getColumnIndexOrThrow(_cursor, "replyPreview");
          final int _cursorIndexOfReactionsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "reactionsJson");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfIsIncoming = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncoming");
          final int _cursorIndexOfIsEdited = CursorUtil.getColumnIndexOrThrow(_cursor, "isEdited");
          final int _cursorIndexOfIsDeleted = CursorUtil.getColumnIndexOrThrow(_cursor, "isDeleted");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<MessageEntity> _result = new ArrayList<MessageEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final MessageEntity _item;
            final String _tmpMessageId;
            _tmpMessageId = _cursor.getString(_cursorIndexOfMessageId);
            final String _tmpConversationId;
            _tmpConversationId = _cursor.getString(_cursorIndexOfConversationId);
            final String _tmpSenderPeerId;
            _tmpSenderPeerId = _cursor.getString(_cursorIndexOfSenderPeerId);
            final String _tmpSenderName;
            _tmpSenderName = _cursor.getString(_cursorIndexOfSenderName);
            final String _tmpMsgType;
            _tmpMsgType = _cursor.getString(_cursorIndexOfMsgType);
            final String _tmpBody;
            _tmpBody = _cursor.getString(_cursorIndexOfBody);
            final String _tmpMediaPath;
            if (_cursor.isNull(_cursorIndexOfMediaPath)) {
              _tmpMediaPath = null;
            } else {
              _tmpMediaPath = _cursor.getString(_cursorIndexOfMediaPath);
            }
            final String _tmpMediaMime;
            if (_cursor.isNull(_cursorIndexOfMediaMime)) {
              _tmpMediaMime = null;
            } else {
              _tmpMediaMime = _cursor.getString(_cursorIndexOfMediaMime);
            }
            final long _tmpMediaSizeBytes;
            _tmpMediaSizeBytes = _cursor.getLong(_cursorIndexOfMediaSizeBytes);
            final String _tmpReplyToId;
            if (_cursor.isNull(_cursorIndexOfReplyToId)) {
              _tmpReplyToId = null;
            } else {
              _tmpReplyToId = _cursor.getString(_cursorIndexOfReplyToId);
            }
            final String _tmpReplyPreview;
            if (_cursor.isNull(_cursorIndexOfReplyPreview)) {
              _tmpReplyPreview = null;
            } else {
              _tmpReplyPreview = _cursor.getString(_cursorIndexOfReplyPreview);
            }
            final String _tmpReactionsJson;
            _tmpReactionsJson = _cursor.getString(_cursorIndexOfReactionsJson);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final boolean _tmpIsIncoming;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncoming);
            _tmpIsIncoming = _tmp != 0;
            final boolean _tmpIsEdited;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsEdited);
            _tmpIsEdited = _tmp_1 != 0;
            final boolean _tmpIsDeleted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsDeleted);
            _tmpIsDeleted = _tmp_2 != 0;
            final boolean _tmpIsPinned;
            final int _tmp_3;
            _tmp_3 = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp_3 != 0;
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new MessageEntity(_tmpMessageId,_tmpConversationId,_tmpSenderPeerId,_tmpSenderName,_tmpMsgType,_tmpBody,_tmpMediaPath,_tmpMediaMime,_tmpMediaSizeBytes,_tmpReplyToId,_tmpReplyPreview,_tmpReactionsJson,_tmpStatus,_tmpIsIncoming,_tmpIsEdited,_tmpIsDeleted,_tmpIsPinned,_tmpTimestampMs);
            _result.add(_item);
          }
          return _result;
        } finally {
          _cursor.close();
          _statement.release();
        }
      }
    }, $completion);
  }

  @NonNull
  public static List<Class<?>> getRequiredConverters() {
    return Collections.emptyList();
  }
}
