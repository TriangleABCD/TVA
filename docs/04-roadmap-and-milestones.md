# 04. 分阶段开发路线图与里程碑

> **推进原则**：小步快跑、每个里程碑都能在真机/模拟器上独立运行并交付真实价值。先做出**能彻底替代现有 TVBox 并自动维护源的 V1**，再叠加“让人惊艳的 AI 观影体验（V2）”和“端侧小爬虫自愈（V3）”。

---

## 里程碑总览

| 阶段 | 目标定位 | 预计周期 | 核心交付物 |
| --- | --- | --- | --- |
| **M0** | 工程脚手架与基础设施 | 第 1 周 | 多模块 Gradle 工程、TVA 暗夜琥珀主题、Media3 最小播发、TemPad 扫码配 Key |
| **M1 (V1)** | 可用 TVBox 底座 + 自动寻源剪枝 | 第 2~3 周 | TVBox/CMS/QuickJS 源引擎、完整播放器、自动寻源 + 真起播探针、神圣时间线快照回滚 |
| **M2 (V2)** | AI 观影体验质变 | 第 4~5 周 | Spotlight 模糊搜片、非空气荐片、防剧透伴看抽屉、AI 双语字幕精翻、无缝换源与跳广告 |
| **M3 (V3)** | 爬虫自愈与直播/性能打磨 | 第 6 周+ | QuickJS 小爬虫沙箱自愈、IPTV 直播与清洗、2GB 盒子内存调优与 Baseline Profile |

---

## 详细任务拆解与验收标准（DoD）

### M0：工程脚手架与底座联通（Week 1）
* [ ] 初始化多模块 Gradle 项目（`:app`、`:core:model`、`:core:network`、`:core:database`、`:core:designsystem`、`:engine:tvbox`、`:engine:playback`、`:engine:agent`、`:companion:tempad`）及 `gradle/libs.versions.toml`。
* [ ] 搭建 `:core:designsystem`：实现 TVA 暗夜琥珀金主题、10-Foot 排版体系、焦点发光缩放卡片组件、状态胶囊（Status Pill）。
* [ ] 搭建 `:core:database`：Room 数据库初始化（含历史、快照、源健康分、字幕缓存表）与 Encrypted Key Storage。
* [ ] 搭建 `:companion:tempad`：局域网 NanoHTTPD 服务 + 电视二维码展示 + 手机网页端配置 LLM `Base URL / API Key / 模型名` 并跑通连通性测试。
* [ ] 搭建 `:engine:agent` 基础框架：OpenAI 兼容 HTTP/SSE Client 与有限步数 ReAct Tool Loop 单元测试。
* **验收标准（DoD）**：TV 模拟器/盒子安装启动正常，D-pad 导航丝滑；手机扫电视二维码后能成功写入 API Key 并在电视端完成一次 LLM 连通性握手。

### M1（V1）：现代 TVBox 底座 + 自动寻源测活闭环（Week 2~3）
* [ ] `:engine:tvbox` 实现标准 TVBox JSON 配置解析、Tier 1 CMS（JSON/XML）采集站适配、Tier 2 `quickjs-kt` 基础爬虫运行器。
* [ ] `:engine:playback` 封装 Media3 ExoPlayer（支持 HLS/DASH/MP4/MKV、自定义 Header/Referer、遥控器快进/选集/倍速/比例、观影进度自动记忆）。
* [ ] 实现 `PlaybackProbe`（L1 HTTP/m3u8 分片探针 + L2 Media3 首帧/分辨率探测）及并发限流器。
* [ ] 实现 **F0 自动寻源与测活 Workflow** + **F3 L1 确定性源剪枝**（折叠枪版/广告源、按健康分排序）+ **神圣时间线快照与一键回滚**。
* [ ] 完成核心大屏页面：首页（精选海报墙 + 分类导航）、详情页（选集 + 干净线路列表）、搜索页、设置页「神圣时间线健康中心」。
* [ ] 在 TemPad 手机页增加「寻源测活日志面板」和「手动导入源链接」。
* **验收标准（DoD）**：空壳启动配置好 API Key（或导入一个公开源索引）后，点击「一键寻源体检」能自动发现可用源、踢掉死链与低质源、生成时间线快照，并稳定全屏流畅播放 1080P/4K 点播视频；支持一键回滚历史配置。

### M2（V2）：AI 观影体验杀手锏（Week 4~5）
* [ ] **F1 模糊记忆搜片 & 非空气场景荐片**：实现首页顶部 Spotlight 语音/文本搜片与 4 个一键场景胶囊，后台并发验活并直接渲染可播海报墙；TemPad 手机页支持多轮对话聊片单与链接抽片一键推播电视。
* [ ] **F2 防剧透伴看抽屉（Pause & Ask）**：播放中按菜单/AI 键右侧滑出 1/3 半透明浮层，内置 3 个上下文快捷问题 + 语音追问；物理层截断后续字幕确保零剧透，强制输出 3~5 行精炼大屏卡片与追问芯片。
* [ ] **F3 无缝换源与时间线同步**：播放器卡顿/断流自动切备用源，支持双源字幕台词对齐计算 $\Delta t$ 实现无感续播。
* [ ] **F4 AI 字幕双语精翻 & 中插广告跳过**：播放器字幕菜单加入 `✨ AI 双语精翻`（优先翻当前进度后 2 批，5 秒内呈现，Room 永久缓存）；实现基于字幕窗口的广告段识别跳过与 5 秒内返回键撤回。
* **验收标准（DoD）**：
  * 模糊输入剧情能一步直达可播影片卡片；场景胶囊推荐的影片 100% 在当前可用源中验通可播。
  * 伴看问答在已知剧集剧透测试用例下 0 剧透泄露。
  * 切换带英文字幕的影片开启 AI 双语精翻，10 秒内呈现流畅双语字幕，重进同一集 0 Token 秒开缓存。

### M3（V3）：爬虫自愈、IPTV 直播与极致打磨（Week 6+）
* [ ] **F5 QuickJS 小爬虫自愈**：实现 `fetch_sanitized_dom` + Smart 模型定向修补 + 沙箱 3 项自动断言测试 + 热更新与版本回滚 + TemPad 代码 diff 审计面板。
* [ ] **IPTV 直播模块**（参考 `mytv-android`）：支持 M3U/TXT 直播源、EPG 节目单、遥控器上下键秒换台，并接入 Agent 直播源自动清洗（同名频道多线路归并 + 测活去死台）。
* [ ] **性能优化与兼容性打磨**：生成 Android Baseline Profile 优化冷启动；2GB 内存电视盒专项内存泄漏排查与 Coil 图片池调优；补齐低配遥控器无语音键场景的体验（与手机 TemPad 语音无缝联动）。

---

## 测试与验证策略

1. **JVM 单元测试（核心保障，快跑免真机）**：
   * 使用 JUnit + `MockWebServer` 模拟各类 TVBox JSON 配置、畸形 CMS 站点、断流 m3u8、OpenAI SSE 响应与 Tool-Calling 轮次，覆盖 `:engine:tvbox`、`:engine:agent`、`TimelineSyncManager` 字幕对齐算法与广告段识别逻辑。
   * 专项防剧透单测：验证 `read_subtitle_window` 在任意时间戳下绝不返回未来的字幕条目。
2. **Android TV 模拟器与真机测试**：
   * 使用 Android TV API 34 模拟器 + 真实电视/盒子验证纯 D-pad 方向键全链路可达性（确保无“焦点死胡同”与焦点丢失）。
   * 真实弱网/断流场景测试无缝换源续播与状态胶囊展示。
