package com.tva.core.model

import kotlinx.serialization.Serializable

@Serializable
data class FuzzySearchResult(
    val query: String,
    val inferredTitles: List<String> = emptyList(),
    val explanation: String = "",
    val playableHits: List<VodItem> = emptyList(),
)

@Serializable
data class VerifiedRecommendationResult(
    val sceneLabel: String,
    val summary: String = "",
    val items: List<VodItem> = emptyList(),
)

@Serializable
data class CompanionQaAnswer(
    val question: String,
    val answer: String,
    val followUpChips: List<String> = emptyList(),
    val spoilerProtected: Boolean = true,
)

@Serializable
data class AdSkipInterval(
    val startMs: Long,
    val endMs: Long,
    val reason: String = "中插广告",
)

@Serializable
data class RemoteSubtitleCandidate(
    val id: String,
    val url: String,
    val langCode: String,
    val langLabel: String,
    val sourceLabel: String = "OpenSubtitles",
)

@Serializable
data class AutoSubtitleSearchResult(
    val imdbId: String,
    val resolvedTitle: String,
    val season: Int? = null,
    val episode: Int? = null,
    val candidates: List<RemoteSubtitleCandidate> = emptyList(),
)
