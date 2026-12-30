# 02. 客户端技术架构与模块划分

> **架构目标**：彻底告别传统 TVBox 老旧的 Java/XML/Leanback 历史包袱，以现代 **Kotlin + Jetpack Compose for TV + Media3** 搭建高内聚、低耦合、可测试、低内存占用的多模块工程。

---

## 1. 核心技术栈选型

| 层次 | 选型方案 | 选型理由 |
| --- | --- | --- |
| **语言与并发** | Kotlin 2.x + Coroutines + Flow | 协程结构化并发天然契合多源并发搜索、并发测活与流式 Agent Loop |
| **大屏 UI** | Jetpack Compose + `androidx.tv:tv-material` / `tv-foundation` | 声明式 UI + TV 专用焦点/滚动组件，开发效率与动画流畅度远超旧 Leanback |
| **依赖注入** | Hilt (KSP) | 标准化多模块解耦，便于单元测试替换 Mock 实现 |
| **视频播放** | `androidx.media3` (ExoPlayer 1.8+) + HLS/DASH/RTSP + OkHttpDataSource + FFmpeg 软解扩展 | 4K/HDR/HEVC/多音轨/外挂字幕支持极佳；同时用于构建低开销的**真实起播探针** |
| **JS 爬虫沙箱** | `io.github.dokar3:quickjs-kt-android` | 现代化 Kotlin 封装的 QuickJS 引擎，体积极小、支持协程桥接、严格受控沙箱 |
| **网络与解析** | OkHttp 4/5 + DoH + `kotlinx-serialization-json` + Jsoup | 支持自定义 Header/Referer/Cookie、高效 HTML DOM 清洗与强类型 JSON 序列化 |
| **本地持久化** | Room + DataStore + Android Keystore (EncryptedSharedPreferences) | Room 存观影历史/源健康分/时间线快照/AI 字幕缓存；Keystore 加密存 API Key |
| **图片加载** | Coil 3 (`coil-compose` + `coil-network-okhttp`) | 轻量化内存缓存策略，适配 2GB 内存电视盒子不 OOM |
| **手机伴侣服务** | NanoHTTPD (或轻量 Ktor CIO Embedded) + ZXing 二维码生成 | 零外部依赖拉起局域网 Web 服务（TemPad），内置单页 HTML/JS 静态资源 |

---

## 2. 开源参考仓库精准借鉴清单

工作区同级目录已克隆的 5 个开源项目，在 TVA 开发中各自承担明确的参考职责：

| 本地参考仓库 | TVA 重点借鉴部分 | 坚决不照搬的部分 |
| --- | --- | --- |
| [`FongMi-TV`](../../FongMi-TV) | TVBox JSON 配置协议（`sites`/`lives`/`parses`）、CMS 采集站 API 规范、QuickJS Spider 桥接接口、局域网推送服务思路 | 庞大的 Java/XML/Leanback 代码结构、过重的 Python/NodeJS/Thunder 等臃肿二进制运行时 |
| [`NuvioTV`](../../NuvioTV) | **现代 Compose for TV UI 与焦点体验**、Media3 + FFmpeg Downmix 集成方式、`quickjs-kt` 插件加载与 `libs.versions.toml` 现代依赖组合 | 强绑定的海外云账户（Supabase/Trakt/Debrid）体系 |
| [`jellyfin-androidtv`](../../jellyfin-androidtv) | **多模块分层思想**（`:playback:core` / `:playback:media3` / `:design`）、遥控器焦点边界处理、HDR/字幕直出规范 | Jellyfin 专属后端 SDK 协议 |
| [`cloudstream`](../../cloudstream) | 清晰的 `Extractor` / `Provider` 抽象模型、多源聚合与字幕源查找架构、反爬 HTTP 封装 | 复杂的 Dex/APK 插件商店分发机制 |
| [`mytv-android`](../../mytv-android) | 精炼的 Compose TV 直播换台交互、EPG 节目单与 M3U/TXT 直播源解析、低端盒子流畅播优化 | 无点播与 Agent 架构 |

