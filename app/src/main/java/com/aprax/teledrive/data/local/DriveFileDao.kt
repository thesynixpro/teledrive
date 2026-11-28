package com.aprax.teledrive.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DriveFileDao {

    @Query("SELECT * FROM drive_files WHERE parentFolderId IS NULL ORDER BY updatedAt DESC")
    fun observeRootFiles(): Flow<List<DriveFileEntity>>

    @Query("SELECT * FROM drive_files ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DriveFileEntity>>

    @Query("SELECT * FROM drive_files WHERE name LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    fun search(query: String): Flow<List<DriveFileEntity>>

    @Query("SELECT * FROM drive_files WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): DriveFileEntity?

    @Query("SELECT * FROM drive_files WHERE parentFolderId = :parentId ORDER BY updatedAt DESC")
    fun observeChildren(parentId: String): Flow<List<DriveFileEntity>>

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM drive_files")
    fun observeTotalSize(): Flow<Long>

    @Query("SELECT COUNT(*) FROM drive_files")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM drive_files ORDER BY updatedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DriveFileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(file: DriveFileEntity)

    @Query("UPDATE drive_files SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("DELETE FROM drive_files WHERE id = :id")
    suspend fun deleteById(id: String)
}
