package org.aptura.player.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Current schema version. Bump it together with a new migration in [ApturaDatabase.ALL_MIGRATIONS]. */
const val APTURA_DB_VERSION = 11

/**
 * Local Room SQLite database for Aptura Video Player.
 * Zero network, local offline storage only (DEC-001, ADR-004).
 */
@Database(
    entities = [MediaItemEntity::class, BookmarkEntity::class, PlaylistEntity::class, PlaylistItemEntity::class],
    version = APTURA_DB_VERSION,
    exportSchema = true // schemas/ is committed; migrations are checked against it (see ApturaDatabaseMigrationTest)
)
abstract class ApturaDatabase : RoomDatabase() {

    abstract fun mediaItemDao(): MediaItemDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        private const val DATABASE_NAME = "aptura_media.db"

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN isMissing INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN resizeMode TEXT NOT NULL DEFAULT 'FIT'")
                db.execSQL("ALTER TABLE media_items ADD COLUMN playbackSpeed REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN decoderStrategy INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN audioDelayMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN subtitleDelayMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN customTitle TEXT")
                db.execSQL("ALTER TABLE media_items ADD COLUMN isHidden INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Until now "decoderStrategy = 0" meant both "Auto" and "never chosen", so the Settings default could
                // not apply. A flag makes "the user chose this for this video" explicit. A non-zero value can only
                // have been a choice, so those rows keep it; a 0 becomes "follow the default".
                db.execSQL("ALTER TABLE media_items ADD COLUMN decoderOverridden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE media_items SET decoderOverridden = 1 WHERE decoderStrategy != 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_uri` ON `media_items` (`uri`)")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN audioDelayOverridden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE media_items SET audioDelayOverridden = 1 WHERE audioDelayMs != 0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Separate explicit per-video FIT / 1.0x overrides from unset rows that follow Settings defaults (audit PLY-18).
                db.execSQL("ALTER TABLE media_items ADD COLUMN resizeModeOverridden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE media_items SET resizeModeOverridden = 1 WHERE resizeMode != 'FIT'")
                db.execSQL("ALTER TABLE media_items ADD COLUMN speedOverridden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE media_items SET speedOverridden = 1 WHERE ABS(playbackSpeed - 1.0) > 0.001")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `createdAtSec` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`playlistId` INTEGER NOT NULL, `mediaUri` TEXT NOT NULL, `position` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId_position` " +
                        "ON `playlist_items` (`playlistId`, `position`)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_mediaUri` ON `playlist_items` (`mediaUri`)")
            }
        }

        /** Every migration, in order. A schema bump without a matching entry here fails the migration-chain test. */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11
        )

        @Volatile
        private var INSTANCE: ApturaDatabase? = null

        fun getInstance(context: Context): ApturaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ApturaDatabase::class.java,
                    DATABASE_NAME
                )
                .addMigrations(*ALL_MIGRATIONS)
                // A forgotten migration must fail loudly (and in the chain test), not silently wipe the user's
                // watch history, resume positions and bookmarks. Only the pre-migration v1 and downgrades may reset.
                .fallbackToDestructiveMigrationFrom(true, 1)
                .fallbackToDestructiveMigrationOnDowngrade(true)
                .build()
                .also { INSTANCE = it }
            }
        }
    }
}
