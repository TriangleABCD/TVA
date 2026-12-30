package com.tva.engine.agent

import com.tva.core.model.HealthReport
import com.tva.core.model.SiteConfig
import com.tva.core.model.TvBoxConfig
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.tvbox.SourcePruner
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

data class ConfigProbeOutcome(
    val prunedConfig: TvBoxConfig,
    val reports: List<HealthReport>,
    val healthyCount: Int,
    val prunedCount: Int,
    val avgHealthScore: Float,
)

/**
 * Real end-to-end TVBox site health prober:
 * Home list -> Detail -> Extract clean play URL -> PlaybackProbe L1 HLS/HTTP segment check -> Weighted score.
 */
@Singleton
class SiteHealthProber @Inject constructor(
    private val sourceManager: TvBoxSourceManager,
    private val playbackProbe: PlaybackProbe,
    private val pruner: SourcePruner,
) {
    suspend fun probeSite(site: SiteConfig): HealthReport {
        val now = System.currentTimeMillis()

        // Fast-check if site name itself is obvious gambling/ad spam
        val nameCheck = pruner.evaluate(
            com.tva.core.model.StreamCandidate(
                siteKey = site.key,
                siteName = site.name,
                label = site.name,
                url = site.api,
            ),
        )
        if (nameCheck.pruned) {
            return HealthReport(
                siteKey = site.key,
                siteName = site.name,
                reachable = false,
                playSuccessRate = 0f,
                avgTtffMs = -1L,
                healthScore = 0f,
                checkedAtEpochMs = now,
                note = "已剪枝：${nameCheck.pruneReason}",
            )
        }

        val homeResult = withTimeoutOrNull(7_000L) {
            sourceManager.fetchHome(site)
        } ?: return HealthReport(
            siteKey = site.key,
            siteName = site.name,
            reachable = false,
            playSuccessRate = 0f,
            avgTtffMs = -1L,
            healthScore = 0f,
            checkedAtEpochMs = now,
            note = "接口响应超时",
        )

        val home = homeResult.getOrElse { ex ->
            return HealthReport(
                siteKey = site.key,
                siteName = site.name,
                reachable = false,
                playSuccessRate = 0f,
                avgTtffMs = -1L,
                healthScore = 0f,
                checkedAtEpochMs = now,
                note = "接口异常: ${(ex.message ?: "未知错误").take(40)}",
            )
        }

        if (home.items.isEmpty()) {
            return HealthReport(
                siteKey = site.key,
                siteName = site.name,
                reachable = true,
                playSuccessRate = 0f,
                avgTtffMs = -1L,
                healthScore = 10f,
                checkedAtEpochMs = now,
                note = "列表为空",
            )
        }

        // Sample up to 2 VOD items to verify real stream playback
        val samples = home.items.take(2)
        var probedStreams = 0
        var playableStreams = 0
        var totalTtff = 0L
        var hlsDetected = false
        var cleanGroups = 0

        for (item in samples) {
            val detail = withTimeoutOrNull(6_000L) {
                sourceManager.fetchDetail(site, item.id).getOrNull()
            } ?: continue

            val bestGroup = detail.playGroups.firstOrNull { !it.pruned } ?: detail.playGroups.firstOrNull()
            val sampleEpisode = bestGroup?.episodes?.firstOrNull() ?: continue
            if (bestGroup != null && !bestGroup.pruned) cleanGroups++

            probedStreams++
            val probe = playbackProbe.probeL1(sampleEpisode.url, site.headers)
            if (probe.playable) {
                playableStreams++
                totalTtff += probe.ttffMs
                if (probe.isHls) hlsDetected = true
            }
        }

        val playRate = if (probedStreams > 0) playableStreams.toFloat() / probedStreams else 0f
        val avgTtff = if (playableStreams > 0) totalTtff / playableStreams else -1L

        val speedScore = when {
            avgTtff in 1..600 -> 100f
            avgTtff in 601..1500 -> 80f
            avgTtff in 1501..3000 -> 55f
            avgTtff > 3000 -> 30f
            else -> 0f
        }
        val resolutionScore = if (hlsDetected) 85f else if (playableStreams > 0) 70f else 20f
        val cleanlinessScore = if (cleanGroups > 0) 90f else 40f

        val finalScore = (
            0.35f * (playRate * 100f) +
                0.25f * speedScore +
                0.20f * resolutionScore +
                0.20f * cleanlinessScore
            ).coerceIn(0f, 100f)

        val note = when {
            playableStreams > 0 -> "实测可播 · ${avgTtff}ms · ${home.items.size}条片源"
            probedStreams > 0 -> "列表可达但播放流探测失败"
            else -> "列表可达但未提取到直链"
        }

        return HealthReport(
            siteKey = site.key,
            siteName = site.name,
            reachable = true,
            playSuccessRate = playRate,
            avgTtffMs = avgTtff,
            healthScore = finalScore,
            checkedAtEpochMs = now,
            note = note,
        )
    }

    suspend fun auditConfig(
        config: TvBoxConfig,
        maxSitesToProbe: Int = 20,
        maxConcurrency: Int = 4,
    ): ConfigProbeOutcome = coroutineScope {
        val supported = sourceManager.filterSupportedVodSites(config).take(maxSitesToProbe)
        val semaphore = Semaphore(maxConcurrency)

        val reports = supported.map { site ->
            async(Dispatchers.IO) {
                semaphore.withPermit { probeSite(site) }
            }
        }.awaitAll().sortedByDescending { it.healthScore }

        val reportMap = reports.associateBy { it.siteKey }
        val healthySites = supported
            .filter { (reportMap[it.key]?.healthScore ?: 0f) >= 35f }
            .sortedByDescending { reportMap[it.key]?.healthScore ?: 0f }

        // Keep at least reachable sites if strict playback probes all failed (e.g. geo/header sites)
        val finalSites = healthySites.ifEmpty {
            supported
                .filter { reportMap[it.key]?.reachable == true }
                .sortedByDescending { reportMap[it.key]?.healthScore ?: 0f }
        }

        val avgScore = if (finalSites.isNotEmpty()) {
            finalSites.mapNotNull { reportMap[it.key]?.healthScore }.average().toFloat()
        } else {
            0f
        }

        ConfigProbeOutcome(
            prunedConfig = config.copy(sites = finalSites),
            reports = reports,
            healthyCount = finalSites.size,
            prunedCount = (supported.size - finalSites.size).coerceAtLeast(0),
            avgHealthScore = avgScore,
        )
    }
}
