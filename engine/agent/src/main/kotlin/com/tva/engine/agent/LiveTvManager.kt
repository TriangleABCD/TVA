package com.tva.engine.agent

import com.tva.core.database.dao.LivePlaylistDao
import com.tva.core.database.entity.LivePlaylistEntity
import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.LiveChannel
import com.tva.core.model.LiveChannelEpg
import com.tva.core.model.LiveChannelGroup
import com.tva.core.model.LiveChannelLine
import com.tva.core.model.LivePlaylistSummary
import com.tva.core.model.LlmConfig
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.tvbox.BuiltInLiveIndexes
import com.tva.engine.tvbox.EpgClient
import com.tva.engine.tvbox.IptvPlaylistParser
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

data class ActiveLivePlaylist(
    val label: String,
    val sourceUrl: String,
    val epgUrl: String,
    val channels: List<LiveChannel>,
    val groups: List<LiveChannelGroup>,
    val updatedAtEpochMs: Long,
)

/**
 * Manages IPTV Live TV playlists:
 * - Auto-discovery from active TVBox config `lives` or built-in public CDN IPTV lists
 * - Custom M3U / TXT import
 * - Multi-line merging + concurrent L1 stream probing to prune dead channels/lines
 * - Optional AI grouping for uncategorized channels + EPG lookup
 */
