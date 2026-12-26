package dev.signalengine.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

enum class FtsMode {
    FTS5,
    FTS4,
    NONE,
}

@Database(
    entities = [
        SourceEntity::class,
        RawItemEntity::class,
        StoryClusterEntity::class,
        ClusterItemCrossRef::class,
        WatchlistEntity::class,
        SyncRunEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class SignalDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun rawItemDao(): RawItemDao
    abstract fun storyClusterDao(): StoryClusterDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun syncRunDao(): SyncRunDao

    @Volatile
    var activeFtsMode: FtsMode = FtsMode.NONE
        internal set

    private class FtsCallback(
        private val onModeDetected: (FtsMode) -> Unit,
    ) : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            ensureFtsObjects(db)
        }

        override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            ensureFtsObjects(db)
        }

        private fun ensureFtsObjects(db: SupportSQLiteDatabase) {
            val mode = try {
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
                FtsMode.FTS5
            } catch (_: Throwable) {
                try {
                    db.execSQL(
                        """
                        CREATE VIRTUAL TABLE IF NOT EXISTS story_clusters_fts USING fts4(
                            cluster_id,
                            clean_headline,
                            takeaway,
                            tags_text,
                            tokenize=unicode61
                        )
                        """.trimIndent(),
                    )
                    FtsMode.FTS4
                } catch (_: Throwable) {
                    FtsMode.NONE
                }
            }

            onModeDetected(mode)
            if (mode == FtsMode.NONE) return

            runCatching {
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
    }

    companion object {
        private const val DATABASE_NAME = "signal_engine.db"

        fun create(context: Context): SignalDatabase {
            lateinit var instance: SignalDatabase
            var detectedMode = FtsMode.NONE
            instance = Room.databaseBuilder(
                context.applicationContext,
                SignalDatabase::class.java,
                DATABASE_NAME,
            )
                .addCallback(
                    FtsCallback { mode ->
                        detectedMode = mode
                        runCatching { instance.activeFtsMode = mode }
                    },
                )
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
            instance.activeFtsMode = detectedMode
            return instance
        }
    }
}