---

## 3. 多模块 Gradle 工程结构

项目采用清晰的分层模块化设计，确保核心引擎（TVBox 解析、探针、Agent）可以脱离 Android 界面进行快速的 JVM 单元测试：

```text
TVA/
├── app/                          # Android TV 应用壳、Navigation、顶层页面装配、Launcher 入口
├── core/
│   ├── model/                    # 纯 Kotlin 领域模型（VodItem, SiteConfig, StreamCandidate, HealthScore, TimelineSnapshot, SubtitleCue, AgentEvent）
│   ├── network/                  # 统一 OkHttpClient、DoH、自定义 Header/UA、并发信号量、通用重试策略
│   ├── database/                 # Room DB（历史/收藏/源健康库/神圣时间线快照/AI字幕缓存/QuickJS版本库）+ Encrypted Key Storage
│   └── designsystem/             # TVA 视觉 Token、琥珀金焦点容器、海报墙、状态胶囊（Status Pill）、伴看侧边抽屉组件
├── engine/
│   ├── tvbox/                    # TVBox 配置解析器、CMS(XML/JSON)采集站适配器、QuickJS Spider 沙箱引擎、M3U 直播解析、Web 嗅探
│   ├── playback/                 # Media3 ExoPlayer 封装、FFmpeg 软解、真实起播探针(PlaybackProbe)、无缝换源对齐(TimelineSyncManager)、字幕与广告跳过控制器
│   └── agent/                    # TVA Agent 核心（OpenAI 兼容 Client、双模型路由、ReAct Tool Loop、Tool Registry、6大场景 Workflow、Token/安全护栏）
├── companion/
│   └── tempad/                   # 局域网 HTTP/WebSocket 服务器 + 内嵌 TemPad 手机伴侣单页 Web UI（配 Key、聊天、推片单、看日志、遥控器）
└── docs/                         # 架构、产品、Agent 设计与路线图文档
```

### 模块依赖规则
* `:app` 依赖所有 `:core:*`、`:engine:*`、`:companion:tempad`。
* `:engine:agent` 仅依赖 `:core:model`、`:core:network`、`:core:database` 以及通过**接口注入**调用 `:engine:tvbox` 和 `:engine:playback` 暴露的工具能力（避免循环依赖）。
* `:core:model` 保持纯 Kotlin（无 Android 依赖），便于全量单测。

---

## 4. 关键子系统技术设计

### 4.1 TVBox 兼容层与 QuickJS 沙箱（`:engine:tvbox`）
1. **三层源适配策略**（按稳定性和轻量化分级）：
   * **Tier 1：标准 CMS JSON / XML 采集接口**（苹果 CMS / 资源站 API）—— 纯 HTTP + JSON/XML 解析，速度最快、零崩溃风险，兼容绝大部分公开点播站。
   * **Tier 2：QuickJS Spider 脚本（`drpy` / TVA Standard JS Spider）**—— 运行于 `quickjs-kt` 隔离实例，通过极简桥接对象暴露 `tva.httpGet`、`tva.httpPost`、`tva.parseHtml`（底层走原生 OkHttp + Jsoup），**单次脚本执行严格限时 8 秒且限制内存上限**。
   * **Tier 3：通用网页播放嗅探（可选降级）**—— 针对仅提供网页播放页的源，通过轻量化无头 WebView 拦截 `.m3u8` / `.mp4` / `.flv` 媒体请求与对应 Header。
   > 注：V1 暂不引入高风险且极易崩溃的第三方动态 `.jar`/Dex 加载，优先保证高稳定与可被 AI 自愈的 JSON + QuickJS 源生态；如有需要可在后续作为独立可选插件扩展。

