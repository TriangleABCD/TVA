package com.tva.engine.tvbox

import com.tva.core.model.StreamCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvBoxConfigParserAndPrunerTest {

    private val parser = TvBoxConfigParser()
    private val pruner = SourcePruner()

    @Test
    fun `parse strips line and block comments and parses sites and lives`() {
        val raw = """
            // TVA test TVBox JSON
            {
              "spider": "https://example.com/custom.jar",
              /* multi-line
                 comment */
              "sites": [
                {
                  "key": "site_cms",
                  "name": "测试资源站",
                  "type": 1,
                  "api": "https://api.example.com/api.php/provide/vod/",
                  "searchable": 1,
                  "quickSearch": 0
                }
              ],
              "lives": [
                {
                  "name": "默认直播",
                  "url": "https://example.com/live.m3u",
                  "epg": "https://example.com/epg.xml"
                }
              ]
            }
        """.trimIndent()

        val config = parser.parse(raw).getOrThrow()
        assertEquals("https://example.com/custom.jar", config.spider)
        assertEquals(1, config.sites.size)
        assertEquals("site_cms", config.sites[0].key)
        assertTrue(config.sites[0].searchable)
        assertFalse(config.sites[0].quickSearch)
        assertEquals(1, config.lives.size)
        assertEquals("https://example.com/live.m3u", config.lives[0].url)
    }

    @Test
    fun `pruner filters CAM and gambling watermark sources and ranks 4K fast clean source first`() {
        val candidates = listOf(
            StreamCandidate(
                siteKey = "s1",
                siteName = "澳门葡京影院",
                label = "超清线路",
                url = "https://a.example.com/1.m3u8",
                ttffMs = 400L,
            ),
            StreamCandidate(
                siteKey = "s2",
                siteName = "高速站",
                label = "TC抢先版",
                url = "https://b.example.com/2.m3u8",
                ttffMs = 300L,
            ),
            StreamCandidate(
                siteKey = "s3",
                siteName = "干净蓝光站",
                label = "4K HDR 线路",
                url = "https://c.example.com/3.m3u8",
                resolutionTag = "4K",
                ttffMs = 450L,
            ),
            StreamCandidate(
                siteKey = "s4",
                siteName = "普通站",
                label = "720P 线路",
                url = "https://d.example.com/4.m3u8",
                resolutionTag = "720P",
                ttffMs = 2200L,
            ),
        )

        val sorted = pruner.evaluateAndSort(candidates)
        assertEquals("s3", sorted[0].siteKey)
        assertFalse(sorted[0].pruned)
        assertEquals("s4", sorted[1].siteKey)
        assertFalse(sorted[1].pruned)
        assertTrue(sorted[2].pruned)
        assertTrue(sorted[3].pruned)
    }

    @Test
    fun `parse supports MoonTV api_site format and extracts TVBox multi-repo urls`() {
        val moonTvJson = """
            {
              "api_site": {
                "dyttzy": {
                  "name": "电影天堂",
                  "api": "https://caiji.dyttzyapi.com/api.php/provide/vod"
                },
                "lzi": {
                  "name": "量子资源",
                  "api": "https://cj.lziapi.com/api.php/provide/vod"
                }
              }
            }
        """.trimIndent()
        val parsed = parser.parse(moonTvJson).getOrThrow()
        assertEquals(2, parsed.sites.size)
        assertEquals("电影天堂", parsed.sites[0].name)

        val multiRepo = """
            {"urls":[{"name":"精选仓","url":"https://cdn.jsdelivr.net/gh/qist/tvbox@master/jsm.json"}]}
        """.trimIndent()
        val subRepos = parser.extractMultiRepoUrls(multiRepo)
        assertEquals(1, subRepos.size)
        assertEquals("精选仓", subRepos[0].first)
        assertTrue(BuiltInSourceIndexes.defaults.isNotEmpty())
    }
}
