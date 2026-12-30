package com.tva.core.model

import kotlinx.serialization.Serializable

@Serializable
data class VodItem(
    val id: String,
    val siteKey: String,
    val title: String,
    val posterUrl: String = "",
    val remarks: String = "",
    val year: String = "",
    val rating: String = "",
    val synopsis: String = "",
    val reasonTag: String = "",
)

@Serializable
data class SiteConfig(
    val key: String,
    val name: String,
    val type: Int = 1, // 0=xml, 1=json(cms), 3=spider/quickjs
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
data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translatedText: String? = null,
)
