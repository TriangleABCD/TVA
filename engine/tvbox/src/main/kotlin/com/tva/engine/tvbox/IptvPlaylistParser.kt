package com.tva.engine.tvbox

import com.tva.core.model.LiveChannel
import com.tva.core.model.LiveChannelGroup
import com.tva.core.model.LiveChannelLine
import javax.inject.Inject
import javax.inject.Singleton

data class ParsedIptvPlaylist(
    val channels: List<LiveChannel>,
    val groups: List<LiveChannelGroup>,
    val epgUrl: String = "",
    val totalRawEntries: Int = 0,
)

/**
 * Parses standard IPTV playlists in both M3U/M3U8 (`#EXTM3U` / `#EXTINF`)
 * and Chinese TVBox/DIYP TXT (`分组,#genre#` + `频道名,URL1#URL2`) formats.
 * Automatically normalizes channel names and merges duplicate channels into
 * multi-line failover entries.
 */
@Singleton
class IptvPlaylistParser @Inject constructor() {

    private data class RawEntry(
        val rawName: String,
        val groupName: String,
        val url: String,
        val lineTag: String = "",
        val logoUrl: String = "",
        val tvgId: String = "",
        val tvgName: String = "",
        val userAgent: String = "",
        val referer: String = "",
    )

    fun parse(rawText: String): ParsedIptvPlaylist {
        val cleaned = rawText.removePrefix("\uFEFF").trim()
        if (cleaned.isBlank()) {
            return ParsedIptvPlaylist(channels = emptyList(), groups = emptyList())
        }
        return if (cleaned.contains("#EXTINF", ignoreCase = true) || cleaned.startsWith("#EXTM3U", ignoreCase = true)) {
            parseM3u(cleaned)
        } else {
            parseTxt(cleaned)
        }
    }

