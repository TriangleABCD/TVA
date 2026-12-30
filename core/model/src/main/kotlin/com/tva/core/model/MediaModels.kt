package com.tva.core.model

import kotlinx.serialization.Serializable

@Serializable
data class VodCategory(
    val typeId: String,
    val typeName: String,
)

@Serializable
data class VodItem(
    val id: String,
    val siteKey: String,
    val siteName: String = "",
    val title: String,
    val posterUrl: String = "",
    val remarks: String = "",
    val year: String = "",
    val rating: String = "",
    val synopsis: String = "",
    val reasonTag: String = "",
)

@Serializable
data class VodEpisode(
    val name: String,
    val url: String,
)

@Serializable
data class VodPlayGroup(
    val flag: String,
    val episodes: List<VodEpisode>,
    val pruned: Boolean = false,
    val pruneReason: String = "",
    val score: Float = 50f,
)

@Serializable
data class VodDetail(
    val id: String,
    val siteKey: String,
    val siteName: String,
    val title: String,
    val posterUrl: String = "",
    val year: String = "",
    val area: String = "",
    val genre: String = "",
    val rating: String = "",
    val actors: String = "",
    val director: String = "",
    val remarks: String = "",
    val synopsis: String = "",
    val playGroups: List<VodPlayGroup> = emptyList(),
)

@Serializable
data class HomeContentResult(
    val siteKey: String,
    val siteName: String,
    val categories: List<VodCategory> = emptyList(),
    val items: List<VodItem> = emptyList(),
)

@Serializable
data class SiteConfig(
    val key: String,
    val name: String,
    val type: Int = 1, // 0=xml(cms), 1=json(cms), 3=spider/quickjs
    val api: String,
    val searchable: Boolean = true,
    val quickSearch: Boolean = true,
    val ext: String = "",
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class TvBoxConfig(
    val sites: List<SiteConfig> = emptyList(),
    val lives: List<LiveSourceConfig> = emptyList(),
    val spider: String = "",
    val wallpaper: String = "",
)

@Serializable
data class LiveSourceConfig(
    val name: String,
    val url: String,
    val epg: String = "",
)

@Serializable
data class StreamCandidate(
    val siteKey: String,
    val siteName: String,
    val label: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val resolutionTag: String = "",
    val ttffMs: Long = -1L,
    val healthScore: Float = 0f,
    val pruned: Boolean = false,
    val pruneReason: String = "",
)

@Serializable
data class HealthReport(
    val siteKey: String,
    val siteName: String,
    val reachable: Boolean,
    val playSuccessRate: Float,
    val avgTtffMs: Long,
    val healthScore: Float,
    val checkedAtEpochMs: Long,
    val note: String = "",
)

@Serializable
data class TimelineSnapshot(
    val versionId: Long = 0L,
    val label: String,
    val sourceUrl: String = "",
    val configJson: String,
    val activeSiteCount: Int,
    val avgHealthScore: Float,
    val createdAtEpochMs: Long,
    val active: Boolean = false,
)

@Serializable
data class TimelineAuditSummary(
    val sourceUrl: String,
    val totalSites: Int,
    val healthySites: Int,
    val prunedSites: Int,
    val avgHealthScore: Float,
    val snapshotVersionId: Long? = null,
    val reports: List<HealthReport> = emptyList(),
)

@Serializable
data class WatchHistoryItem(
    val mediaKey: String,
    val siteKey: String,
    val vodId: String,
    val title: String,
    val posterUrl: String = "",
    val episodeName: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translatedText: String? = null,
)
