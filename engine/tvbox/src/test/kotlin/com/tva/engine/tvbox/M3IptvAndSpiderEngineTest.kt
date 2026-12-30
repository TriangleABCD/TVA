package com.tva.engine.tvbox

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class M3IptvAndSpiderEngineTest {

    private val parser = IptvPlaylistParser()
    private val epgClient = EpgClient(OkHttpClient())
    private val domSanitizer = DomSanitizer(OkHttpClient())
    private val spiderEngine = QuickJsSpiderEngine(OkHttpClient())

    @Test
    fun `parses M3U and merges duplicate canonical CCTV channels with backup lines`() {
        val m3u = """
            #EXTM3U x-tvg-url="https://epg.112114.xyz/"
            #EXTINF:-1 tvg-id="CCTV1" tvg-name="CCTV1" group-title="央视",CCTV-1 综合高清
            #EXTVLCOPT:http-user-agent=TVA-Test-UA
            http://stream.example.com/cctv1_hd.m3u8
            #EXTINF:-1 group-title="未分组",中央一套 [1080P]
            http://backup.example.com/cctv1_fhd.m3u8${'$'}联通线路
            #EXTINF:-1 group-title="未分组",CCTV1 高清
            http://stream.example.com/cctv1_hd.m3u8
            #EXTINF:-1 group-title="未分组",湖南卫视 HD
            http://stream.example.com/hunan.m3u8
            #EXTINF:-1 group-title="未分组",CHC动作电影
            http://stream.example.com/chc.m3u8
        """.trimIndent()

        val parsed = parser.parse(m3u)
        assertEquals("https://epg.112114.xyz/", parsed.epgUrl)
        assertEquals(5, parsed.totalRawEntries)
        assertEquals(3, parsed.channels.size)

        val cctv1 = parsed.channels.first { it.name == "CCTV-1" }
        assertEquals("央视频道", cctv1.groupName)
        assertEquals(2, cctv1.lines.size) // exact duplicate URL deduplicated
        assertEquals("TVA-Test-UA", cctv1.lines[0].userAgent)
        assertTrue(cctv1.lines[1].label.contains("联通线路"))

        val hunan = parsed.channels.first { it.name == "湖南卫视" }
        assertEquals("卫视频道", hunan.groupName)

        val chc = parsed.channels.first { it.name == "CHC动作电影" }
        assertEquals("影视频道", chc.groupName)
    }

    @Test
    fun `parses TVBox TXT genre format with hash-separated multi-lines`() {
        val txt = """
            央视频道,#genre#
            CCTV5 体育高清,http://a.test/cctv5.m3u8#http://b.test/cctv5.m3u8
            卫视频道,#genre#
            浙江卫视,http://a.test/zj.m3u8
        """.trimIndent()

        val parsed = parser.parse(txt)
        assertEquals(2, parsed.channels.size)
        val cctv5 = parsed.channels.first { it.name == "CCTV-5" }
        assertEquals(2, cctv5.lines.size)
        assertEquals("http://a.test/cctv5.m3u8", cctv5.lines[0].url)
        assertEquals("http://b.test/cctv5.m3u8", cctv5.lines[1].url)
    }

    @Test
    fun `parses DIYP JSON and XMLTV EPG and picks current and next programs`() {
        val date = "2026-12-30"
        val diypJson = """
            {
              "channel_name": "CCTV1",
              "date": "$date",
              "epg_data": [
                {"start": "19:00", "end": "19:30", "title": "新闻联播"},
                {"start": "19:30", "end": "20:00", "title": "天气预报与焦点访谈"},
                {"start": "20:00", "end": "21:00", "title": "黄金档电视剧"}
              ]
            }
        """.trimIndent()

        val programs = epgClient.parseDiypJson(diypJson, date)
        assertEquals(3, programs.size)
        val nowMs = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("$date 19:15")!!.time
        val epg = epgClient.pickCurrentAndNext("CCTV-1", programs, nowMs)
        assertEquals("新闻联播", epg.current?.title)
        assertEquals("天气预报与焦点访谈", epg.next?.title)

        val xmlTv = """
            <tv>
              <programme start="20261230190000" stop="20261230193000" channel="CCTV1">
                <title>新闻联播XML</title>
              </programme>
              <programme start="20261230193000" stop="20261230200000" channel="CCTV1">
                <title>焦点访谈XML</title>
              </programme>
            </tv>
        """.trimIndent()
        val xmlEpg = epgClient.parseXmlTv(xmlTv, "CCTV-1", nowMs)
        assertEquals("新闻联播XML", xmlEpg.current?.title)
        assertEquals("焦点访谈XML", xmlEpg.next?.title)
    }

    @Test
    fun `DomSanitizer strips scripts styles svg ads and stays under 4KB`() {
        val hugeNoise = "A".repeat(8_000)
        val html = """
            <html>
              <head><style>.x{color:red}</style><script>alert("xss")</script></head>
              <body>
                <!-- tracking comment -->
                <svg><path d="M0 0"/></svg>
                <div class="advert">Buy Now</div>
                <ul class="vod-list">
                  <li><a class="vod-item" href="/detail/101" title="流浪地球2"><img data-original="https://img/1.jpg" />流浪地球2</a></li>
                </ul>
                <p>$hugeNoise</p>
              </body>
            </html>
        """.trimIndent()

        val skeleton = domSanitizer.sanitizeHtml(html, maxChars = 3_800)
        assertTrue(skeleton.length <= 3_800)
        assertFalse(skeleton.contains("alert("))
        assertFalse(skeleton.contains("<style"))
        assertFalse(skeleton.contains("<svg"))
        assertFalse(skeleton.contains("Buy Now"))
        assertTrue(skeleton.contains("class=\"vod-list\""))
        assertTrue(skeleton.contains("href=\"/detail/101\""))
        assertTrue(skeleton.contains("data-original=\"https://img/1.jpg\""))
    }

    @Test
    fun `QuickJsSpiderEngine enforces strict domain whitelist and validates 3 assertion payloads`() {
        // Whitelist allow exact host and subdomain
        assertEquals(
            "https://api.movie.example.com/list",
            spiderEngine.validateAllowedUrl("https://api.movie.example.com/list", "movie.example.com"),
        )
        assertEquals(
            "https://movie.example.com/home",
            spiderEngine.validateAllowedUrl("https://movie.example.com/home", "movie.example.com"),
        )

        // Whitelist blocks spoofed suffix and external domains
        val blockedEvil = runCatching {
            spiderEngine.validateAllowedUrl("https://movie.example.com.evil.com/steal", "movie.example.com")
        }
        assertTrue(blockedEvil.isFailure)

        val blockedFile = runCatching {
            spiderEngine.validateAllowedUrl("file:///etc/passwd", "movie.example.com")
        }
        assertTrue(blockedFile.isFailure)

        // 3-assertion payload validators
        val homeJson = """{"class":[{"type_id":"1","type_name":"电影"}],"list":[{"vod_id":"1","vod_name":"A"},{"vod_id":"2","vod_name":"B"},{"vod_id":"3","vod_name":"C"}]}"""
        val homeCheck = spiderEngine.validateHomePayload(homeJson)
        assertTrue(homeCheck.passed)
        assertEquals("1", homeCheck.firstVodId)

        val emptyHomeCheck = spiderEngine.validateHomePayload("""{"list":[]}""")
        assertFalse(emptyHomeCheck.passed)

        val searchCheck = spiderEngine.validateSearchPayload("""{"list":[{"vod_id":"99","vod_name":"流浪地球2"}]}""")
        assertTrue(searchCheck.passed)
        assertEquals("99", searchCheck.firstVodId)

        val detailPair = spiderEngine.extractFirstEpisodeFromDetail(
            """{"list":[{"vod_id":"99","vod_play_from":"主线","vod_play_url":"正片${'$'}https://cdn.test/99.m3u8"}]}""",
        )
        assertNotNull(detailPair)
        assertEquals("主线", detailPair?.first)
        assertEquals("https://cdn.test/99.m3u8", detailPair?.second)

        val playUrl = spiderEngine.extractPlayUrlFromPlayer("""{"url":"https://cdn.test/99.m3u8"}""")
        assertEquals("https://cdn.test/99.m3u8", playUrl)
    }
}
