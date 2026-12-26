package dev.signalengine.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY tier ASC, name ASC")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY tier ASC, name ASC")
    suspend fun getAll(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE enabled = 1 ORDER BY tier ASC, name ASC")
    suspend fun getEnabled(): List<SourceEntity>

    @Query("SELECT COUNT(*) FROM sources")
    suspend fun getCount(): Int

    @Upsert
    suspend fun upsert(source: SourceEntity)

    @Upsert
    suspend fun upsertAll(sources: List<SourceEntity>)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE sources SET etag = :etag, lastModified = :lastModified WHERE id = :sourceId")
    suspend fun updateCacheHeaders(sourceId: String, etag: String?, lastModified: String?)
}

@Dao
interface RawItemDao {
    @Upsert
    suspend fun upsertAll(items: List<RawItemEntity>)

    @Query(
        """
        SELECT canonicalUrlHash FROM raw_items
        WHERE fetchedAtEpochMs >= :cutoffMs OR publishedAtEpochMs >= :cutoffMs
        """
    )
    suspend fun getUrlHashesSince(cutoffMs: Long): List<String>

    @Query(
        """
        SELECT * FROM raw_items
        WHERE publishedAtEpochMs >= :cutoffMs OR fetchedAtEpochMs >= :cutoffMs
        ORDER BY publishedAtEpochMs DESC
        """
    )
    suspend fun getSince(cutoffMs: Long): List<RawItemEntity>

    @Query("DELETE FROM raw_items WHERE fetchedAtEpochMs < :cutoffMs AND publishedAtEpochMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}

@Dao
interface StoryClusterDao {
    @RawQuery
    suspend fun searchByFts5(query: SupportSQLiteQuery): List<StoryClusterEntity>

    @Query("SELECT * FROM story_clusters ORDER BY finalScore DESC, publishedAtEpochMs DESC")
    fun observeAll(): Flow<List<StoryClusterEntity>>

    @Query("SELECT * FROM story_clusters ORDER BY finalScore DESC, publishedAtEpochMs DESC LIMIT :limit")
    fun observeLatest(limit: Int): Flow<List<StoryClusterEntity>>

    @Query("SELECT * FROM story_clusters WHERE digestDate = :digestDate ORDER BY finalScore DESC, publishedAtEpochMs DESC")
    fun observeByDate(digestDate: String): Flow<List<StoryClusterEntity>>

    @Query("SELECT * FROM story_clusters WHERE primaryCategory = :category ORDER BY finalScore DESC, publishedAtEpochMs DESC")
    fun observeByCategory(category: String): Flow<List<StoryClusterEntity>>

    @Query("SELECT * FROM story_clusters WHERE isSaved = 1 ORDER BY publishedAtEpochMs DESC, finalScore DESC")
    fun observeSaved(): Flow<List<StoryClusterEntity>>

    @Query("SELECT * FROM story_clusters WHERE publishedAtEpochMs >= :cutoffMs ORDER BY finalScore DESC, publishedAtEpochMs DESC")
    fun observeSince(cutoffMs: Long): Flow<List<StoryClusterEntity>>

    @Query("SELECT * FROM story_clusters WHERE publishedAtEpochMs >= :cutoffMs ORDER BY finalScore DESC, publishedAtEpochMs DESC")
    suspend fun getSince(cutoffMs: Long): List<StoryClusterEntity>

    @Query("SELECT * FROM story_clusters WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): StoryClusterEntity?

    @Query(
        """
        SELECT * FROM story_clusters
        WHERE cleanHeadline LIKE '%' || :query || '%'
           OR takeaway LIKE '%' || :query || '%'
           OR tagsJson LIKE '%' || :query || '%'
        ORDER BY finalScore DESC, publishedAtEpochMs DESC
        LIMIT :limit
        """
    )
    suspend fun searchLike(query: String, limit: Int): List<StoryClusterEntity>

    @Upsert
    suspend fun upsertAll(clusters: List<StoryClusterEntity>)

    @Upsert
    suspend fun upsertLinks(links: List<ClusterItemCrossRef>)

    @Transaction
    suspend fun upsertClustersWithLinks(
        clusters: List<StoryClusterEntity>,
        links: List<ClusterItemCrossRef>,
    ) {
        if (clusters.isNotEmpty()) {
            upsertAll(clusters)
        }
        if (links.isNotEmpty()) {
            upsertLinks(links)
        }
    }

    @Query("UPDATE story_clusters SET isSaved = NOT isSaved WHERE id = :clusterId")
    suspend fun toggleSaved(clusterId: String)

    @Query("DELETE FROM story_clusters WHERE publishedAtEpochMs < :cutoffMs AND isSaved = 0")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM cluster_items WHERE rawItemId NOT IN (SELECT id FROM raw_items)")
    suspend fun deleteOrphanedLinks()
}

@Dao
interface WatchlistDao {
    @Query("SELECT * FROM watchlists ORDER BY value ASC")
    fun observeAll(): Flow<List<WatchlistEntity>>

    @Query("SELECT * FROM watchlists ORDER BY value ASC")
    suspend fun getAll(): List<WatchlistEntity>

    @Upsert
    suspend fun upsert(entry: WatchlistEntity)

    @Query("DELETE FROM watchlists WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SyncRunDao {
    @Query("SELECT * FROM sync_runs ORDER BY startedAtEpochMs DESC LIMIT :limit")
    fun observeLatest(limit: Int): Flow<List<SyncRunEntity>>

    @Upsert
    suspend fun upsert(run: SyncRunEntity)

    @Query(
        """
        SELECT * FROM sync_runs
        WHERE status = 'COMPLETED'
          AND triggerType IN ('SCHEDULED', 'ONDEMAND_FULL')
        ORDER BY startedAtEpochMs DESC
        LIMIT 1
        """
    )
    suspend fun getLastCompletedFullRun(): SyncRunEntity?

    @Query(
        """
        SELECT * FROM sync_runs
        WHERE status = 'COMPLETED'
        ORDER BY startedAtEpochMs DESC
        LIMIT 1
        """
    )
    suspend fun getLastCompletedRun(): SyncRunEntity?

    @Query("DELETE FROM sync_runs WHERE startedAtEpochMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