@Singleton
class LiveTvManager @Inject constructor(
    private val livePlaylistDao: LivePlaylistDao,
    private val sourceManager: TvBoxSourceManager,
    private val timelineManager: SacredTimelineManager,
    private val playlistParser: IptvPlaylistParser,
    private val epgClient: EpgClient,
    private val playbackProbe: PlaybackProbe,
    private val llmClient: OpenAiCompatibleClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun observeActivePlaylist(): Flow<ActiveLivePlaylist?> =
        livePlaylistDao.observeActive().map { entity ->
            if (entity == null) return@map null
            val channels = runCatching {
                json.decodeFromString(ListSerializer(LiveChannel.serializer()), entity.channelsJson)
            }.getOrDefault(emptyList())
            ActiveLivePlaylist(
                label = entity.label,
                sourceUrl = entity.sourceUrl,
                epgUrl = entity.epgUrl,
                channels = channels,
                groups = playlistParser.groupChannels(channels),
                updatedAtEpochMs = entity.updatedAtEpochMs,
            )
        }

    suspend fun getActivePlaylist(): ActiveLivePlaylist? {
        val entity = livePlaylistDao.getActive() ?: return null
        val channels = runCatching {
            json.decodeFromString(ListSerializer(LiveChannel.serializer()), entity.channelsJson)
        }.getOrDefault(emptyList())
        return ActiveLivePlaylist(
            label = entity.label,
            sourceUrl = entity.sourceUrl,
            epgUrl = entity.epgUrl,
            channels = channels,
            groups = playlistParser.groupChannels(channels),
            updatedAtEpochMs = entity.updatedAtEpochMs,
        )
    }

    /**
     * One-click auto-load for TV users:
     * 1) Checks active TVBox config `lives` first (if present)
     * 2) Falls back to built-in China-direct public IPTV CDN lists
     */
    suspend fun autoLoadDefaultLiveSources(
        onProgress: (String) -> Unit = {},
    ): Result<LivePlaylistSummary> {
        val candidates = mutableListOf<Triple<String, String, String>>()
        // Try fast China-direct IPv4 CDN public lists first (~1s load time)
        BuiltInLiveIndexes.defaults.forEach { preset ->
            preset.urls.forEach { url ->
                candidates += Triple(preset.name, url, preset.epgUrl)
            }
        }
        // Fallback to any live URLs bundled inside the active TVBox config
        val activeTvBox = timelineManager.getActiveConfig()
        activeTvBox?.lives.orEmpty().forEach { live ->
            if (live.url.startsWith("http://", ignoreCase = true) || live.url.startsWith("https://", ignoreCase = true)) {
                candidates += Triple(
                    "片源自带直播 · ${live.name}",
                    live.url,
                    live.epg.ifBlank { BuiltInLiveIndexes.DEFAULT_DIYP_EPG_URL },
                )
            }
        }

        var lastError: Throwable? = null
        for ((label, url, epg) in candidates) {
            onProgress("正在加载并快速测活「$label」…")
            val res = importPlaylist(
                input = url,
                label = label,
                epgOverride = epg,
                runQuickClean = true,
            )
            val summary = res.getOrNull()
            if (summary != null && summary.reachableChannels > 0) {
                return Result.success(summary)
            }
            lastError = res.exceptionOrNull() ?: lastError
        }
        return Result.failure(lastError ?: IllegalStateException("暂时无法连接公开直播源，请检查网络或在手机助手中粘贴直播源链接"))
    }

    /**
     * Imports either an HTTP(S) M3U/TXT URL or raw pasted M3U/TXT playlist text.
     */
    suspend fun importPlaylist(
        input: String,
        label: String = "自定义直播源",
        epgOverride: String = "",
        runQuickClean: Boolean = false,
        llmConfig: LlmConfig? = null,
    ): Result<LivePlaylistSummary> = runCatching {
        val trimmed = input.trim()
        require(trimmed.isNotBlank()) { "请输入直播源链接（M3U / TXT）或粘贴频道列表" }

        val (rawText, sourceUrl) = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            sourceManager.fetchRawText(trimmed).getOrThrow() to trimmed
        } else {
            trimmed to "local://pasted-live"
        }

        val parsed = playlistParser.parse(rawText)
        require(parsed.channels.isNotEmpty()) { "未解析到有效直播频道，请确认是 M3U 或 TXT 直播源格式" }

        val epgUrl = epgOverride.ifBlank { parsed.epgUrl }.ifBlank { BuiltInLiveIndexes.DEFAULT_DIYP_EPG_URL }
        var finalChannels = parsed.channels
        var prunedLines = 0

        if (runQuickClean) {
            val cleaned = probeAndCleanChannelList(finalChannels, maxChannelsToProbe = 32, maxConcurrency = 10)
            val verifiedAlive = cleaned.first.count { ch -> ch.lines.any { it.latencyMs > 0L && it.reachable } }
            require(verifiedAlive > 0) { "该直播源前 32 个频道暂不可播，自动尝试下一个源" }
            finalChannels = cleaned.first
            prunedLines = cleaned.second
        }

        if (llmConfig != null && llmConfig.isConfigured) {
            finalChannels = aiRegroupUncategorized(llmConfig, finalChannels)
        }

        saveActivePlaylist(
            label = label,
            sourceUrl = sourceUrl,
            epgUrl = epgUrl,
            channels = finalChannels,
        )

        LivePlaylistSummary(
            sourceLabel = label,
            sourceUrl = sourceUrl,
            totalRawEntries = parsed.totalRawEntries,
            uniqueChannels = finalChannels.size,
            reachableChannels = finalChannels.size,
            prunedLines = prunedLines,
            epgUrl = epgUrl,
        )
    }

    /**
     * Probes currently saved channels concurrently, sorts fastest lines first,
     * removes unreachable lines/channels, and optionally runs AI categorization on ungrouped channels.
     */
    suspend fun cleanActivePlaylist(
        llmConfig: LlmConfig? = null,
        maxChannelsToProbe: Int = 60,
        onProgress: (String) -> Unit = {},
    ): Result<LivePlaylistSummary> = runCatching {
        val active = getActivePlaylist() ?: error("当前还没有加载任何直播源")
        onProgress("正在并发检测直播频道可播性（共 ${active.channels.size} 个频道）…")

        val (cleanedChannels, prunedLines) = probeAndCleanChannelList(
            channels = active.channels,
            maxChannelsToProbe = maxChannelsToProbe,
        )
        require(cleanedChannels.isNotEmpty()) { "本轮测活未检测到可播线路，已保留原频道列表未覆盖" }

        val groupedChannels = if (llmConfig != null && llmConfig.isConfigured) {
            onProgress("AI 正在整理未分组频道分类…")
            aiRegroupUncategorized(llmConfig, cleanedChannels)
        } else {
            cleanedChannels
        }

        saveActivePlaylist(
            label = "${active.label.substringBefore(" (已清洗)")} (已清洗)",
            sourceUrl = active.sourceUrl,
            epgUrl = active.epgUrl,
            channels = groupedChannels,
        )

        LivePlaylistSummary(
            sourceLabel = active.label,
            sourceUrl = active.sourceUrl,
            totalRawEntries = active.channels.sumOf { it.lines.size },
            uniqueChannels = groupedChannels.size,
            reachableChannels = groupedChannels.size,
            prunedLines = prunedLines,
            epgUrl = active.epgUrl,
        )
    }

    suspend fun probeAndCleanChannelList(
        channels: List<LiveChannel>,
        maxChannelsToProbe: Int = 60,
        maxConcurrency: Int = 8,
    ): Pair<List<LiveChannel>, Int> = coroutineScope {
        val semaphore = Semaphore(maxConcurrency)
        val toProbe = channels.take(maxChannelsToProbe)
        val untouched = channels.drop(maxChannelsToProbe)

        var totalPrunedLines = 0
        val probedResults = toProbe.map { ch ->
            async(Dispatchers.IO) {
                val checkedLines = ch.lines.take(4).map { line ->
                    semaphore.withPermit {
                        val headers = buildMap {
                            if (line.userAgent.isNotBlank()) put("User-Agent", line.userAgent)
                            if (line.referer.isNotBlank()) put("Referer", line.referer)
                        }
                        val probe = playbackProbe.probeL1(line.url, headers)
                        line.copy(
                            latencyMs = probe.ttffMs,
                            reachable = probe.playable,
                        )
                    }
                }
                val extraLines = ch.lines.drop(4)
                val alive = checkedLines.filter { it.reachable }.sortedBy { it.latencyMs }
                val deadCount = checkedLines.size - alive.size
                Triple(ch, alive + extraLines, deadCount)
            }
        }.awaitAll()

        val kept = mutableListOf<LiveChannel>()
        probedResults.forEach { (channel, validLines, deadCount) ->
            totalPrunedLines += deadCount
            if (validLines.isNotEmpty()) {
                kept += channel.copy(lines = validLines)
            }
        }
        (kept + untouched) to totalPrunedLines
    }

    private suspend fun aiRegroupUncategorized(
        config: LlmConfig,
        channels: List<LiveChannel>,
    ): List<LiveChannel> {
        val uncategorized = channels.filter { it.groupName == "综合频道" }.take(30)
        if (uncategorized.size < 3) return channels

        val names = uncategorized.joinToString("、") { it.name }
        val resp = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(
                    role = AgentRole.SYSTEM,
                    content = """
                        你是电视直播频道分类助手。请把输入的频道名归类到以下固定中文分组之一：
                        央视频道、卫视频道、影视频道、体育赛事、少儿动漫、新闻资讯、地方频道、综合频道。
                        仅输出 JSON 对象：{"频道名": "分组名"}，不要输出多余文字。
                    """.trimIndent(),
                ),
                AgentMessage(role = AgentRole.USER, content = "频道列表：$names"),
            ),
            useSmartModel = false,
            temperature = 0.1,
        ).getOrNull()?.content.orEmpty()

        val mapping = runCatching {
            val cleaned = resp.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val obj = json.parseToJsonElement(cleaned).jsonObject
            obj.entries.associate { (k, v) -> k.trim() to v.jsonPrimitive.contentOrNull.orEmpty().trim() }
        }.getOrDefault(emptyMap())

        if (mapping.isEmpty()) return channels
        return channels.map { ch ->
            val mapped = mapping[ch.name]
            if (ch.groupName == "综合频道" && !mapped.isNullOrBlank()) {
                ch.copy(groupName = mapped)
            } else {
                ch
            }
        }
    }

    suspend fun fetchChannelEpg(channel: LiveChannel, epgUrl: String): LiveChannelEpg =
        epgClient.fetchChannelEpg(
            channelName = channel.tvgName.ifBlank { channel.name },
            epgBaseUrl = epgUrl.ifBlank { BuiltInLiveIndexes.DEFAULT_DIYP_EPG_URL },
        )

    private suspend fun saveActivePlaylist(
        label: String,
        sourceUrl: String,
        epgUrl: String,
        channels: List<LiveChannel>,
    ) {
        val encoded = json.encodeToString(ListSerializer(LiveChannel.serializer()), channels)
        livePlaylistDao.upsert(
            LivePlaylistEntity(
                id = "active",
                label = label,
                sourceUrl = sourceUrl,
                epgUrl = epgUrl,
                channelsJson = encoded,
                channelCount = channels.size,
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }
}
