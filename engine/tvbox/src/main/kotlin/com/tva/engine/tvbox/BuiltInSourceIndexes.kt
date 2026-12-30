package com.tva.engine.tvbox

data class BuiltInSourceIndex(
    val id: String,
    val name: String,
    val urls: List<String>,
    val description: String,
)

/**
 * Default publicly accessible GitHub community TVBox / CMS config index URLs
 * prioritized with fast China-direct CDN mirrors (gcore / testingcf jsDelivr)
 * so home TVs without a proxy can auto-discover sources in under 1 second.
 */
object BuiltInSourceIndexes {
    val defaults: List<BuiltInSourceIndex> = listOf(
        BuiltInSourceIndex(
            id = "qist_tvbox",
            name = "社区精选片源库 (qist/tvbox)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/qist/tvbox@master/jsm.json",
                "https://testingcf.jsdelivr.net/gh/qist/tvbox@master/jsm.json",
                "https://cdn.jsdelivr.net/gh/qist/tvbox@master/jsm.json",
            ),
            description = "精选常用 CMS 直连片源，检测速度快",
        ),
        BuiltInSourceIndex(
            id = "tvyuan_full",
            name = "自动测速片源库 (25175/tvyuan)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/25175/tvyuan@master/tvbox_full.json",
                "https://testingcf.jsdelivr.net/gh/25175/tvyuan@master/tvbox_full.json",
                "https://cdn.jsdelivr.net/gh/25175/tvyuan@master/tvbox_full.json",
            ),
            description = "社区定时测速更新的大型聚合片源库",
        ),
        BuiltInSourceIndex(
            id = "liu673cn_box",
            name = "常用社区片源 (liu673cn/box)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/liu673cn/box@main/m.json",
                "https://testingcf.jsdelivr.net/gh/liu673cn/box@main/m.json",
            ),
            description = "长期维护的公开影视聚合配置",
        ),
        BuiltInSourceIndex(
            id = "tvboxorg_official",
            name = "公开合并片源 (TVboxorg/TVbox)",
            urls = listOf(
                "https://gcore.jsdelivr.net/gh/TVboxorg/TVbox@main/dist/official.json",
                "https://testingcf.jsdelivr.net/gh/TVboxorg/TVbox@main/dist/official.json",
            ),
            description = "开源社区公开汇总配置",
        ),
    )
}
