package com.tva.engine.tvbox

import com.tva.core.model.SiteConfig
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CmsSiteClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: CmsSiteClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = CmsSiteClient(OkHttpClient(), SourcePruner())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `fetchHome and fetchDetail parse Apple CMS JSON and prune ad lines`() = runTest {
        val site = SiteConfig(
            key = "cms_json",
            name = "测试蓝光站",
            type = 1,
            api = server.url("/api.php/provide/vod/").toString(),
        )

        // Response 1: ac=list (categories)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "code": 1,
                  "class": [
                    {"type_id": 1, "type_name": "电影"},
                    {"type_id": 2, "type_name": "连续剧"}
                  ]
                }
                """.trimIndent(),
            ),
        )
        // Response 2: ac=detail&pg=1 (home list)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "code": 1,
                  "list": [
                    {
                      "vod_id": 1001,
                      "vod_name": "洛基 第一季",
                      "vod_pic": "https://img.example.com/loki.jpg",
                      "vod_remarks": "全6集",
                      "vod_year": "2021",
                      "vod_douban_score": "8.5"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val home = client.fetchHome(site).getOrThrow()
        assertEquals(2, home.categories.size)
        assertEquals("电影", home.categories[0].typeName)
        assertEquals(1, home.items.size)
        assertEquals("洛基 第一季", home.items[0].title)
        assertEquals("8.5", home.items[0].rating)

        // Response 3: ac=detail&ids=1001
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "code": 1,
                  "list": [{
                    "vod_id": 1001,
                    "vod_name": "洛基 第一季",
                    "vod_pic": "https://img.example.com/loki.jpg",
                    "vod_year": "2021",
                    "type_name": "科幻",
                    "vod_actor": "汤姆·希德勒斯顿",
                    "vod_content": "<p>时间变异管理局的故事</p>",
                    "vod_play_from": "澳门赌博抢先版${"$$$"}4K蓝光M3U8",
                    "vod_play_url": "第1集${'$'}https://bad.example.com/1.m3u8${"$$$"}第1集${'$'}https://good.example.com/1.m3u8#第2集${'$'}https://good.example.com/2.m3u8"
                  }]
                }
                """.trimIndent(),
            ),
        )

        val detail = client.fetchDetail(site, "1001").getOrThrow()
        assertEquals("时间变异管理局的故事", detail.synopsis)
        assertEquals(2, detail.playGroups.size)
        // Clean 4K M3U8 line must be sorted FIRST; gambling line pruned and pushed to bottom
        assertEquals("4K蓝光M3U8", detail.playGroups[0].flag)
        assertFalse(detail.playGroups[0].pruned)
        assertEquals(2, detail.playGroups[0].episodes.size)
        assertTrue(detail.playGroups[1].pruned)
    }

    @Test
    fun `fetchHome parses legacy Apple CMS XML format`() = runTest {
        val site = SiteConfig(
            key = "cms_xml",
            name = "XML测试站",
            type = 0,
            api = server.url("/api.php/provide/vod/at/xml/").toString(),
        )

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <rss version="5.1">
                  <class><ty id="10">科幻片</ty></class>
                </rss>
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <rss version="5.1">
                  <list>
                    <video>
                      <id>88</id>
                      <name><![CDATA[星际穿越]]></name>
                      <pic>https://img.example.com/interstellar.jpg</pic>
                      <note>4K蓝光</note>
                      <year>2014</year>
                    </video>
                  </list>
                </rss>
                """.trimIndent(),
            ),
        )

        val home = client.fetchHome(site).getOrThrow()
        assertEquals(1, home.categories.size)
        assertEquals("科幻片", home.categories[0].typeName)
        assertEquals(1, home.items.size)
        assertEquals("星际穿越", home.items[0].title)
    }
}