2. **神圣时间线快照机制（Sacred Timeline Snapshot）**：
   * 每次用户导入配置或 Agent 自动寻源/修源生效前，自动将完整配置与关联的 QuickJS 脚本序列化写入 Room `timeline_snapshots` 表（带版本号、健康分、触发原因、时间戳）。
   * 任意时刻支持一键回滚至历史任意稳定快照，彻底杜绝“AI 改配置把能看的源改没了”。

### 4.2 播放引擎与真实起播探针（`:engine:playback`）
1. **真实起播探针（`PlaybackProbe`）**—— 解决“接口 ping 得通但视频播不了”的假活痛点：
   * **L1 协议层校验（< 1.5s）**：请求播放 URL（携带源指定 Header/Referer），校验 HTTP 200/206、Content-Type 与重定向链；若是 `.m3u8`，进一步解析 Master/Media Playlist 并抽样 HEAD/Range 请求首个 `.ts`/`.m4s` 分片。
   * **L2 媒体头探测（可选，深度体检时启用）**：使用轻量 Media3 `MetadataRetriever` / 独立 headless `ExoPlayer` 实例读取前几百 KB 数据，获取真实分辨率（识别“标题写 4K 实际 720p”）、视频编码（H.264/HEVC）与首帧准备耗时 `ttffMs`。
   * 并发控制：使用协程 `Semaphore(permits = 4)` 限流，避免打爆低配盒子的网络句柄和内存。

2. **无缝换源与时间线同步（`TimelineSyncManager`）**：
   * 监听播放器连续缓冲超时（如 > 8s）或致命解码/403/404 错误 → 自动在后台选取同片同集健康分次高的备用线路。
   * **进度精准补偿算法**：
     * 优先匹配双源外挂字幕（若有）：取当前播放时间点 $t_0$ 前后 15 秒的台词文本，在备用源字幕中做滑动窗口相似度匹配，算出精准偏移 $\Delta t = t_{\text{new}} - t_0$。
     * 若无双源字幕：保留当前进度 $t_0$ 并在切换后若检测到时长差超过 30 秒，结合片头长度估算补偿，同时在胶囊中提供一键微调。

### 4.3 局域网手机伴侣「TemPad」（`:companion:tempad`）
* 随 TV App 启动轻量后台服务（默认监听局域网随机可用端口如 `:9527`，并在设置/首页角标展示二维码 `http://<TV_LAN_IP>:9527`）。
* 静态资源（单个精简现代化暗色 SPA：`index.html` + 内联 CSS/JS）直接打包在 `assets/tempad/` 中，零外部 CDN 依赖，内网断外网也能秒开。
* 提供 REST + WebSocket 双通道：
  * `POST /api/config/llm`：配置并测试 API Key / 模型路由。
  * `WS /api/agent/chat`：实时双向通信，流式展示 Agent 思考步骤、工具执行日志、测活表格与多轮对话。
  * `POST /api/tv/play`：手机选好影片/线路，一键触发电视全屏起播。
  * `POST /api/remote/key`：手机模拟遥控器方向/确认/返回/文本输入。

---

## 5. 关键端到端数据流（Mermaid）

```mermaid
flowchart LR
    User["电视遥控器 / 语音 / 手机 TemPad"] --> UI["Compose for TV UI (4层交互)"]
    UI --> Agent["TVA Agent Runtime (:engine:agent)"]
    UI --> Player["Media3 Playback (:engine:playback)"]

    Agent --> LLM["OpenAI-Compatible LLM API"]
    Agent --> Tools["Tool Registry (寻源/搜片/探针/字幕/沙箱)"]

    Tools --> TVBox["TVBox & QuickJS Engine (:engine:tvbox)"]
    Tools --> Probe["PlaybackProbe (真实流探测)"]
    Tools --> DB["Room DB (神圣时间线快照 & 字幕缓存)"]

    TVBox --> Player
    DB --> UI
    Player -- "卡顿/报错/进度/字幕上下文" --> Agent
```
