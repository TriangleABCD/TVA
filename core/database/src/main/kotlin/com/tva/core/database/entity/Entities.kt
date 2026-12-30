package com.tva.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "timeline_snapshots")
data class TimelineSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val versionId: Long = 0L,
    val label: String,
    val sourceUrl: String,
    val configJson: String,
    val activeSiteCount: Int,
    val avgHealthScore: Float,
    val createdAtEpochMs: Long,
    val active: Boolean,
)

@Entity(tableName = "site_health")
data class SiteHealthEntity(
    @PrimaryKey val siteKey: String,
    val siteName: String,
    val reachable: Boolean,
    val playSuccessRate: Float,
    val avgTtffMs: Long,
    val healthScore: Float,
    val checkedAtEpochMs: Long,
    val note: String,
)

@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val mediaKey: String,
    val siteKey: String,
    val vodId: String,
    val title: String,
    val posterUrl: String,
    val episodeName: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtEpochMs: Long,
)

@Entity(tableName = "subtitle_cache")
data class SubtitleCacheEntity(
    @PrimaryKey val cacheKey: String,
    val mediaKey: String,
    val targetLang: String,
    val translatedSrt: String,
    val createdAtEpochMs: Long,
)

@Entity(tableName = "quickjs_spiders")
data class QuickJsSpiderEntity(
    @PrimaryKey val siteKey: String,
    val version: Int,
    val scriptCode: String,
    val previousScriptCode: String?,
    val updatedAtEpochMs: Long,
    val lastHealNote: String,
)

@Entity(tableName = "live_playlists")
data class LivePlaylistEntity(
    @PrimaryKey val id: String = "active",
    val label: String,
    val sourceUrl: String,
    val epgUrl: String,
    val channelsJson: String,
    val channelCount: Int,
    val updatedAtEpochMs: Long,
)
