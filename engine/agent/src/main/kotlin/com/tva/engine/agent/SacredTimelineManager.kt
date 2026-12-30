package com.tva.engine.agent

import com.tva.core.database.dao.SiteHealthDao
import com.tva.core.database.dao.TimelineSnapshotDao
import com.tva.core.database.dao.WatchHistoryDao
import com.tva.core.database.entity.SiteHealthEntity
import com.tva.core.database.entity.TimelineSnapshotEntity
import com.tva.core.database.entity.WatchHistoryEntity
import com.tva.core.model.HealthReport
import com.tva.core.model.SiteConfig
import com.tva.core.model.TimelineAuditSummary
import com.tva.core.model.TimelineSnapshot
import com.tva.core.model.TvBoxConfig
import com.tva.core.model.WatchHistoryItem
import com.tva.engine.tvbox.BuiltInSourceIndexes
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages active video sources, one-click built-in index scanning,
 * real playback health audits, version backups (rollback), and watch history.
 */
@Singleton
class SacredTimelineManager @Inject constructor(
    private val snapshotDao: TimelineSnapshotDao,
    private val siteHealthDao: SiteHealthDao,
    private val watchHistoryDao: WatchHistoryDao,
    private val sourceManager: TvBoxSourceManager,
    private val healthProber: SiteHealthProber,
) {
    fun observeActiveSnapshot(): Flow<TimelineSnapshot?> =
        snapshotDao.observeActive().map { it?.toModel() }

    fun observeSnapshots(): Flow<List<TimelineSnapshot>> =
        snapshotDao.observeAll().map { list -> list.map { it.toModel() } }

    fun observeSiteHealth(): Flow<List<HealthReport>> =
        siteHealthDao.observeAll().map { list -> list.map { it.toModel() } }

    fun observeActiveSites(): Flow<List<SiteConfig>> =
        snapshotDao.observeActive().map { entity ->
            if (entity == null) emptyList()
            else sourceManager.filterSupportedVodSites(sourceManager.decodeStoredConfig(entity.configJson))
        }

    fun observeWatchHistory(limit: Int = 20): Flow<List<WatchHistoryItem>> =
        watchHistoryDao.observeRecent(limit).map { list ->
            list.map {
                WatchHistoryItem(
                    mediaKey = it.mediaKey,
                    siteKey = it.siteKey,
                    vodId = it.vodId,
                    title = it.title,
                    posterUrl = it.posterUrl,
                    episodeName = it.episodeName,
                    positionMs = it.positionMs,
                    durationMs = it.durationMs,
                    updatedAtEpochMs = it.updatedAtEpochMs,
                )
            }
        }

    suspend fun recordWatchProgress(
        siteKey: String,
        vodId: String,
        title: String,
        posterUrl: String,
        episodeName: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (siteKey.isBlank() || vodId.isBlank()) return
        watchHistoryDao.upsert(
            WatchHistoryEntity(
                mediaKey = "$siteKey:$vodId",
                siteKey = siteKey,
                vodId = vodId,
                title = title,
                posterUrl = posterUrl,
                episodeName = episodeName,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun getActiveConfig(): TvBoxConfig? {
        val active = snapshotDao.getActive() ?: return null
        return sourceManager.decodeStoredConfig(active.configJson)
    }

    /**
     * One-click auto-setup using built-in default public community index URLs (no API Key needed).
     * Tries each built-in index (CDN primary + GitHub raw fallback) until it finds verified playable sites.
     */
    suspend fun autoFindFromBuiltInIndexes(
        onProgress: (String) -> Unit = {},
    ): Result<TimelineAuditSummary> {
        var lastError: Throwable? = null
        for (preset in BuiltInSourceIndexes.defaults) {
            onProgress("正在扫描「${preset.name}」并检测播放线路…")
            val candidates = listOfNotNull(
                preset.url.takeIf { it.isNotBlank() },
                preset.fallbackUrl.takeIf { it.isNotBlank() },
            )
            for (url in candidates) {
                val res = importAndAudit(
                    input = url,
                    label = "自动优选 · ${preset.name.substringBefore(" (")}",
                    runProbe = true,
                )
                val summary = res.getOrNull()
                if (summary != null && summary.healthySites > 0) {
                    return Result.success(summary)
                }
                lastError = res.exceptionOrNull() ?: lastError
            }
        }
        return Result.failure(
            lastError ?: IllegalStateException("默认公开源列表暂时均不可用，请点击「AI 全网找新源」自动搜索最新片源"),
        )
    }

    suspend fun importAndAudit(
        input: String,
        label: String = "导入片源",
        runProbe: Boolean = true,
    ): Result<TimelineAuditSummary> = runCatching {
        val (parsedConfig, _) = sourceManager.loadConfigFromInput(input).getOrThrow()
        val supportedSites = sourceManager.filterSupportedVodSites(parsedConfig)
        require(supportedSites.isNotEmpty()) {
            "该配置中未找到可直接播放的影视站点（共解析 ${parsedConfig.sites.size} 条）"
        }

        val sourceUrl = if (input.trim().startsWith("http", ignoreCase = true)) input.trim() else "local://pasted-json"

        val outcome = if (runProbe) {
            healthProber.auditConfig(parsedConfig)
        } else {
            val now = System.currentTimeMillis()
            val quickReports = supportedSites.map {
                HealthReport(
                    siteKey = it.key,
                    siteName = it.name,
                    reachable = true,
                    playSuccessRate = 1f,
                    avgTtffMs = -1L,
                    healthScore = 60f,
                    checkedAtEpochMs = now,
                    note = "快速导入（暂未测速）",
                )
            }
            ConfigProbeOutcome(
                prunedConfig = parsedConfig.copy(sites = supportedSites),
                reports = quickReports,
                healthyCount = supportedSites.size,
                prunedCount = 0,
                avgHealthScore = 60f,
            )
        }

        val configToCommit = if (outcome.healthyCount > 0) outcome.prunedConfig else parsedConfig.copy(sites = supportedSites)
        val encodedJson = sourceManager.encodeConfig(configToCommit)

        siteHealthDao.clearAll()
        siteHealthDao.upsertAll(outcome.reports.map { it.toEntity() })

        val versionId = snapshotDao.commitNewActive(
            TimelineSnapshotEntity(
                label = label,
                sourceUrl = sourceUrl,
                configJson = encodedJson,
                activeSiteCount = configToCommit.sites.size,
                avgHealthScore = outcome.avgHealthScore,
                createdAtEpochMs = System.currentTimeMillis(),
                active = true,
            ),
        )

        TimelineAuditSummary(
            sourceUrl = sourceUrl,
            totalSites = supportedSites.size,
            healthySites = outcome.healthyCount,
            prunedSites = outcome.prunedCount,
            avgHealthScore = outcome.avgHealthScore,
            snapshotVersionId = versionId,
            reports = outcome.reports,
        )
    }

    suspend fun reAuditActiveTimeline(): Result<TimelineAuditSummary> = runCatching {
        val active = snapshotDao.getActive() ?: error("当前还没有配置任何片源")
        val config = sourceManager.decodeStoredConfig(active.configJson)
        val outcome = healthProber.auditConfig(config)

        siteHealthDao.clearAll()
        siteHealthDao.upsertAll(outcome.reports.map { it.toEntity() })

        val committedId = if (outcome.healthyCount > 0) {
            snapshotDao.commitNewActive(
                TimelineSnapshotEntity(
                    label = "片源检测 (${outcome.healthyCount}个可用)",
                    sourceUrl = active.sourceUrl,
                    configJson = sourceManager.encodeConfig(outcome.prunedConfig),
                    activeSiteCount = outcome.healthyCount,
                    avgHealthScore = outcome.avgHealthScore,
                    createdAtEpochMs = System.currentTimeMillis(),
                    active = true,
                ),
            )
        } else {
            active.versionId
        }

        TimelineAuditSummary(
            sourceUrl = active.sourceUrl,
            totalSites = outcome.reports.size,
            healthySites = outcome.healthyCount,
            prunedSites = outcome.prunedCount,
            avgHealthScore = outcome.avgHealthScore,
            snapshotVersionId = committedId,
            reports = outcome.reports,
        )
    }

    suspend fun rollbackTo(versionId: Long): Result<TimelineSnapshot> = runCatching {
        snapshotDao.activateVersion(versionId)
        val active = snapshotDao.getActive() ?: error("历史版本 #$versionId 不存在")
        active.toModel()
    }

    private fun TimelineSnapshotEntity.toModel() = TimelineSnapshot(
        versionId = versionId,
        label = label,
        sourceUrl = sourceUrl,
        configJson = configJson,
        activeSiteCount = activeSiteCount,
        avgHealthScore = avgHealthScore,
        createdAtEpochMs = createdAtEpochMs,
        active = active,
    )

    private fun SiteHealthEntity.toModel() = HealthReport(
        siteKey = siteKey,
        siteName = siteName,
        reachable = reachable,
        playSuccessRate = playSuccessRate,
        avgTtffMs = avgTtffMs,
        healthScore = healthScore,
        checkedAtEpochMs = checkedAtEpochMs,
        note = note,
    )

    private fun HealthReport.toEntity() = SiteHealthEntity(
        siteKey = siteKey,
        siteName = siteName,
        reachable = reachable,
        playSuccessRate = playSuccessRate,
        avgTtffMs = avgTtffMs,
        healthScore = healthScore,
        checkedAtEpochMs = checkedAtEpochMs,
        note = note,
    )
}
