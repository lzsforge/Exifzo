package org.fossify.gallery.metadata.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "favorite_locations", indices = [Index("groupName"), Index("isPinned")])
data class FavoriteLocationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val alias: String = "",
    val groupName: String = "常用",
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val address: String = "",
    val country: String = "",
    val province: String = "",
    val city: String = "",
    val note: String = "",
    val matchRadiusMeters: Int = 50,
    val isPinned: Boolean = false,
    val useCount: Int = 0,
    val lastUsedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "device_templates")
data class DeviceTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val make: String = "",
    val model: String = "",
    val lensMake: String = "",
    val lensModel: String = "",
    val lensSpecification: String = "",
    val bodySerial: String = "",
    val lensSerial: String = "",
    val software: String = "",
    val artist: String = "",
    val copyright: String = "",
    val note: String = "",
    val isBuiltIn: Boolean = false,
    val useCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "metadata_templates")
data class MetadataTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val fillMissingOnly: Boolean = false,
    val payloadJson: String,
    val useCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "edit_history", indices = [Index("mediaPath"), Index("batchTaskId"), Index("timestamp")])
data class EditHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaPath: String,
    val fileName: String,
    val batchTaskId: String? = null,
    val summary: String,
    val beforeSnapshotJson: String,
    val afterSnapshotJson: String,
    val backupMode: Int,
    val backupFilePath: String? = null,
    val canUndo: Boolean = true,
    val undoneAt: Long? = null,
    val timestamp: Long = System.currentTimeMillis()
)