    private fun parseM3u(content: String): ParsedIptvPlaylist {
        val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        var epgUrl = ""
        val rawEntries = mutableListOf<RawEntry>()

        var pendingName = ""
        var pendingGroup = ""
        var pendingLogo = ""
        var pendingTvgId = ""
        var pendingTvgName = ""
        var pendingUa = ""
        var pendingReferer = ""

        for (line in lines) {
            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val found = extractAttr(line, "x-tvg-url").ifBlank { extractAttr(line, "url-tvg") }
                    if (found.isNotBlank()) {
                        epgUrl = found.substringBefore(",").trim()
                    }
                }

                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingTvgId = extractAttr(line, "tvg-id")
                    pendingTvgName = extractAttr(line, "tvg-name")
                    pendingLogo = extractAttr(line, "tvg-logo")
                    pendingGroup = extractAttr(line, "group-title")
                    pendingName = line.substringAfterLast(",", "").trim().ifBlank { pendingTvgName }
                    pendingUa = extractAttr(line, "http-user-agent").ifBlank { extractAttr(line, "user-agent") }
                    pendingReferer = extractAttr(line, "http-referrer").ifBlank { extractAttr(line, "http-referer") }
                }

                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substringAfter(":", "").trim()
                    when {
                        opt.startsWith("http-user-agent=", ignoreCase = true) ->
                            pendingUa = opt.substringAfter("=", "").trim()
                        opt.startsWith("http-referrer=", ignoreCase = true) ->
                            pendingReferer = opt.substringAfter("=", "").trim()
                    }
                }

                line.startsWith("#") -> Unit

                isSupportedStreamUrl(line) -> {
                    val (cleanUrl, dollarTag) = splitUrlAndTag(line)
                    if (pendingName.isNotBlank() && cleanUrl.isNotBlank()) {
                        rawEntries += RawEntry(
                            rawName = pendingName,
                            groupName = pendingGroup,
                            url = cleanUrl,
                            lineTag = dollarTag,
                            logoUrl = pendingLogo,
                            tvgId = pendingTvgId,
                            tvgName = pendingTvgName,
                            userAgent = pendingUa,
                            referer = pendingReferer,
                        )
                    }
                    pendingName = ""
                    pendingUa = ""
                    pendingReferer = ""
                }
            }
        }
        return mergeRawEntries(rawEntries, epgUrl)
    }

    private fun parseTxt(content: String): ParsedIptvPlaylist {
        var currentGroup = "综合频道"
        val rawEntries = mutableListOf<RawEntry>()

        content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .forEach { line ->
                val commaIdx = line.indexOf(',')
                if (commaIdx <= 0 || commaIdx >= line.lastIndex) return@forEach
                val left = line.substring(0, commaIdx).trim()
                val right = line.substring(commaIdx + 1).trim()
                if (right.equals("#genre#", ignoreCase = true)) {
                    currentGroup = left.ifBlank { "综合频道" }
                    return@forEach
                }

                // Multi-line entries separated by '#' (common in Chinese TVBox live lists)
                right.split("#")
                    .map { it.trim() }
                    .filter { isSupportedStreamUrl(it) }
                    .forEach { candidate ->
                        val (cleanUrl, dollarTag) = splitUrlAndTag(candidate)
                        if (left.isNotBlank() && cleanUrl.isNotBlank()) {
                            rawEntries += RawEntry(
                                rawName = left,
                                groupName = currentGroup,
                                url = cleanUrl,
                                lineTag = dollarTag,
                            )
                        }
                    }
            }

        return mergeRawEntries(rawEntries, epgUrl = "")
    }

    private fun mergeRawEntries(rawEntries: List<RawEntry>, epgUrl: String): ParsedIptvPlaylist {
        // Key by canonical channel name so duplicates across M3U/TXT merge into backup lines
        val byCanonical = LinkedHashMap<String, MutableList<RawEntry>>()
        for (entry in rawEntries) {
            if (isMetadataPlaceholderEntry(entry.rawName, entry.groupName)) continue
            val canonical = normalizeChannelName(entry.rawName)
            if (canonical.isBlank()) continue
            byCanonical.getOrPut(canonical) { mutableListOf() }.add(entry)
        }

        val channels = byCanonical.entries.mapIndexed { idx, (canonicalName, entries) ->
            val first = entries.first()
            val logo = entries.firstNotNullOfOrNull { it.logoUrl.takeIf(String::isNotBlank) }.orEmpty()
            val tvgId = entries.firstNotNullOfOrNull { it.tvgId.takeIf(String::isNotBlank) }.orEmpty()
            val tvgName = entries.firstNotNullOfOrNull { it.tvgName.takeIf(String::isNotBlank) }.orEmpty()
                .ifBlank { canonicalName }
            val resolvedGroup = resolveChannelGroup(canonicalName, first.groupName)

            val seenUrls = LinkedHashSet<String>()
            val mergedLines = mutableListOf<LiveChannelLine>()
            entries.forEach { e ->
                if (seenUrls.add(e.url)) {
                    val extractedTag = extractQualityOrNetTag(e.rawName, e.lineTag, e.url)
                    val label = if (extractedTag.isNotBlank()) {
                        "线路${mergedLines.size + 1} · $extractedTag"
                    } else {
                        "线路${mergedLines.size + 1}"
                    }
                    mergedLines += LiveChannelLine(
                        url = e.url,
                        label = label,
                        userAgent = e.userAgent,
                        referer = e.referer,
                    )
                }
            }

            // Prioritize IPv4 lines ahead of IPv6 literal URLs for maximum home TV box compatibility
            val orderedLines = mergedLines.sortedBy { line ->
                if (line.url.contains("[") && line.url.contains("]:")) 1 else 0
            }

            LiveChannel(
                id = "ch_${idx + 1}_${canonicalName.lowercase().replace(Regex("[^a-z0-9\\u4e00-\\u9fa5]+"), "_")}",
                name = canonicalName,
                groupName = resolvedGroup,
                logoUrl = logo,
                tvgId = tvgId,
                tvgName = tvgName,
                lines = orderedLines,
            )
        }

        val groups = groupChannels(channels)
        return ParsedIptvPlaylist(
            channels = channels,
            groups = groups,
            epgUrl = epgUrl,
            totalRawEntries = rawEntries.size,
        )
    }

    fun groupChannels(channels: List<LiveChannel>): List<LiveChannelGroup> {
        val preferredOrder = listOf("央视频道", "卫视频道", "影视频道", "体育赛事", "少儿动漫", "新闻资讯", "地方频道", "综合频道")
        val grouped = channels.groupBy { it.groupName.ifBlank { "综合频道" } }
        val sortedKeys = grouped.keys.sortedWith(
            compareBy<String> { key ->
                val idx = preferredOrder.indexOf(key)
                if (idx >= 0) idx else preferredOrder.size
            }.thenBy { it },
        )
        return sortedKeys.map { groupName ->
            LiveChannelGroup(name = groupName, channels = grouped[groupName].orEmpty())
        }
    }

    /**
     * Normalizes messy IPTV channel names (`CCTV1综合高清`, `CCTV-1 [1080P]`, `中央一套`)
     * into clean canonical display names (`CCTV-1`, `湖南卫视`, etc.) so duplicates merge cleanly.
     */
    fun normalizeChannelName(raw: String): String {
        var name = raw.trim()
        // Strip bracketed annotations like [高清], (备), 【IPV6】
        name = name.replace(Regex("[\\[\\(（【].*?[\\]\\)）】]"), " ")
        // Strip common quality / carrier / codec suffixes
        name = name.replace(
            Regex("(?i)\\b(fhd|uhd|hd|sd|4k|8k|1080p|720p|50fps|60fps|hevc|h265|ipv4|ipv6|m3u8)\\b"),
            " ",
        )
        name = name.replace(Regex("(超清|高清|蓝光|标清|流畅|备用|备线|主线|电信|联通|移动|测试|官方|直连)"), " ")
        name = name.replace(Regex("\\s+"), " ").trim().trim('-', '_', '|', '·')

        // Normalize Chinese CCTV aliases
        val cnCctvMap = mapOf(
            "中央一套" to "CCTV-1", "中央一台" to "CCTV-1", "央视一套" to "CCTV-1",
            "中央二套" to "CCTV-2", "中央二台" to "CCTV-2",
            "中央三套" to "CCTV-3", "中央三台" to "CCTV-3",
            "中央五套" to "CCTV-5", "中央五台" to "CCTV-5",
            "中央六套" to "CCTV-6", "中央六台" to "CCTV-6",
            "中央八套" to "CCTV-8", "中央八台" to "CCTV-8",
            "中央十三套" to "CCTV-13", "中央新闻" to "CCTV-13",
        )
        cnCctvMap.forEach { (alias, canonical) ->
            if (name.contains(alias)) return canonical
        }

        // Normalize CCTV-1 / CCTV1 / CCTV 1 综合 / CCTV5+ -> CCTV-1 / CCTV-5+
        val cctvMatch = Regex("(?i)^cctv[\\s\\-_]*(\\d{1,2}\\+?)(?:\\s*.*)?$").find(name)
        if (cctvMatch != null) {
            val num = cctvMatch.groupValues[1]
            return "CCTV-$num"
        }

        return name.ifBlank { raw.trim() }
    }

    fun resolveChannelGroup(canonicalName: String, rawGroup: String): String {
        val cleanGroup = rawGroup.trim()
        val isGenericGroup = cleanGroup.isBlank() ||
            cleanGroup in setOf("未分组", "其他", "其它", "默认", "综合", "综合频道", "Other", "Uncategorized", "Live")

        val upper = canonicalName.uppercase()
        return when {
            !isGenericGroup -> normalizeGroupLabel(cleanGroup)
            upper.startsWith("CCTV") || upper.startsWith("CGTN") || canonicalName.contains("央视") -> "央视频道"
            canonicalName.contains("卫视") -> "卫视频道"
            canonicalName.contains("体育") || canonicalName.contains("足球") || canonicalName.contains("NBA") -> "体育赛事"
            canonicalName.contains("电影") || canonicalName.contains("影院") || canonicalName.contains("剧场") || upper.startsWith("CHC") -> "影视频道"
            canonicalName.contains("少儿") || canonicalName.contains("卡通") || canonicalName.contains("动漫") -> "少儿动漫"
            canonicalName.contains("新闻") || canonicalName.contains("资讯") || canonicalName.contains("凤凰") -> "新闻资讯"
            else -> "综合频道"
        }
    }

    private fun normalizeGroupLabel(rawGroup: String): String = when {
        rawGroup.contains("央视") || rawGroup.equals("CCTV", ignoreCase = true) -> "央视频道"
        rawGroup.contains("卫视") -> "卫视频道"
        rawGroup.contains("体育") -> "体育赛事"
        rawGroup.contains("影视") || rawGroup.contains("电影") || rawGroup.contains("剧场") -> "影视频道"
        rawGroup.contains("少儿") || rawGroup.contains("动漫") || rawGroup.contains("卡通") -> "少儿动漫"
        rawGroup.contains("地方") -> "地方频道"
        else -> rawGroup
    }

    private fun extractQualityOrNetTag(rawName: String, dollarTag: String, url: String): String {
        val parts = mutableListOf<String>()
        if (dollarTag.isNotBlank()) parts += dollarTag.take(12)
        val upper = rawName.uppercase()
        when {
            "4K" in upper -> parts += "4K"
            "1080" in upper || "FHD" in upper || "超清" in rawName -> parts += "1080P"
            "HD" in upper || "高清" in rawName -> parts += "高清"
        }
        if ("ipv6" in rawName.lowercase() || url.contains("[") && url.contains("]:")) {
            parts += "IPv6"
        }
        return parts.distinct().joinToString("·")
    }

    private fun splitUrlAndTag(rawUrl: String): Pair<String, String> {
        val dollarIdx = rawUrl.indexOf('$')
        return if (dollarIdx > 0) {
            rawUrl.substring(0, dollarIdx).trim() to rawUrl.substring(dollarIdx + 1).trim()
        } else {
            rawUrl.trim() to ""
        }
    }

    private fun extractAttr(line: String, attrName: String): String {
        val regex = Regex("""(?i)\b${Regex.escape(attrName)}\s*=\s*"([^"]*)"""")
        return regex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun isMetadataPlaceholderEntry(rawName: String, rawGroup: String): Boolean {
        val n = rawName.trim()
        val g = rawGroup.trim()
        if (g.contains("更新时间") || g.contains("公告") || g.contains("说明") || g.contains("提示")) return true
        if (n.contains("更新时间") || n.contains("支持作者") || n.contains("免责声明") || n.contains("关注公众号")) return true
        if (Regex("^\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}(\\s+\\d{1,2}:\\d{2}(:\\d{2})?)?$").matches(n)) return true
        return false
    }

    private fun isSupportedStreamUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("rtsp://") ||
            lower.startsWith("rtmp://")
    }
}
