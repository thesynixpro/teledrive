package com.aprax.teledrive.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local metadata index. It is a pure metadata cache: file bytes always live in
 * the Telegram channel, never here.
 *
 * Version history:
 *  - 1: files and transfers.
 *  - 2: folders, favourites and a soft-delete trash. Added as a real migration
 *    rather than a destructive one, because wiping the index would erase the
 *    user's whole file list while the files themselves stay in the channel.
 */
@Database(
    entities = [DriveFileEntity::class, TransferEntity::class],
    version = 2,
    exportSchema = false
)
abstract class TeleDriveDatabase : RoomDatabase() {

    abstract fun driveFileDao(): DriveFileDao
    abstract fun transferDao(): TransferDao

    companion object {
        @Volatile
        private var instance: TeleDriveDatabase? = null

        /** Adds the folder / favourite / trash columns an existing install lacks. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Every new column is NOT NULL with a default, so existing rows keep
                // their data and take the "not a folder, not a favourite, not
                // trashed" meaning without a second pass.
                db.execSQL("ALTER TABLE drive_files ADD COLUMN isFolder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE drive_files ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE drive_files ADD COLUMN isTrashed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE drive_files ADD COLUMN trashedAt INTEGER")
                // Room validates declared indices on open, so they must exist too.
                db.execSQL("CREATE INDEX IF NOT EXISTS index_drive_files_parentFolderId ON drive_files (parentFolderId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_drive_files_isTrashed ON drive_files (isTrashed)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_drive_files_isFavorite ON drive_files (isFavorite)")
            }
        }

        fun get(context: Context): TeleDriveDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TeleDriveDatabase::class.java,
                    "teledrive.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    // Only reached if a future version ships without its migration,
                    // or a downgrade happens. Losing the cache is recoverable — the
                    // files are still in the channel — so this stays as a guard.
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}