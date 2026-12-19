package org.fossify.gallery.metadata.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FavoriteLocationEntity::class,
        DeviceTemplateEntity::class,
        MetadataTemplateEntity::class,
        EditHistoryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MetadataDatabase : RoomDatabase() {
    abstract fun favoriteLocationDao(): FavoriteLocationDao
    abstract fun deviceTemplateDao(): DeviceTemplateDao
    abstract fun metadataTemplateDao(): MetadataTemplateDao
    abstract fun editHistoryDao(): EditHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: MetadataDatabase? = null

        fun getInstance(context: Context): MetadataDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MetadataDatabase::class.java,
                    "metagallery_metadata.db"
                ).fallbackToDestructiveMigration(true).build().also { INSTANCE = it }
            }
        }
    }
}
