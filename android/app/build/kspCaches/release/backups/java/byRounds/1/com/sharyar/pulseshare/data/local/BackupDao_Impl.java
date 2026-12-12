package com.sharyar.pulseshare.data.local;

import android.database.Cursor;
import androidx.annotation.NonNull;
import androidx.room.CoroutinesRoom;
import androidx.room.EntityInsertionAdapter;
import androidx.room.RoomDatabase;
import androidx.room.RoomSQLiteQuery;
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
public final class BackupDao_Impl implements BackupDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<BackupEntity> __insertionAdapterOfBackupEntity;

  public BackupDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfBackupEntity = new EntityInsertionAdapter<BackupEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR REPLACE INTO `backup_history` (`backupId`,`googleEmail`,`driveFileId`,`checksumSha256`,`sizeBytes`,`isIncremental`,`includesMedia`,`createdAtMs`) VALUES (?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final BackupEntity entity) {
        statement.bindString(1, entity.getBackupId());
        statement.bindString(2, entity.getGoogleEmail());
        statement.bindString(3, entity.getDriveFileId());
        statement.bindString(4, entity.getChecksumSha256());
        statement.bindLong(5, entity.getSizeBytes());
        final int _tmp = entity.isIncremental() ? 1 : 0;
        statement.bindLong(6, _tmp);
        final int _tmp_1 = entity.getIncludesMedia() ? 1 : 0;
        statement.bindLong(7, _tmp_1);
        statement.bindLong(8, entity.getCreatedAtMs());
      }
    };
  }

  @Override
  public Object upsert(final BackupEntity item, final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfBackupEntity.insert(item);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<BackupEntity>> observeAll() {
    final String _sql = "SELECT * FROM backup_history ORDER BY createdAtMs DESC";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"backup_history"}, new Callable<List<BackupEntity>>() {
      @Override
      @NonNull
      public List<BackupEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfBackupId = CursorUtil.getColumnIndexOrThrow(_cursor, "backupId");
          final int _cursorIndexOfGoogleEmail = CursorUtil.getColumnIndexOrThrow(_cursor, "googleEmail");
          final int _cursorIndexOfDriveFileId = CursorUtil.getColumnIndexOrThrow(_cursor, "driveFileId");
          final int _cursorIndexOfChecksumSha256 = CursorUtil.getColumnIndexOrThrow(_cursor, "checksumSha256");
          final int _cursorIndexOfSizeBytes = CursorUtil.getColumnIndexOrThrow(_cursor, "sizeBytes");
          final int _cursorIndexOfIsIncremental = CursorUtil.getColumnIndexOrThrow(_cursor, "isIncremental");
          final int _cursorIndexOfIncludesMedia = CursorUtil.getColumnIndexOrThrow(_cursor, "includesMedia");
          final int _cursorIndexOfCreatedAtMs = CursorUtil.getColumnIndexOrThrow(_cursor, "createdAtMs");
          final List<BackupEntity> _result = new ArrayList<BackupEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final BackupEntity _item;
            final String _tmpBackupId;
            _tmpBackupId = _cursor.getString(_cursorIndexOfBackupId);
            final String _tmpGoogleEmail;
            _tmpGoogleEmail = _cursor.getString(_cursorIndexOfGoogleEmail);
            final String _tmpDriveFileId;
            _tmpDriveFileId = _cursor.getString(_cursorIndexOfDriveFileId);
            final String _tmpChecksumSha256;
            _tmpChecksumSha256 = _cursor.getString(_cursorIndexOfChecksumSha256);
            final long _tmpSizeBytes;
            _tmpSizeBytes = _cursor.getLong(_cursorIndexOfSizeBytes);
            final boolean _tmpIsIncremental;
            final int _tmp;
            _tmp = _cursor.getInt(_cursorIndexOfIsIncremental);
            _tmpIsIncremental = _tmp != 0;
            final boolean _tmpIncludesMedia;
            final int _tmp_1;
            _tmp_1 = _cursor.getInt(_cursorIndexOfIncludesMedia);
            _tmpIncludesMedia = _tmp_1 != 0;
            final long _tmpCreatedAtMs;
            _tmpCreatedAtMs = _cursor.getLong(_cursorIndexOfCreatedAtMs);
            _item = new BackupEntity(_tmpBackupId,_tmpGoogleEmail,_tmpDriveFileId,_tmpChecksumSha256,_tmpSizeBytes,_tmpIsIncremental,_tmpIncludesMedia,_tmpCreatedAtMs);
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

  @NonNull
  public static List<Class<?>> getRequiredConverters() {
    return Collections.emptyList();
  }
}
