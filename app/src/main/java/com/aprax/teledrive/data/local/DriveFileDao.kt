package com.aprax.teledrive.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Queries over the local metadata index.
 *
 * Every observable list here excludes trashed rows by default: the trash has its
 * own query, and a soft-deleted file must not reappear in the drive. Trashed rows
 * are only ever returned by [observeTrash].
 */
@Dao
interface DriveFileDao {

    // ------------------------------------------------------------------- lists

    @Query(
        """
        SELECT * FROM drive_files
        WHERE parentFolderId IS NULL AND isTrashed = 0
        ORDER BY isFolder DESC, name COLLATE NOCASE ASC
        """
    )
    fun observeRootItems(): Flow<List<DriveFileEntity>>

    @Query("SELECT * FROM drive_files WHERE isTrashed = 0 ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DriveFileEntity>>

    @Query(
        """
        SELECT * FROM drive_files
        WHERE parentFolderId = :parentId AND isTrashed = 0
        ORDER BY isFolder DESC, name COLLATE NOCASE ASC
        """
    )
    fun observeChildren(parentId: String): Flow<List<DriveFileEntity>>

    @Query("SELECT * FROM drive_files WHERE isFavorite = 1 AND isTrashed = 0 ORDER BY isFolder DESC, name COLLATE NOCASE ASC")
    fun observeFavorites(): Flow<List<DriveFileEntity>>

    @Query("SELECT * FROM drive_files WHERE isTrashed = 1 ORDER BY trashedAt DESC")
    fun observeTrash(): Flow<List<DriveFileEntity>>

    /**
     * Every folder row in the index, for the "Move to..." destination picker.
     *
     * Deliberately unfiltered by parent: the picker needs the whole tree, and it
     * lays the rows out itself.
     */
    @Query("SELECT * FROM drive_files WHERE isFolder = 1 AND isTrashed = 0 ORDER BY name COLLATE NOCASE ASC")
    fun observeFolders(): Flow<List<DriveFileEntity>>

    /** One-shot read of the trash, for the "empty trash" sweep. */
    @Query("SELECT * FROM drive_files WHERE isTrashed = 1 ORDER BY trashedAt DESC")
    suspend fun trashedSnapshot(): List<DriveFileEntity>

    @Query("SELECT * FROM drive_files WHERE isTrashed = 0 ORDER BY updatedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DriveFileEntity>>

    @Query(
        """
        SELECT * FROM drive_files
        WHERE isTrashed = 0 AND name LIKE '%' || :query || '%'
        ORDER BY isFolder DESC, name COLLATE NOCASE ASC
        """
    )
    fun search(query: String): Flow<List<DriveFileEntity>>

    // ------------------------------------------------------------------ lookups

    @Query("SELECT * FROM drive_files WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): DriveFileEntity?

    @Query("SELECT * FROM drive_files WHERE parentFolderId = :parentId AND isTrashed = 0")
    suspend fun childrenOf(parentId: String): List<DriveFileEntity>

    /**
     * Every row below [rootId], including nested folders, collected with a
     * recursive CTE. A folder can be nested arbitrarily deep, so walking the tree
     * query-by-query would be both slower and racy; SQLite does it in one pass.
     */
    @Query(
        """
        WITH RECURSIVE sub(id) AS (
            SELECT id FROM drive_files WHERE parentFolderId = :rootId
            UNION ALL
            SELECT f.id FROM drive_files f JOIN sub ON f.parentFolderId = sub.id
        )
        SELECT * FROM drive_files WHERE id IN (SELECT id FROM sub)
        """
    )
    suspend fun descendantsOf(rootId: String): List<DriveFileEntity>

    /** Ids of [rootId] and everything beneath it, used for folder deletion. */
    @Query(
        """
        WITH RECURSIVE sub(id) AS (
            SELECT :rootId
            UNION ALL
            SELECT f.id FROM drive_files f JOIN sub ON f.parentFolderId = sub.id
        )
        SELECT id FROM sub
        """
    )
    suspend fun subtreeIds(rootId: String): List<String>

    /**
     * [id] followed by every ancestor held in the trash.
     *
     * [restore] needs this: putting one file back while the folder that contains it
     * is still trashed would hide the file again, so the chain has to come back too.
     */
    @Query(
        """
        WITH RECURSIVE up(id) AS (
            SELECT :id
            UNION
            SELECT c.parentFolderId
            FROM drive_files c
            JOIN up ON c.id = up.id
            JOIN drive_files p ON p.id = c.parentFolderId
            WHERE p.isTrashed = 1
        )
        SELECT id FROM up
        """
    )
    suspend fun trashedChainIds(id: String): List<String>

    /** Folder rows strictly below [rootId], for a sweep that must not drop a parent first. */
    @Query(
        """
        WITH RECURSIVE sub(id) AS (
            SELECT id FROM drive_files WHERE parentFolderId = :rootId
            UNION ALL
            SELECT f.id FROM drive_files f JOIN sub ON f.parentFolderId = sub.id
        )
        SELECT * FROM drive_files
        WHERE id IN (SELECT id FROM sub) AND isFolder = 1
        """
    )
    suspend fun folderDescendants(rootId: String): List<DriveFileEntity>

    /** A folder name already used in [parentId], for the "New folder" dialog. */
    @Query(
        """
        SELECT COUNT(*) FROM drive_files
        WHERE (:parentId IS NULL OR parentFolderId = :parentId)
          AND name = :name AND isTrashed = 0
        """
    )
    suspend fun countNamed(parentId: String?, name: String): Int

    // ------------------------------------------------------------------- stats

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM drive_files WHERE isTrashed = 0")
    fun observeTotalSize(): Flow<Long>

    @Query("SELECT COUNT(*) FROM drive_files WHERE isTrashed = 0")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM drive_files WHERE isFolder = 1 AND isTrashed = 0")
    fun observeFolderCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM drive_files WHERE isFavorite = 1 AND isTrashed = 0")
    fun observeFavoriteCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM drive_files WHERE isTrashed = 1")
    fun observeTrashCount(): Flow<Int>

    /** Sum of one content type, so the Home screen can draw a real breakdown. */
    @Query(
        """
        SELECT COALESCE(SUM(sizeBytes), 0) FROM drive_files
        WHERE isTrashed = 0 AND isFolder = 0 AND mimeType LIKE :mimePrefix || '%'
        """
    )
    fun observeSizeOfType(mimePrefix: String): Flow<Long>

    // ------------------------------------------------------------------ writes

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(file: DriveFileEntity)

    @Query("UPDATE drive_files SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE drive_files SET parentFolderId = :parentId, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setParent(id: String, parentId: String?, updatedAt: Long)

    /**
     * Re-attaches rows whose parent folder row no longer exists to the drive root.
     *
     * The index is a cache of the channel, so a dangling parent means the row is
     * invisible in every folder view while its bytes are still perfectly fine in
     * Telegram. Earlier builds could leave exactly that behind by deleting a folder
     * row without its children. Healing on startup costs one UPDATE and makes those
     * files reachable again instead of silently lost.
     *
     * A parent that still exists but is trashed is left alone on purpose: its
     * children must stay hidden until the folder is restored.
     *
     * @return the number of rows that were moved to the root.
     */
    @Query(
        """
        UPDATE drive_files SET parentFolderId = NULL
        WHERE parentFolderId IS NOT NULL
          AND parentFolderId NOT IN (SELECT id FROM drive_files WHERE isFolder = 1)
        """
    )
    suspend fun reparentOrphans(): Int

    /**
     * Lifts the trashed children of [folderId] to the drive root.
     *
     * Used before a folder row is deleted: those children were skipped by the sweep
     * (they are already in the trash) and would otherwise point at a folder that no
     * longer exists, which no list can show.
     *
     * @return the number of rows that were moved.
     */
    @Query(
        """
        UPDATE drive_files SET parentFolderId = NULL
        WHERE parentFolderId = :folderId AND isTrashed = 1
        """
    )
    suspend fun reparentTrashedChildren(folderId: String): Int

    @Query("UPDATE drive_files SET isFavorite = :favorite, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean, updatedAt: Long)

    @Query("UPDATE drive_files SET isTrashed = :trashed, trashedAt = :trashedAt WHERE id IN (:ids)")
    suspend fun setTrashed(ids: List<String>, trashed: Boolean, trashedAt: Long?)

    @Query("DELETE FROM drive_files WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM drive_files WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}