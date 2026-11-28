package com.aprax.teledrive.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransferDao {

    @Query("SELECT * FROM transfers ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfers WHERE state IN ('QUEUED','RUNNING') ORDER BY updatedAt DESC")
    fun observeActive(): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfers ORDER BY updatedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfers WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): TransferEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(transfer: TransferEntity)

    @Query("UPDATE transfers SET bytesTransferred = :bytes, state = :state, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateProgress(id: String, bytes: Long, state: String, updatedAt: Long)

    @Query("UPDATE transfers SET state = :state, errorMessage = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateState(id: String, state: String, error: String?, updatedAt: Long)

    @Query("DELETE FROM transfers WHERE state IN ('COMPLETED','CANCELLED')")
    suspend fun clearFinished()

    @Query("DELETE FROM transfers WHERE id = :id")
    suspend fun deleteById(id: String)
}
