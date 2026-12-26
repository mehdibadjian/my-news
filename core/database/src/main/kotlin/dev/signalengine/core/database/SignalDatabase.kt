package dev.signalengine.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SourceEntity::class,
        RawItemEntity::class,
        StoryClusterEntity::class,
        ClusterItemCrossRef::class,
        WatchlistEntity::class,
        SyncRunEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class SignalDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun rawItemDao(): RawItemDao
    abstract fun storyClusterDao(): StoryClusterDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun syncRunDao(): SyncRunDao

    private class Fts5Callback : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            ensureFts5Objects(db)
        }

        override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            ensureFts5Objects(db)
        }

        private fun ensureFts5Objects(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS story_clusters_fts USING fts5(
                    cluster_id UNINDEXED,
                    clean_headline,
                    takeaway,
                    tags_text
                )
                """.trimIndent(),
            )

            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS story_clusters_ai AFTER INSERT ON story_clusters BEGIN
                    INSERT INTO story_clusters_fts(cluster_id, clean_headline, takeaway, tags_text)
                    VALUES (NEW.id, NEW.cleanHeadline, NEW.takeaway, NEW.tagsJson);
                END
                """.trimIndent(),
            )

            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS story_clusters_ad AFTER DELETE ON story_clusters BEGIN
                    DELETE FROM story_clusters_fts WHERE cluster_id = OLD.id;
                END
                """.trimIndent(),
            )

            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS story_clusters_au AFTER UPDATE ON story_clusters BEGIN
                    DELETE FROM story_clusters_fts WHERE cluster_id = OLD.id;
                    INSERT INTO story_clusters_fts(cluster_id, clean_headline, takeaway, tags_text)
                    VALUES (NEW.id, NEW.cleanHeadline, NEW.takeaway, NEW.tagsJson);
                END
                """.trimIndent(),
            )
        }
    }

    companion object {
        private const val DATABASE_NAME = "signal_engine.db"

        fun create(context: Context): SignalDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                SignalDatabase::class.java,
                DATABASE_NAME,
            )
                .addCallback(Fts5Callback())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}
