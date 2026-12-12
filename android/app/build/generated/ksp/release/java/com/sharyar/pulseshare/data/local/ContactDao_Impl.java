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
import java.lang.Long;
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
public final class ContactDao_Impl implements ContactDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<ContactEntity> __insertionAdapterOfContactEntity;

  private final SharedSQLiteStatement __preparedStmtOfDeleteById;

  public ContactDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfContactEntity = new EntityInsertionAdapter<ContactEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR REPLACE INTO `contacts` (`peerId`,`username`,`displayName`,`ed25519PublicKey`,`x25519PublicKey`,`pairingStatus`,`verifiedFingerprint`,`connectionType`,`activeRouteDetail`,`latencyMs`,`qualityScore`,`lanEndpointsJson`,`lastSeenMs`,`lastTransitionMessage`,`lastTransitionAtMs`,`isPinned`,`isArchived`,`isMuted`) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final ContactEntity entity) {
        statement.bindString(1, entity.getPeerId());
        statement.bindString(2, entity.getUsername());
        statement.bindString(3, entity.getDisplayName());
        statement.bindString(4, entity.getEd25519PublicKey());
        statement.bindString(5, entity.getX25519PublicKey());
        statement.bindString(6, entity.getPairingStatus());
        statement.bindString(7, entity.getVerifiedFingerprint());
        statement.bindString(8, entity.getConnectionType());
        statement.bindString(9, entity.getActiveRouteDetail());
        if (entity.getLatencyMs() == null) {
          statement.bindNull(10);
        } else {
          statement.bindLong(10, entity.getLatencyMs());
        }
        statement.bindLong(11, entity.getQualityScore());
        statement.bindString(12, entity.getLanEndpointsJson());
        statement.bindLong(13, entity.getLastSeenMs());
        if (entity.getLastTransitionMessage() == null) {
          statement.bindNull(14);
        } else {
          statement.bindString(14, entity.getLastTransitionMessage());
        }
        if (entity.getLastTransitionAtMs() == null) {
          statement.bindNull(15);
        } else {
          statement.bindLong(15, entity.getLastTransitionAtMs());
        }
        final int _tmp = entity.isPinned() ? 1 : 0;
        statement.bindLong(16, _tmp);
        final int _tmp_1 = entity.isArchived() ? 1 : 0;
        statement.bindLong(17, _tmp_1);
        final int _tmp_2 = entity.isMuted() ? 1 : 0;
        statement.bindLong(18, _tmp_2);
      }
    };
    this.__preparedStmtOfDeleteById = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM contacts WHERE peerId = ?";
        return _query;
      }
    };
  }

  @Override
  public Object upsert(final ContactEntity contact, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfContactEntity.insert(contact);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object deleteById(final String peerId, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfDeleteById.acquire();
        int _argIndex = 1;
        _stmt.bindString(_argIndex, peerId);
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
  public Flow<List<ContactEntity>> observeAll() {
    final String _sql = "SELECT * FROM contacts ORDER BY isPinned DESC, lastSeenMs DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"contacts"}, new Callable<List<ContactEntity>>() {
      @Override
      @NonNull
      public List<ContactEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfUsername = CursorUtil.getColumnIndexOrThrow(_cursor, "username");
          final int _cursorIndexOfDisplayName = CursorUtil.getColumnIndexOrThrow(_cursor, "displayName");
          final int _cursorIndexOfEd25519PublicKey = CursorUtil.getColumnIndexOrThrow(_cursor, "ed25519PublicKey");
          final int _cursorIndexOfX25519PublicKey = CursorUtil.getColumnIndexOrThrow(_cursor, "x25519PublicKey");
          final int _cursorIndexOfPairingStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "pairingStatus");
          final int _cursorIndexOfVerifiedFingerprint = CursorUtil.getColumnIndexOrThrow(_cursor, "verifiedFingerprint");
          final int _cursorIndexOfConnectionType = CursorUtil.getColumnIndexOrThrow(_cursor, "connectionType");
          final int _cursorIndexOfActiveRouteDetail = CursorUtil.getColumnIndexOrThrow(_cursor, "activeRouteDetail");
          final int _cursorIndexOfLatencyMs = CursorUtil.getColumnIndexOrThrow(_cursor, "latencyMs");
          final int _cursorIndexOfQualityScore = CursorUtil.getColumnIndexOrThrow(_cursor, "qualityScore");
          final int _cursorIndexOfLanEndpointsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "lanEndpointsJson");
          final int _cursorIndexOfLastSeenMs = CursorUtil.getColumnIndexOrThrow(_cursor, "lastSeenMs");
          final int _cursorIndexOfLastTransitionMessage = CursorUtil.getColumnIndexOrThrow(_cursor, "lastTransitionMessage");
          final int _cursorIndexOfLastTransitionAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "lastTransitionAtMs");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfIsArchived = CursorUtil.getColumnIndexOrThrow(_cursor, "isArchived");
          final int _cursorIndexOfIsMuted = CursorUtil.getColumnIndexOrThrow(_cursor, "isMuted");
          final List<ContactEntity> _result = new ArrayList<ContactEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ContactEntity _item;
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpUsername;
            _tmpUsername = _cursor.getString(_cursorIndexOfUsername);
            final String _tmpDisplayName;
            _tmpDisplayName = _cursor.getString(_cursorIndexOfDisplayName);
            final String _tmpEd25519PublicKey;
            _tmpEd25519PublicKey = _cursor.getString(_cursorIndexOfEd25519PublicKey);
            final String _tmpX25519PublicKey;
            _tmpX25519PublicKey = _cursor.getString(_cursorIndexOfX25519PublicKey);
            final String _tmpPairingStatus;
            _tmpPairingStatus = _cursor.getString(_cursorIndexOfPairingStatus);
            final String _tmpVerifiedFingerprint;
            _tmpVerifiedFingerprint = _cursor.getString(_cursorIndexOfVerifiedFingerprint);
            final String _tmpConnectionType;
            _tmpConnectionType = _cursor.getString(_cursorIndexOfConnectionType);
            final String _tmpActiveRouteDetail;
            _tmpActiveRouteDetail = _cursor.getString(_cursorIndexOfActiveRouteDetail);
            final Integer _tmpLatencyMs;
            if (_cursor.isNull(_cursorIndexOfLatencyMs)) {
              _tmpLatencyMs = null;
            } else {
              _tmpLatencyMs = _cursor.getInt(_cursorIndexOfLatencyMs);
            }
            final int _tmpQualityScore;
            _tmpQualityScore = _cursor.getInt(_cursorIndexOfQualityScore);
            final String _tmpLanEndpointsJson;
            _tmpLanEndpointsJson = _cursor.getString(_cursorIndexOfLanEndpointsJson);
            final long _tmpLastSeenMs;
            _tmpLastSeenMs = _cursor.getLong(_cursorIndexOfLastSeenMs);
            final String _tmpLastTransitionMessage;
            if (_cursor.isNull(_cursorIndexOfLastTransitionMessage)) {
              _tmpLastTransitionMessage = null;
            } else {
              _tmpLastTransitionMessage = _cursor.getString(_cursorIndexOfLastTransitionMessage);
            }
            final Long _tmpLastTransitionAtMs;
            if (_cursor.isNull(_cursorIndexOfLastTransitionAtMs)) {
              _tmpLastTransitionAtMs = null;
            } else {
              _tmpLastTransitionAtMs = _cursor.getLong(_cursorIndexOfLastTransitionAtMs);
            }
            final boolean _tmpIsPinned;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp != 0;
            final boolean _tmpIsArchived;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsArchived);
            _tmpIsArchived = _tmp_1 != 0;
            final boolean _tmpIsMuted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsMuted);
            _tmpIsMuted = _tmp_2 != 0;
            _item = new ContactEntity(_tmpPeerId,_tmpUsername,_tmpDisplayName,_tmpEd25519PublicKey,_tmpX25519PublicKey,_tmpPairingStatus,_tmpVerifiedFingerprint,_tmpConnectionType,_tmpActiveRouteDetail,_tmpLatencyMs,_tmpQualityScore,_tmpLanEndpointsJson,_tmpLastSeenMs,_tmpLastTransitionMessage,_tmpLastTransitionAtMs,_tmpIsPinned,_tmpIsArchived,_tmpIsMuted);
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
  public Object getAllOnce(final Continuation<? super List<ContactEntity>> $completion) {
    final String _sql = "SELECT * FROM contacts";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<ContactEntity>>() {
      @Override
      @NonNull
      public List<ContactEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfUsername = CursorUtil.getColumnIndexOrThrow(_cursor, "username");
          final int _cursorIndexOfDisplayName = CursorUtil.getColumnIndexOrThrow(_cursor, "displayName");
          final int _cursorIndexOfEd25519PublicKey = CursorUtil.getColumnIndexOrThrow(_cursor, "ed25519PublicKey");
          final int _cursorIndexOfX25519PublicKey = CursorUtil.getColumnIndexOrThrow(_cursor, "x25519PublicKey");
          final int _cursorIndexOfPairingStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "pairingStatus");
          final int _cursorIndexOfVerifiedFingerprint = CursorUtil.getColumnIndexOrThrow(_cursor, "verifiedFingerprint");
          final int _cursorIndexOfConnectionType = CursorUtil.getColumnIndexOrThrow(_cursor, "connectionType");
          final int _cursorIndexOfActiveRouteDetail = CursorUtil.getColumnIndexOrThrow(_cursor, "activeRouteDetail");
          final int _cursorIndexOfLatencyMs = CursorUtil.getColumnIndexOrThrow(_cursor, "latencyMs");
          final int _cursorIndexOfQualityScore = CursorUtil.getColumnIndexOrThrow(_cursor, "qualityScore");
          final int _cursorIndexOfLanEndpointsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "lanEndpointsJson");
          final int _cursorIndexOfLastSeenMs = CursorUtil.getColumnIndexOrThrow(_cursor, "lastSeenMs");
          final int _cursorIndexOfLastTransitionMessage = CursorUtil.getColumnIndexOrThrow(_cursor, "lastTransitionMessage");
          final int _cursorIndexOfLastTransitionAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "lastTransitionAtMs");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfIsArchived = CursorUtil.getColumnIndexOrThrow(_cursor, "isArchived");
          final int _cursorIndexOfIsMuted = CursorUtil.getColumnIndexOrThrow(_cursor, "isMuted");
          final List<ContactEntity> _result = new ArrayList<ContactEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final ContactEntity _item;
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpUsername;
            _tmpUsername = _cursor.getString(_cursorIndexOfUsername);
            final String _tmpDisplayName;
            _tmpDisplayName = _cursor.getString(_cursorIndexOfDisplayName);
            final String _tmpEd25519PublicKey;
            _tmpEd25519PublicKey = _cursor.getString(_cursorIndexOfEd25519PublicKey);
            final String _tmpX25519PublicKey;
            _tmpX25519PublicKey = _cursor.getString(_cursorIndexOfX25519PublicKey);
            final String _tmpPairingStatus;
            _tmpPairingStatus = _cursor.getString(_cursorIndexOfPairingStatus);
            final String _tmpVerifiedFingerprint;
            _tmpVerifiedFingerprint = _cursor.getString(_cursorIndexOfVerifiedFingerprint);
            final String _tmpConnectionType;
            _tmpConnectionType = _cursor.getString(_cursorIndexOfConnectionType);
            final String _tmpActiveRouteDetail;
            _tmpActiveRouteDetail = _cursor.getString(_cursorIndexOfActiveRouteDetail);
            final Integer _tmpLatencyMs;
            if (_cursor.isNull(_cursorIndexOfLatencyMs)) {
              _tmpLatencyMs = null;
            } else {
              _tmpLatencyMs = _cursor.getInt(_cursorIndexOfLatencyMs);
            }
            final int _tmpQualityScore;
            _tmpQualityScore = _cursor.getInt(_cursorIndexOfQualityScore);
            final String _tmpLanEndpointsJson;
            _tmpLanEndpointsJson = _cursor.getString(_cursorIndexOfLanEndpointsJson);
            final long _tmpLastSeenMs;
            _tmpLastSeenMs = _cursor.getLong(_cursorIndexOfLastSeenMs);
            final String _tmpLastTransitionMessage;
            if (_cursor.isNull(_cursorIndexOfLastTransitionMessage)) {
              _tmpLastTransitionMessage = null;
            } else {
              _tmpLastTransitionMessage = _cursor.getString(_cursorIndexOfLastTransitionMessage);
            }
            final Long _tmpLastTransitionAtMs;
            if (_cursor.isNull(_cursorIndexOfLastTransitionAtMs)) {
              _tmpLastTransitionAtMs = null;
            } else {
              _tmpLastTransitionAtMs = _cursor.getLong(_cursorIndexOfLastTransitionAtMs);
            }
            final boolean _tmpIsPinned;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp != 0;
            final boolean _tmpIsArchived;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsArchived);
            _tmpIsArchived = _tmp_1 != 0;
            final boolean _tmpIsMuted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsMuted);
            _tmpIsMuted = _tmp_2 != 0;
            _item = new ContactEntity(_tmpPeerId,_tmpUsername,_tmpDisplayName,_tmpEd25519PublicKey,_tmpX25519PublicKey,_tmpPairingStatus,_tmpVerifiedFingerprint,_tmpConnectionType,_tmpActiveRouteDetail,_tmpLatencyMs,_tmpQualityScore,_tmpLanEndpointsJson,_tmpLastSeenMs,_tmpLastTransitionMessage,_tmpLastTransitionAtMs,_tmpIsPinned,_tmpIsArchived,_tmpIsMuted);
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
  public Object getById(final String peerId,
      final Continuation<? super ContactEntity> $completion) {
    final String _sql = "SELECT * FROM contacts WHERE peerId = ? LIMIT 1";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, peerId);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<ContactEntity>() {
      @Override
      @Nullable
      public ContactEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfUsername = CursorUtil.getColumnIndexOrThrow(_cursor, "username");
          final int _cursorIndexOfDisplayName = CursorUtil.getColumnIndexOrThrow(_cursor, "displayName");
          final int _cursorIndexOfEd25519PublicKey = CursorUtil.getColumnIndexOrThrow(_cursor, "ed25519PublicKey");
          final int _cursorIndexOfX25519PublicKey = CursorUtil.getColumnIndexOrThrow(_cursor, "x25519PublicKey");
          final int _cursorIndexOfPairingStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "pairingStatus");
          final int _cursorIndexOfVerifiedFingerprint = CursorUtil.getColumnIndexOrThrow(_cursor, "verifiedFingerprint");
          final int _cursorIndexOfConnectionType = CursorUtil.getColumnIndexOrThrow(_cursor, "connectionType");
          final int _cursorIndexOfActiveRouteDetail = CursorUtil.getColumnIndexOrThrow(_cursor, "activeRouteDetail");
          final int _cursorIndexOfLatencyMs = CursorUtil.getColumnIndexOrThrow(_cursor, "latencyMs");
          final int _cursorIndexOfQualityScore = CursorUtil.getColumnIndexOrThrow(_cursor, "qualityScore");
          final int _cursorIndexOfLanEndpointsJson = CursorUtil.getColumnIndexOrThrow(_cursor, "lanEndpointsJson");
          final int _cursorIndexOfLastSeenMs = CursorUtil.getColumnIndexOrThrow(_cursor, "lastSeenMs");
          final int _cursorIndexOfLastTransitionMessage = CursorUtil.getColumnIndexOrThrow(_cursor, "lastTransitionMessage");
          final int _cursorIndexOfLastTransitionAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "lastTransitionAtMs");
          final int _cursorIndexOfIsPinned = CursorUtil.getColumnIndexOrThrow(_cursor, "isPinned");
          final int _cursorIndexOfIsArchived = CursorUtil.getColumnIndexOrThrow(_cursor, "isArchived");
          final int _cursorIndexOfIsMuted = CursorUtil.getColumnIndexOrThrow(_cursor, "isMuted");
          final ContactEntity _result;
          if (_cursor.moveToFirst()) {
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpUsername;
            _tmpUsername = _cursor.getString(_cursorIndexOfUsername);
            final String _tmpDisplayName;
            _tmpDisplayName = _cursor.getString(_cursorIndexOfDisplayName);
            final String _tmpEd25519PublicKey;
            _tmpEd25519PublicKey = _cursor.getString(_cursorIndexOfEd25519PublicKey);
            final String _tmpX25519PublicKey;
            _tmpX25519PublicKey = _cursor.getString(_cursorIndexOfX25519PublicKey);
            final String _tmpPairingStatus;
            _tmpPairingStatus = _cursor.getString(_cursorIndexOfPairingStatus);
            final String _tmpVerifiedFingerprint;
            _tmpVerifiedFingerprint = _cursor.getString(_cursorIndexOfVerifiedFingerprint);
            final String _tmpConnectionType;
            _tmpConnectionType = _cursor.getString(_cursorIndexOfConnectionType);
            final String _tmpActiveRouteDetail;
            _tmpActiveRouteDetail = _cursor.getString(_cursorIndexOfActiveRouteDetail);
            final Integer _tmpLatencyMs;
            if (_cursor.isNull(_cursorIndexOfLatencyMs)) {
              _tmpLatencyMs = null;
            } else {
              _tmpLatencyMs = _cursor.getInt(_cursorIndexOfLatencyMs);
            }
            final int _tmpQualityScore;
            _tmpQualityScore = _cursor.getInt(_cursorIndexOfQualityScore);
            final String _tmpLanEndpointsJson;
            _tmpLanEndpointsJson = _cursor.getString(_cursorIndexOfLanEndpointsJson);
            final long _tmpLastSeenMs;
            _tmpLastSeenMs = _cursor.getLong(_cursorIndexOfLastSeenMs);
            final String _tmpLastTransitionMessage;
            if (_cursor.isNull(_cursorIndexOfLastTransitionMessage)) {
              _tmpLastTransitionMessage = null;
            } else {
              _tmpLastTransitionMessage = _cursor.getString(_cursorIndexOfLastTransitionMessage);
            }
            final Long _tmpLastTransitionAtMs;
            if (_cursor.isNull(_cursorIndexOfLastTransitionAtMs)) {
              _tmpLastTransitionAtMs = null;
            } else {
              _tmpLastTransitionAtMs = _cursor.getLong(_cursorIndexOfLastTransitionAtMs);
            }
            final boolean _tmpIsPinned;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsPinned);
            _tmpIsPinned = _tmp != 0;
            final boolean _tmpIsArchived;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIsArchived);
            _tmpIsArchived = _tmp_1 != 0;
            final boolean _tmpIsMuted;
            final int _tmp_2;
            _tmp_2 = _cursor.getInt(_cursorIndexOfIsMuted);
            _tmpIsMuted = _tmp_2 != 0;
            _result = new ContactEntity(_tmpPeerId,_tmpUsername,_tmpDisplayName,_tmpEd25519PublicKey,_tmpX25519PublicKey,_tmpPairingStatus,_tmpVerifiedFingerprint,_tmpConnectionType,_tmpActiveRouteDetail,_tmpLatencyMs,_tmpQualityScore,_tmpLanEndpointsJson,_tmpLastSeenMs,_tmpLastTransitionMessage,_tmpLastTransitionAtMs,_tmpIsPinned,_tmpIsArchived,_tmpIsMuted);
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

  @NonNull
  public static List<Class<?>> getRequiredConverters() {
    return Collections.emptyList();
  }
}
