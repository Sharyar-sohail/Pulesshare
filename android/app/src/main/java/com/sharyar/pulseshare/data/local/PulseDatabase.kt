package com.sharyar.pulseshare.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        ContactEntity::class,
        MessageEntity::class,
        GroupEntity::class,
        FileTransferEntity::class,
        ReceivedFileEntity::class,
        NetworkTransitionEntity::class,
        CallLogEntity::class,
        OfflineOutboxEntity::class,
        BackupEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class PulseDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun messageDao(): MessageDao
    abstract fun groupDao(): GroupDao
    abstract fun fileTransferDao(): FileTransferDao
    abstract fun receivedFileDao(): ReceivedFileDao
    abstract fun networkTransitionDao(): NetworkTransitionDao
    abstract fun callLogDao(): CallLogDao
    abstract fun offlineOutboxDao(): OfflineOutboxDao
    abstract fun backupDao(): BackupDao

    companion object {
        @Volatile
        private var instance: PulseDatabase? = null

        fun getInstance(context: Context, passphraseBytes: ByteArray): PulseDatabase {
            return instance ?: synchronized(this) {
                instance ?: run {
                    System.loadLibrary("sqlcipher")
                    val factory = SupportOpenHelperFactory(passphraseBytes)
                    Room.databaseBuilder(
                        context.applicationContext,
                        PulseDatabase::class.java,
                        "pulseshare_encrypted.db"
                    )
                        .openHelperFactory(factory)
                        .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                        .fallbackToDestructiveMigration()
                        .build()
                        .also { instance = it }
                }
            }
        }
    }
}
