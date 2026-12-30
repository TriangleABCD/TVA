package com.tva.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.tva.core.database.entity.LivePlaylistEntity
import com.tva.core.database.entity.QuickJsSpiderEntity
import com.tva.core.database.entity.SiteHealthEntity
import com.tva.core.database.entity.SubtitleCacheEntity
import com.tva.core.database.entity.TimelineSnapshotEntity
import com.tva.core.database.entity.WatchHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TimelineSnapshotDao {
    @Query("SELECT * FROM timeline_snapshots ORDER BY versionId DESC")
    fun observeAll(): Flow<List<TimelineSnapshotEntity>>

    @Query("SELECT * FROM timeline_snapshots WHERE active = 1 LIMIT 1")
    fun observeActive(): Flow<TimelineSnapshotEntity?>

    @Query("SELECT * FROM timeline_snapshots WHERE active = 1 LIMIT 1")
    suspend fun getActive(): TimelineSnapshotEntity?

    @Query("SELECT * FROM timeline_snapshots ORDER BY versionId DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 10): List<TimelineSnapshotEntity>

    @Query("UPDATE timeline_snapshots SET active = 0")
    suspend fun clearActiveFlags()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TimelineSnapshotEntity): Long

    @Query("UPDATE timeline_snapshots SET active = 1 WHERE versionId = :versionId")
    suspend fun markActive(versionId: Long)

    @Transaction
    suspend fun commitNewActive(entity: TimelineSnapshotEntity): Long {
        clearActiveFlags()
        return insert(entity.copy(active = true))
    }

    @Transaction
    suspend fun activateVersion(versionId: Long) {
        clearActiveFlags()
        markActive(versionId)
    }
}

@Dao
interface SiteHealthDao {
    @Query("SELECT * FROM site_health ORDER BY healthScore DESC")
    fun observeAll(): Flow<List<SiteHealthEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SiteHealthEntity>)

    @Query("DELETE FROM site_health")
    suspend fun clearAll()
}

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY updatedAtEpochMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<WatchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: WatchHistoryEntity)

    @Query("DELETE FROM watch_history WHERE mediaKey = :mediaKey")
    suspend fun deleteByKey(mediaKey: String)

    @Query("DELETE FROM watch_history")
    suspend fun clearAll()
}

@Dao
interface SubtitleCacheDao {
    @Query("SELECT * FROM subtitle_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): SubtitleCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: SubtitleCacheEntity)
}

@Dao
interface QuickJsSpiderDao {
    @Query("SELECT * FROM quickjs_spiders ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<QuickJsSpiderEntity>>

    @Query("SELECT * FROM quickjs_spiders ORDER BY updatedAtEpochMs DESC")
    suspend fun getAll(): List<QuickJsSpiderEntity>

    @Query("SELECT * FROM quickjs_spiders WHERE siteKey = :siteKey LIMIT 1")
    suspend fun get(siteKey: String): QuickJsSpiderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: QuickJsSpiderEntity)
}

@Dao
interface LivePlaylistDao {
    @Query("SELECT * FROM live_playlists WHERE id = 'active' LIMIT 1")
    fun observeActive(): Flow<LivePlaylistEntity?>

    @Query("SELECT * FROM live_playlists WHERE id = 'active' LIMIT 1")
    suspend fun getActive(): LivePlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LivePlaylistEntity)
}
