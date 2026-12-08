package rocks.urzahil.cadence.data.local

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
    version = 6,
    exportSchema = true
)
@TypeConverters(CadenceTypeConverters::class)
abstract class CadenceDatabase : RoomDatabase() {
    abstract fun podcastDao(): PodcastDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun pendingActionDao(): PendingActionDao

    companion object {
        const val DATABASE_NAME = "cadence.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE episodes ADD COLUMN playedAtEpochMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Episode keys become feed-scoped (`<feedUrl>::<guid>`) so identical RSS guids from
         * different shows no longer collide. Keys that already carry the prefix (the old
         * audio-URL fallback) are left untouched. Schema is otherwise unchanged.
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    UPDATE episodes
                    SET guid = podcastFeedUrl || '::' || guid
                    WHERE substr(guid, 1, length(podcastFeedUrl) + 2) != podcastFeedUrl || '::'
                    """.trimIndent()
                )
            }
        }

        /** Adds the user's own Up Next order; every existing episode starts unordered. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE episodes ADD COLUMN upNextRank INTEGER")
            }
        }

        /**
         * Adds the HTTP validators used for conditional feed fetches. Both start null, so the
         * first refresh after the upgrade is unconditional and fills them in.
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE podcasts ADD COLUMN etag TEXT")
                db.execSQL("ALTER TABLE podcasts ADD COLUMN lastModified TEXT")
            }
        }

        /** Remembers auto-downloads deferred until an allowed network; none are pending yet. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE episodes ADD COLUMN autoDownloadPending INTEGER NOT NULL DEFAULT 0")
            }
        }

        val ALL_MIGRATIONS: Array<Migration> =
            arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)

        fun create(context: Context, name: String = DATABASE_NAME): CadenceDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CadenceDatabase::class.java,
                name
            ).addMigrations(*ALL_MIGRATIONS)
                .build()
    }
}
