package com.tva.engine.tvbox

data class BuiltInLiveIndex(
    val id: String,
    val name: String,
    val urls: List<String>,
    val epgUrl: String,
)

/**
 * Built-in public community IPTV M3U/TXT playlists prioritized by live IPv4 HLS reachability
 * and China-direct CDN speed so home TVs & emulators render real live video immediately.
 */
object BuiltInLiveIndexes {
    const val DEFAULT_DIYP_EPG_URL = "https://epg.112114.xyz/"

    val defaults: List<BuiltInLiveIndex> = listOf(
        BuiltInLiveIndex(
            id = "vbskycn_ipv4",
            name = "IPv4 高清直播源 (vbskycn)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/vbskycn/iptv@master/tv/iptv4.m3u",
                "https://testingcf.jsdelivr.net/gh/vbskycn/iptv@master/tv/iptv4.m3u",
            ),
            epgUrl = DEFAULT_DIYP_EPG_URL,
        ),
        BuiltInLiveIndex(
            id = "suxuang_ipv4",
            name = "IPv4 全频道直播源 (suxuang)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/suxuang/myIPTV@main/ipv4.m3u",
                "https://testingcf.jsdelivr.net/gh/suxuang/myIPTV@main/ipv4.m3u",
            ),
            epgUrl = DEFAULT_DIYP_EPG_URL,
        ),
        BuiltInLiveIndex(
            id = "guovin_iptv",
            name = "自动测速直播源 (Guovin/iptv-api)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/Guovin/iptv-api@gd/output/result.txt",
                "https://testingcf.jsdelivr.net/gh/Guovin/iptv-api@gd/output/result.txt",
            ),
            epgUrl = DEFAULT_DIYP_EPG_URL,
        ),
        BuiltInLiveIndex(
            id = "fanmingming_ipv6",
            name = "IPv6 备用直播源 (fanmingming)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/m3u/ipv6.m3u",
                "https://testingcf.jsdelivr.net/gh/fanmingming/live@main/tv/m3u/ipv6.m3u",
            ),
            epgUrl = DEFAULT_DIYP_EPG_URL,
        ),
    )
}
