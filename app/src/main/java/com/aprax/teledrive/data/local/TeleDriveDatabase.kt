package com.aprax.teledrive.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Local metadata index. It is a pure metadata cache: file bytes always live in
 * the Telegram channel, never here.
 */
@Database(
    entities = [DriveFileEntity::class, TransferEntity::class],
    version = 1,
    exportSchema = false
)
abstract class TeleDriveDatabase : RoomDatabase() {

    abstract fun driveFileDao(): DriveFileDao
    abstract fun transferDao(): TransferDao

    companion object {
        @Volatile
        private var instance: TeleDriveDatabase? = null

        fun get(context: Context): TeleDriveDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TeleDriveDatabase::class.java,
                    "teledrive.db"
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}
