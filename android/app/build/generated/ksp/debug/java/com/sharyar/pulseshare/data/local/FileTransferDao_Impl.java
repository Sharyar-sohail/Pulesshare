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
public final class FileTransferDao_Impl implements FileTransferDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<FileTransferEntity> __insertionAdapterOfFileTransferEntity;

  private final SharedSQLiteStatement __preparedStmtOfUpdateProgress;

  public FileTransferDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfFileTransferEntity = new EntityInsertionAdapter<FileTransferEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR REPLACE INTO `file_transfers` (`transferId`,`peerId`,`peerName`,`fileName`,`filePath`,`mimeType`,`totalBytes`,`transferredBytes`,`sha256`,`direction`,`status`,`transportRoute`,`speedBytesPerSec`,`updatedAtMs`) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final FileTransferEntity entity) {
        statement.bindString(1, entity.getTransferId());
        statement.bindString(2, entity.getPeerId());
        statement.bindString(3, entity.getPeerName());
        statement.bindString(4, entity.getFileName());
        statement.bindString(5, entity.getFilePath());
        statement.bindString(6, entity.getMimeType());
        statement.bindLong(7, entity.getTotalBytes());
        statement.bindLong(8, entity.getTransferredBytes());
        statement.bindString(9, entity.getSha256());
        statement.bindString(10, entity.getDirection());
        statement.bindString(11, entity.getStatus());
        statement.bindString(12, entity.getTransportRoute());
        statement.bindLong(13, entity.getSpeedBytesPerSec());
        statement.bindLong(14, entity.getUpdatedAtMs());
      }
    };
    this.__preparedStmtOfUpdateProgress = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "UPDATE file_transfers SET transferredBytes = ?, speedBytesPerSec = ?, updatedAtMs = ? WHERE transferId = ?";
        return _query;
      }
    };
  }

  @Override
  public Object upsert(final FileTransferEntity item,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfFileTransferEntity.insert(item);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object updateProgress(final String id, final long transferred, final long speed,
      final long now, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfUpdateProgress.acquire();
        int _argIndex = 1;
        _stmt.bindLong(_argIndex, transferred);
        _argIndex = 2;
        _stmt.bindLong(_argIndex, speed);
        _argIndex = 3;
        _stmt.bindLong(_argIndex, now);
        _argIndex = 4;
        _stmt.bindString(_argIndex, id);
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
          __preparedStmtOfUpdateProgress.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<FileTransferEntity>> observeAll() {
    final String _sql = "SELECT * FROM file_transfers ORDER BY updatedAtMs DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"file_transfers"}, new Callable<List<FileTransferEntity>>() {
      @Override
      @NonNull
      public List<FileTransferEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfTransferId = CursorUtil.getColumnIndexOrThrow(_cursor, "transferId");
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfPeerName = CursorUtil.getColumnIndexOrThrow(_cursor, "peerName");
          final int _cursorIndexOfFileName = CursorUtil.getColumnIndexOrThrow(_cursor, "fileName");
          final int _cursorIndexOfFilePath = CursorUtil.getColumnIndexOrThrow(_cursor, "filePath");
          final int _cursorIndexOfMimeType = CursorUtil.getColumnIndexOrThrow(_cursor, "mimeType");
          final int _cursorIndexOfTotalBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "totalBytes");
          final int _cursorIndexOfTransferredBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "transferredBytes");
          final int _cursorIndexOfSha256 = CursorUtil.getColumnIndexOrThrow(_cursor, "sha256");
          final int _cursorIndexOfDirection = CursorUtil.getColumnIndexOrThrow(_cursor, "direction");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfTransportRoute = CursorUtil.getColumnIndexOrThrow(_cursor, "transportRoute");
          final int _cursorIndexOfSpeedBytesPerSec = CursorUtil.getColumnIndexOrThrow(_cursor, "speedBytesPerSec");
          final int _cursorIndexOfUpdatedAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "updatedAtMs");
          final List<FileTransferEntity> _result = new ArrayList<FileTransferEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final FileTransferEntity _item;
            final String _tmpTransferId;
            _tmpTransferId = _cursor.getString(_cursorIndexOfTransferId);
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpPeerName;
            _tmpPeerName = _cursor.getString(_cursorIndexOfPeerName);
            final String _tmpFileName;
            _tmpFileName = _cursor.getString(_cursorIndexOfFileName);
            final String _tmpFilePath;
            _tmpFilePath = _cursor.getString(_cursorIndexOfFilePath);
            final String _tmpMimeType;
            _tmpMimeType = _cursor.getString(_cursorIndexOfMimeType);
            final long _tmpTotalBytes;
            _tmpTotalBytes = _cursor.getLong(_cursorIndexOfTotalBytes);
            final long _tmpTransferredBytes;
            _tmpTransferredBytes = _cursor.getLong(_cursorIndexOfTransferredBytes);
            final String _tmpSha256;
            _tmpSha256 = _cursor.getString(_cursorIndexOfSha256);
            final String _tmpDirection;
            _tmpDirection = _cursor.getString(_cursorIndexOfDirection);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final String _tmpTransportRoute;
            _tmpTransportRoute = _cursor.getString(_cursorIndexOfTransportRoute);
            final long _tmpSpeedBytesPerSec;
            _tmpSpeedBytesPerSec = _cursor.getLong(_cursorIndexOfSpeedBytesPerSec);
            final long _tmpUpdatedAtMs;
            _tmpUpdatedAtMs = _cursor.getLong(_cursorIndexOfUpdatedAtMs);
            _item = new FileTransferEntity(_tmpTransferId,_tmpPeerId,_tmpPeerName,_tmpFileName,_tmpFilePath,_tmpMimeType,_tmpTotalBytes,_tmpTransferredBytes,_tmpSha256,_tmpDirection,_tmpStatus,_tmpTransportRoute,_tmpSpeedBytesPerSec,_tmpUpdatedAtMs);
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
  public Object getAll(final Continuation<? super List<FileTransferEntity>> $completion) {
    final String _sql = "SELECT * FROM file_transfers ORDER BY updatedAtMs ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<FileTransferEntity>>() {
      @Override
      @NonNull
      public List<FileTransferEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfTransferId = CursorUtil.getColumnIndexOrThrow(_cursor, "transferId");
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfPeerName = CursorUtil.getColumnIndexOrThrow(_cursor, "peerName");
          final int _cursorIndexOfFileName = CursorUtil.getColumnIndexOrThrow(_cursor, "fileName");
          final int _cursorIndexOfFilePath = CursorUtil.getColumnIndexOrThrow(_cursor, "filePath");
          final int _cursorIndexOfMimeType = CursorUtil.getColumnIndexOrThrow(_cursor, "mimeType");
          final int _cursorIndexOfTotalBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "totalBytes");
          final int _cursorIndexOfTransferredBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "transferredBytes");
          final int _cursorIndexOfSha256 = CursorUtil.getColumnIndexOrThrow(_cursor, "sha256");
          final int _cursorIndexOfDirection = CursorUtil.getColumnIndexOrThrow(_cursor, "direction");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfTransportRoute = CursorUtil.getColumnIndexOrThrow(_cursor, "transportRoute");
          final int _cursorIndexOfSpeedBytesPerSec = CursorUtil.getColumnIndexOrThrow(_cursor, "speedBytesPerSec");
          final int _cursorIndexOfUpdatedAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "updatedAtMs");
          final List<FileTransferEntity> _result = new ArrayList<FileTransferEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final FileTransferEntity _item;
            final String _tmpTransferId;
            _tmpTransferId = _cursor.getString(_cursorIndexOfTransferId);
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpPeerName;
            _tmpPeerName = _cursor.getString(_cursorIndexOfPeerName);
            final String _tmpFileName;
            _tmpFileName = _cursor.getString(_cursorIndexOfFileName);
            final String _tmpFilePath;
            _tmpFilePath = _cursor.getString(_cursorIndexOfFilePath);
            final String _tmpMimeType;
            _tmpMimeType = _cursor.getString(_cursorIndexOfMimeType);
            final long _tmpTotalBytes;
            _tmpTotalBytes = _cursor.getLong(_cursorIndexOfTotalBytes);
            final long _tmpTransferredBytes;
            _tmpTransferredBytes = _cursor.getLong(_cursorIndexOfTransferredBytes);
            final String _tmpSha256;
            _tmpSha256 = _cursor.getString(_cursorIndexOfSha256);
            final String _tmpDirection;
            _tmpDirection = _cursor.getString(_cursorIndexOfDirection);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final String _tmpTransportRoute;
            _tmpTransportRoute = _cursor.getString(_cursorIndexOfTransportRoute);
            final long _tmpSpeedBytesPerSec;
            _tmpSpeedBytesPerSec = _cursor.getLong(_cursorIndexOfSpeedBytesPerSec);
            final long _tmpUpdatedAtMs;
            _tmpUpdatedAtMs = _cursor.getLong(_cursorIndexOfUpdatedAtMs);
            _item = new FileTransferEntity(_tmpTransferId,_tmpPeerId,_tmpPeerName,_tmpFileName,_tmpFilePath,_tmpMimeType,_tmpTotalBytes,_tmpTransferredBytes,_tmpSha256,_tmpDirection,_tmpStatus,_tmpTransportRoute,_tmpSpeedBytesPerSec,_tmpUpdatedAtMs);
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
  public Object getPendingForPeer(final String peerId,
      final Continuation<? super List<FileTransferEntity>> $completion) {
    final String _sql = "SELECT * FROM file_transfers WHERE peerId = ? AND direction = 'OUTGOING' AND (status = 'PENDING' OR status = 'TRANSFERRING') ORDER BY updatedAtMs ASC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, peerId);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<List<FileTransferEntity>>() {
      @Override
      @NonNull
      public List<FileTransferEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfTransferId = CursorUtil.getColumnIndexOrThrow(_cursor, "transferId");
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfPeerName = CursorUtil.getColumnIndexOrThrow(_cursor, "peerName");
          final int _cursorIndexOfFileName = CursorUtil.getColumnIndexOrThrow(_cursor, "fileName");
          final int _cursorIndexOfFilePath = CursorUtil.getColumnIndexOrThrow(_cursor, "filePath");
          final int _cursorIndexOfMimeType = CursorUtil.getColumnIndexOrThrow(_cursor, "mimeType");
          final int _cursorIndexOfTotalBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "totalBytes");
          final int _cursorIndexOfTransferredBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "transferredBytes");
          final int _cursorIndexOfSha256 = CursorUtil.getColumnIndexOrThrow(_cursor, "sha256");
          final int _cursorIndexOfDirection = CursorUtil.getColumnIndexOrThrow(_cursor, "direction");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfTransportRoute = CursorUtil.getColumnIndexOrThrow(_cursor, "transportRoute");
          final int _cursorIndexOfSpeedBytesPerSec = CursorUtil.getColumnIndexOrThrow(_cursor, "speedBytesPerSec");
          final int _cursorIndexOfUpdatedAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "updatedAtMs");
          final List<FileTransferEntity> _result = new ArrayList<FileTransferEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final FileTransferEntity _item;
            final String _tmpTransferId;
            _tmpTransferId = _cursor.getString(_cursorIndexOfTransferId);
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpPeerName;
            _tmpPeerName = _cursor.getString(_cursorIndexOfPeerName);
            final String _tmpFileName;
            _tmpFileName = _cursor.getString(_cursorIndexOfFileName);
            final String _tmpFilePath;
            _tmpFilePath = _cursor.getString(_cursorIndexOfFilePath);
            final String _tmpMimeType;
            _tmpMimeType = _cursor.getString(_cursorIndexOfMimeType);
            final long _tmpTotalBytes;
            _tmpTotalBytes = _cursor.getLong(_cursorIndexOfTotalBytes);
            final long _tmpTransferredBytes;
            _tmpTransferredBytes = _cursor.getLong(_cursorIndexOfTransferredBytes);
            final String _tmpSha256;
            _tmpSha256 = _cursor.getString(_cursorIndexOfSha256);
            final String _tmpDirection;
            _tmpDirection = _cursor.getString(_cursorIndexOfDirection);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final String _tmpTransportRoute;
            _tmpTransportRoute = _cursor.getString(_cursorIndexOfTransportRoute);
            final long _tmpSpeedBytesPerSec;
            _tmpSpeedBytesPerSec = _cursor.getLong(_cursorIndexOfSpeedBytesPerSec);
            final long _tmpUpdatedAtMs;
            _tmpUpdatedAtMs = _cursor.getLong(_cursorIndexOfUpdatedAtMs);
            _item = new FileTransferEntity(_tmpTransferId,_tmpPeerId,_tmpPeerName,_tmpFileName,_tmpFilePath,_tmpMimeType,_tmpTotalBytes,_tmpTransferredBytes,_tmpSha256,_tmpDirection,_tmpStatus,_tmpTransportRoute,_tmpSpeedBytesPerSec,_tmpUpdatedAtMs);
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
  public Object getPendingPeerIds(final Continuation<? super List<String>> $completion) {
    final String _sql = "SELECT DISTINCT peerId FROM file_transfers WHERE direction = 'OUTGOING' AND (status = 'PENDING' OR status = 'TRANSFERRING')";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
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
  public Object getById(final String id,
      final Continuation<? super FileTransferEntity> $completion) {
    final String _sql = "SELECT * FROM file_transfers WHERE transferId = ? LIMIT 1";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 1);
    int _argIndex = 1;
    _statement.bindString(_argIndex, id);
    final CancellationSignal _cancellationSignal = DBUtil.createCancellationSignal();
    return CoroutinesRoom.execute(__db, false, _cancellationSignal, new Callable<FileTransferEntity>() {
      @Override
      @Nullable
      public FileTransferEntity call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfTransferId = CursorUtil.getColumnIndexOrThrow(_cursor, "transferId");
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfPeerName = CursorUtil.getColumnIndexOrThrow(_cursor, "peerName");
          final int _cursorIndexOfFileName = CursorUtil.getColumnIndexOrThrow(_cursor, "fileName");
          final int _cursorIndexOfFilePath = CursorUtil.getColumnIndexOrThrow(_cursor, "filePath");
          final int _cursorIndexOfMimeType = CursorUtil.getColumnIndexOrThrow(_cursor, "mimeType");
          final int _cursorIndexOfTotalBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "totalBytes");
          final int _cursorIndexOfTransferredBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "transferredBytes");
          final int _cursorIndexOfSha256 = CursorUtil.getColumnIndexOrThrow(_cursor, "sha256");
          final int _cursorIndexOfDirection = CursorUtil.getColumnIndexOrThrow(_cursor, "direction");
          final int _cursorIndexOfStatus = CursorUtil.getColumnIndexOrThrow(_cursor, "status");
          final int _cursorIndexOfTransportRoute = CursorUtil.getColumnIndexOrThrow(_cursor, "transportRoute");
          final int _cursorIndexOfSpeedBytesPerSec = CursorUtil.getColumnIndexOrThrow(_cursor, "speedBytesPerSec");
          final int _cursorIndexOfUpdatedAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "updatedAtMs");
          final FileTransferEntity _result;
          if (_cursor.moveToFirst()) {
            final String _tmpTransferId;
            _tmpTransferId = _cursor.getString(_cursorIndexOfTransferId);
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpPeerName;
            _tmpPeerName = _cursor.getString(_cursorIndexOfPeerName);
            final String _tmpFileName;
            _tmpFileName = _cursor.getString(_cursorIndexOfFileName);
            final String _tmpFilePath;
            _tmpFilePath = _cursor.getString(_cursorIndexOfFilePath);
            final String _tmpMimeType;
            _tmpMimeType = _cursor.getString(_cursorIndexOfMimeType);
            final long _tmpTotalBytes;
            _tmpTotalBytes = _cursor.getLong(_cursorIndexOfTotalBytes);
            final long _tmpTransferredBytes;
            _tmpTransferredBytes = _cursor.getLong(_cursorIndexOfTransferredBytes);
            final String _tmpSha256;
            _tmpSha256 = _cursor.getString(_cursorIndexOfSha256);
            final String _tmpDirection;
            _tmpDirection = _cursor.getString(_cursorIndexOfDirection);
            final String _tmpStatus;
            _tmpStatus = _cursor.getString(_cursorIndexOfStatus);
            final String _tmpTransportRoute;
            _tmpTransportRoute = _cursor.getString(_cursorIndexOfTransportRoute);
            final long _tmpSpeedBytesPerSec;
            _tmpSpeedBytesPerSec = _cursor.getLong(_cursorIndexOfSpeedBytesPerSec);
            final long _tmpUpdatedAtMs;
            _tmpUpdatedAtMs = _cursor.getLong(_cursorIndexOfUpdatedAtMs);
            _result = new FileTransferEntity(_tmpTransferId,_tmpPeerId,_tmpPeerName,_tmpFileName,_tmpFilePath,_tmpMimeType,_tmpTotalBytes,_tmpTransferredBytes,_tmpSha256,_tmpDirection,_tmpStatus,_tmpTransportRoute,_tmpSpeedBytesPerSec,_tmpUpdatedAtMs);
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
