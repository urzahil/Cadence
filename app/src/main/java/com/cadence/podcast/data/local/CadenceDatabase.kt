package com.cadence.podcast.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class CadenceTypeConverters {
    @TypeConverter
    fun fromDownloadState(value: DownloadState): String = value.name

    @TypeConverter
    fun toDownloadState(value: String): DownloadState =
        runCatching { DownloadState.valueOf(value) }.getOrDefault(DownloadState.NONE)
}

@Database(
    entities = [
        PodcastEntity::class,
        EpisodeEntity::class,
        PendingGPodderActionEntity::class,
        PendingSubscriptionChangeEntity::class
    ],
    version = 2,
    exportSchema = false
)
@TypeConverters(CadenceTypeConverters::class)
abstract class CadenceDatabase : RoomDatabase() {
    abstract fun podcastDao(): PodcastDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun pendingActionDao(): PendingActionDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE episodes ADD COLUMN playedAtEpochMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): CadenceDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CadenceDatabase::class.java,
                "cadence.db"
            ).addMigrations(MIGRATION_1_2)
                .build()
    }
}
