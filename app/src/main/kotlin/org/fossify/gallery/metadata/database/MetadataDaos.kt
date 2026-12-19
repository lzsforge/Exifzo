package org.fossify.gallery.metadata.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface FavoriteLocationDao {
    @Query("SELECT * FROM favorite_locations ORDER BY isPinned DESC, useCount DESC, createdAt DESC")
    suspend fun getAll(): List<FavoriteLocationEntity>

    @Query("SELECT * FROM favorite_locations WHERE name LIKE '%' || :q || '%' OR alias LIKE '%' || :q || '%' OR address LIKE '%' || :q || '%' OR groupName LIKE '%' || :q || '%' ORDER BY isPinned DESC, useCount DESC")
    suspend fun search(q: String): List<FavoriteLocationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: FavoriteLocationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<FavoriteLocationEntity>)

    @Update
    suspend fun update(entity: FavoriteLocationEntity)

    @Delete
    suspend fun delete(entity: FavoriteLocationEntity)

    @Query("UPDATE favorite_locations SET useCount = useCount + 1, lastUsedAt = :ts WHERE id = :id")
    suspend fun markUsed(id: Long, ts: Long = System.currentTimeMillis())
}

@Dao
interface DeviceTemplateDao {
    @Query("SELECT * FROM device_templates ORDER BY useCount DESC, isBuiltIn ASC, name ASC")
    suspend fun getAll(): List<DeviceTemplateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DeviceTemplateEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<DeviceTemplateEntity>)

    @Update
    suspend fun update(entity: DeviceTemplateEntity)

    @Delete
    suspend fun delete(entity: DeviceTemplateEntity)

    @Query("UPDATE device_templates SET useCount = useCount + 1 WHERE id = :id")
    suspend fun markUsed(id: Long)
}

@Dao
interface MetadataTemplateDao {
    @Query("SELECT * FROM metadata_templates ORDER BY useCount DESC, createdAt DESC")
    suspend fun getAll(): List<MetadataTemplateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MetadataTemplateEntity): Long

    @Update
    suspend fun update(entity: MetadataTemplateEntity)

    @Delete
    suspend fun delete(entity: MetadataTemplateEntity)

    @Query("UPDATE metadata_templates SET useCount = useCount + 1 WHERE id = :id")
    suspend fun markUsed(id: Long)
}

@Dao
interface EditHistoryDao {
    @Query("SELECT * FROM edit_history ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 200): List<EditHistoryEntity>

    @Query("SELECT * FROM edit_history WHERE mediaPath = :path ORDER BY timestamp DESC")
    suspend fun getByPath(path: String): List<EditHistoryEntity>

    @Query("SELECT * FROM edit_history WHERE batchTaskId = :batchId ORDER BY timestamp DESC")
    suspend fun getByBatchId(batchId: String): List<EditHistoryEntity>

    @Query("SELECT * FROM edit_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): EditHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: EditHistoryEntity): Long

    @Query("UPDATE edit_history SET canUndo = 0, undoneAt = :ts WHERE id = :id")
    suspend fun markUndone(id: Long, ts: Long = System.currentTimeMillis())

    @Query("DELETE FROM edit_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM edit_history WHERE timestamp < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
