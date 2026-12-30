package com.tva.core.model

import kotlinx.serialization.Serializable

@Serializable
data class LiveChannelLine(
    val url: String,
    val label: String = "默认线路",
    val userAgent: String = "",
    val referer: String = "",
    val latencyMs: Long = -1L,
    val reachable: Boolean = true,
)

@Serializable
data class LiveChannel(
    val id: String,
    val name: String,
    val groupName: String = "综合频道",
    val logoUrl: String = "",
    val tvgId: String = "",
    val tvgName: String = "",
    val lines: List<LiveChannelLine> = emptyList(),
)

@Serializable
data class LiveChannelGroup(
    val name: String,
    val channels: List<LiveChannel> = emptyList(),
)

@Serializable
data class EpgProgram(
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
) {
    fun isLiveAt(nowMs: Long): Boolean = nowMs in startEpochMs until endEpochMs
}

@Serializable
data class LiveChannelEpg(
    val channelName: String,
    val current: EpgProgram? = null,
    val next: EpgProgram? = null,
)

@Serializable
data class LivePlaylistSummary(
    val sourceLabel: String,
    val sourceUrl: String = "",
    val totalRawEntries: Int = 0,
    val uniqueChannels: Int = 0,
    val reachableChannels: Int = 0,
    val prunedLines: Int = 0,
    val epgUrl: String = "",
)

@Serializable
data class QuickJsSpiderRecord(
    val siteKey: String,
    val siteName: String = "",
    val allowedDomain: String = "",
    val targetUrl: String = "",
    val version: Int = 1,
    val scriptCode: String,
    val previousScriptCode: String? = null,
    val updatedAtEpochMs: Long = 0L,
    val lastHealNote: String = "",
)

@Serializable
data class SpiderSelfHealResult(
    val siteKey: String,
    val success: Boolean,
    val newVersion: Int = 0,
    val summary: String,
    val diffText: String = "",
    val homePassed: Boolean = false,
    val searchPassed: Boolean = false,
    val playPassed: Boolean = false,
)
