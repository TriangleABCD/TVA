package com.tva.engine.tvbox

data class BuiltInSourceIndex(
    val id: String,
    val name: String,
    val url: String,
    val fallbackUrl: String = "",
    val description: String,
)

/**
 * Default publicly accessible GitHub community TVBox / CMS config index URLs
 * (using jsDelivr CDN mirrors for reliable access on home networks, with GitHub raw fallbacks).
 * Users can trigger one-click auto-discovery from these defaults OR let the AI Agent
 * search the open web/GitHub for brand-new index pages whenever defaults go stale.
 */
object BuiltInSourceIndexes {
    val defaults: List<BuiltInSourceIndex> = listOf(
        BuiltInSourceIndex(
            id = "qist_tvbox",
            name = "社区精选聚合源 (qist/tvbox)",
            url = "https://cdn.jsdelivr.net/gh/qist/tvbox@master/jsm.json",
            fallbackUrl = "https://raw.githubusercontent.com/qist/tvbox/master/jsm.json",
            description = "精选 15+ 常用 CMS 直连片源，体检速度快",
        ),
        BuiltInSourceIndex(
            id = "tvyuan_full",
            name = "自动测速片源库 (25175/tvyuan)",
            url = "https://cdn.jsdelivr.net/gh/25175/tvyuan@master/tvbox_full.json",
            fallbackUrl = "https://raw.githubusercontent.com/25175/tvyuan/master/tvbox_full.json",
            description = "社区定时测速更新的大型聚合源库",
        ),
        BuiltInSourceIndex(
            id = "liu673cn_box",
            name = "常用社区源 (liu673cn/box)",
            url = "https://cdn.jsdelivr.net/gh/liu673cn/box@main/m.json",
            fallbackUrl = "https://raw.githubusercontent.com/liu673cn/box/main/m.json",
            description = "长期维护的公开影视聚合配置",
        ),
        BuiltInSourceIndex(
            id = "tvboxorg_official",
            name = "公开合并源 (TVboxorg/TVbox)",
            url = "https://cdn.jsdelivr.net/gh/TVboxorg/TVbox@main/dist/official.json",
            fallbackUrl = "https://raw.githubusercontent.com/TVboxorg/TVbox/main/dist/official.json",
            description = "开源社区公开汇总单仓配置",
        ),
    )
}
