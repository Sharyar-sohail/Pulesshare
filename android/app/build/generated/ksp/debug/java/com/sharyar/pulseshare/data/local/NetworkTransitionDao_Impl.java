package com.sharyar.pulseshare.data.local;

import android.database.Cursor;
import androidx.annotation.NonNull;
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
public final class NetworkTransitionDao_Impl implements NetworkTransitionDao {
  private final RoomDatabase __db;

  private final EntityInsertionAdapter<NetworkTransitionEntity> __insertionAdapterOfNetworkTransitionEntity;

  private final SharedSQLiteStatement __preparedStmtOfPruneWanFlaps;

  public NetworkTransitionDao_Impl(@NonNull final RoomDatabase __db) {
    this.__db = __db;
    this.__insertionAdapterOfNetworkTransitionEntity = new EntityInsertionAdapter<NetworkTransitionEntity>(__db) {
      @Override
      @NonNull
      protected String createQuery() {
        return "INSERT OR REPLACE INTO `network_transitions` (`eventId`,`peerId`,`peerName`,`fromRoute`,`toRoute`,`summary`,`latencyMs`,`routeDetail`,`timestampMs`) VALUES (?,?,?,?,?,?,?,?,?)";
      }

      @Override
      protected void bind(@NonNull final SupportSQLiteStatement statement,
          @NonNull final NetworkTransitionEntity entity) {
        statement.bindString(1, entity.getEventId());
        statement.bindString(2, entity.getPeerId());
        statement.bindString(3, entity.getPeerName());
        statement.bindString(4, entity.getFromRoute());
        statement.bindString(5, entity.getToRoute());
        statement.bindString(6, entity.getSummary());
        if (entity.getLatencyMs() == null) {
          statement.bindNull(7);
        } else {
          statement.bindLong(7, entity.getLatencyMs());
        }
        statement.bindString(8, entity.getRouteDetail());
        statement.bindLong(9, entity.getTimestampMs());
      }
    };
    this.__preparedStmtOfPruneWanFlaps = new SharedSQLiteStatement(__db) {
      @Override
      @NonNull
      public String createQuery() {
        final String _query = "DELETE FROM network_transitions WHERE summary LIKE '%Direct P2P to WAN%' OR summary LIKE '%WAN to Direct P2P%' OR fromRoute = toRoute";
        return _query;
      }
    };
  }

  @Override
  public Object insert(final NetworkTransitionEntity item,
      final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        __db.beginTransaction();
        try {
          __insertionAdapterOfNetworkTransitionEntity.insert(item);
          __db.setTransactionSuccessful();
          return Unit.INSTANCE;
        } finally {
          __db.endTransaction();
        }
      }
    }, $completion);
  }

  @Override
  public Object pruneWanFlaps(final Continuation<? super Unit> $completion) {
    return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {
      @Override
      @NonNull
      public Unit call() throws Exception {
        final SupportSQLiteStatement _stmt = __preparedStmtOfPruneWanFlaps.acquire();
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
          __preparedStmtOfPruneWanFlaps.release(_stmt);
        }
      }
    }, $completion);
  }

  @Override
  public Flow<List<NetworkTransitionEntity>> observeRecent() {
    final String _sql = "SELECT * FROM network_transitions ORDER BY timestampMs DESC LIMIT 100";
    final RoomSQLiteQuery _statement = RoomSQLiteQuery.acquire(_sql, 0);
    return CoroutinesRoom.createFlow(__db, false, new String[] {"network_transitions"}, new Callable<List<NetworkTransitionEntity>>() {
      @Override
      @NonNull
      public List<NetworkTransitionEntity> call() throws Exception {
        final Cursor _cursor = DBUtil.query(__db, _statement, false, null);
        try {
          final int _cursorIndexOfEventId = CursorUtil.getColumnIndexOrThrow(_cursor, "eventId");
          final int _cursorIndexOfPeerId = CursorUtil.getColumnIndexOrThrow(_cursor, "peerId");
          final int _cursorIndexOfPeerName = CursorUtil.getColumnIndexOrThrow(_cursor, "peerName");
          final int _cursorIndexOfFromRoute = CursorUtil.getColumnIndexOrThrow(_cursor, "fromRoute");
          final int _cursorIndexOfToRoute = CursorUtil.getColumnIndexOrThrow(_cursor, "toRoute");
          final int _cursorIndexOfSummary = CursorUtil.getColumnIndexOrThrow(_cursor, "summary");
          final int _cursorIndexOfLatencyMs = CursorUtil.getColumnIndexOrThrow(_cursor, "latencyMs");
          final int _cursorIndexOfRouteDetail = CursorUtil.getColumnIndexOrThrow(_cursor, "routeDetail");
          final int _cursorIndexOfTimestampMs = CursorUtil.getColumnIndexOrThrow(_cursor, "timestampMs");
          final List<NetworkTransitionEntity> _result = new ArrayList<NetworkTransitionEntity>(_cursor.getCount());
          while (_cursor.moveToNext()) {
            final NetworkTransitionEntity _item;
            final String _tmpEventId;
            _tmpEventId = _cursor.getString(_cursorIndexOfEventId);
            final String _tmpPeerId;
            _tmpPeerId = _cursor.getString(_cursorIndexOfPeerId);
            final String _tmpPeerName;
            _tmpPeerName = _cursor.getString(_cursorIndexOfPeerName);
            final String _tmpFromRoute;
            _tmpFromRoute = _cursor.getString(_cursorIndexOfFromRoute);
            final String _tmpToRoute;
            _tmpToRoute = _cursor.getString(_cursorIndexOfToRoute);
            final String _tmpSummary;
            _tmpSummary = _cursor.getString(_cursorIndexOfSummary);
            final Integer _tmpLatencyMs;
            if (_cursor.isNull(_cursorIndexOfLatencyMs)) {
              _tmpLatencyMs = null;
            } else {
              _tmpLatencyMs = _cursor.getInt(_cursorIndexOfLatencyMs);
            }
            final String _tmpRouteDetail;
            _tmpRouteDetail = _cursor.getString(_cursorIndexOfRouteDetail);
            final long _tmpTimestampMs;
            _tmpTimestampMs = _cursor.getLong(_cursorIndexOfTimestampMs);
            _item = new NetworkTransitionEntity(_tmpEventId,_tmpPeerId,_tmpPeerName,_tmpFromRoute,_tmpToRoute,_tmpSummary,_tmpLatencyMs,_tmpRouteDetail,_tmpTimestampMs);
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
